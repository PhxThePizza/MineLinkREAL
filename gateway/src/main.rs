mod config;
mod protocol;
mod security;

use std::{collections::HashMap, net::SocketAddr, sync::{Arc, atomic::{AtomicUsize, Ordering}}, time::Duration};

use axum::{
    extract::{ConnectInfo, State, ws::{Message, WebSocket, WebSocketUpgrade}},
    response::IntoResponse,
    routing::get,
    Router,
};
use axum::http::HeaderMap;
use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::TcpStream, sync::{Mutex, Semaphore}, time::timeout};
use tracing::{info, warn};

use crate::{config::Config, protocol::{Heartbeat, InitMessage, ServerMessage, PROTOCOL_VERSION}};

#[derive(Clone)]
struct AppState {
    config: Arc<Config>,
    global_connections: Arc<Semaphore>,
    active_connections: Arc<AtomicUsize>,
    per_user_connections: Arc<Mutex<HashMap<String, Arc<Semaphore>>>>,
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    tracing_subscriber::fmt()
        .with_env_filter(tracing_subscriber::EnvFilter::from_default_env())
        .json()
        .init();

    let path = std::env::var("WS_TUNNEL_CONFIG").unwrap_or_else(|_| "config.toml".to_string());
    let config = Config::load(&path)?;
    let global_connections = Arc::new(Semaphore::new(config.max_global_connections));
    let state = AppState {
        config: Arc::new(config.clone()),
        global_connections,
        active_connections: Arc::new(AtomicUsize::new(0)),
        per_user_connections: Arc::new(Mutex::new(HashMap::new())),
    };

    let app = Router::new()
        .route("/tunnel", get(ws_handler))
        .route("/health", get(|| async { "ok" }))
        .with_state(state);

    let listener = tokio::net::TcpListener::bind(&config.listen).await?;
    info!(listen = %config.listen, "gateway listening");
    axum::serve(listener, app.into_make_service_with_connect_info::<SocketAddr>()).await?;
    Ok(())
}

async fn ws_handler(
    ws: WebSocketUpgrade,
    State(state): State<AppState>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    headers: HeaderMap,
) -> impl IntoResponse {
    let header_token = headers.get("authorization").and_then(|v| v.to_str().ok())
        .and_then(|v| v.strip_prefix("Bearer "))
        .map(str::to_owned);
    ws.max_frame_size(state.config.max_frame_bytes)
        .max_message_size(state.config.max_frame_bytes)
        .on_upgrade(move |socket| handle_socket(socket, state, peer, header_token))
}

async fn handle_socket(mut ws: WebSocket, state: AppState, peer: SocketAddr, header_token: Option<String>) {
    let init = match timeout(Duration::from_secs(state.config.connection_timeout_seconds), ws.recv()).await {
        Ok(Some(Ok(Message::Text(text)))) => text,
        Ok(Some(_)) => { let _ = send_error(&mut ws, "protocol_error", "first message must be JSON initialization").await; return; }
        _ => { let _ = send_error(&mut ws, "timeout", "initialization timed out").await; return; }
    };

    let init: InitMessage = match serde_json::from_str::<InitMessage>(&init) {
        Ok(v) if v.v == PROTOCOL_VERSION && v.kind == "init" => v,
        _ => { let _ = send_error(&mut ws, "protocol_error", "invalid initialization message").await; return; }
    };

    let supplied = init.auth.clone().or(header_token.clone());
    if !authenticate(&state.config.auth_tokens, supplied.as_deref()) {
        let _ = send_error(&mut ws, "authentication_failed", "authentication rejected").await;
        warn!(peer_ip = %peer.ip(), host = %init.host, "authentication rejected");
        return;
    }

    if init.port == 0 {
        let _ = send_error(&mut ws, "invalid_destination", "destination port is invalid").await;
        return;
    }
    if let Err(reason) = security::validate_host(&state.config.destination_allowlist, &init.host) {
        let _ = send_error(&mut ws, "invalid_destination", reason).await;
        warn!(peer_ip = %peer.ip(), host = %init.host, "destination rejected");
        return;
    }

    let resolved = match security::resolve_and_validate(&init.host, Duration::from_secs(state.config.connection_timeout_seconds)).await {
        Ok(addrs) => addrs,
        Err(reason) => { let _ = send_error(&mut ws, "invalid_destination", reason).await; return; }
    };

    let permit = match state.global_connections.clone().acquire_owned().await {
        Ok(p) => p,
        Err(_) => { let _ = send_error(&mut ws, "capacity", "gateway at capacity").await; return; }
    };

    let user_key = supplied.clone().unwrap_or_else(|| "anonymous".to_string());
    let per_user = {
        let mut users = state.per_user_connections.lock().await;
        users.entry(user_key).or_insert_with(|| Arc::new(Semaphore::new(state.config.max_connections_per_user))).clone()
    };
    let _per_user_permit = match per_user.acquire_owned().await {
        Ok(p) => p,
        Err(_) => { let _ = send_error(&mut ws, "capacity", "per-user connection limit reached").await; return; }
    };

    let tcp = match security::connect_resolved(resolved, init.port, Duration::from_secs(state.config.connection_timeout_seconds)).await {
        Ok(s) => s,
        Err(reason) => { let _ = send_error(&mut ws, "upstream_failed", reason).await; return; }
    };

    let _active = state.active_connections.fetch_add(1, Ordering::Relaxed);
    let payload = serde_json::to_string(&ServerMessage::Connected { v: PROTOCOL_VERSION }).unwrap_or_default();
    if ws.send(Message::Text(payload.into())).await.is_err() { return; }

    info!(peer_ip = %peer.ip(), host = %init.host, port = init.port, "tunnel connected");
    relay(ws, tcp, Duration::from_secs(state.config.idle_timeout_seconds), state.config.max_buffered_bytes, &init.host, init.port).await;
    state.active_connections.fetch_sub(1, Ordering::Relaxed);
    drop(permit);
}

fn authenticate(configured: &[String], supplied: Option<&str>) -> bool {
    if configured.is_empty() { return true; }
    supplied.is_some_and(|token| configured.iter().any(|valid| valid == token))
}

async fn send_error(ws: &mut WebSocket, code: &'static str, message: &'static str) -> Result<(), axum::Error> {
    let payload = serde_json::to_string(&ServerMessage::Error { v: PROTOCOL_VERSION, code, message }).unwrap_or_default();
    ws.send(Message::Text(payload.into())).await
}

async fn relay(mut ws: WebSocket, mut tcp: TcpStream, idle_timeout: Duration, max_buffered_bytes: usize, host: &str, port: u16) {
    let _ = idle_timeout;
    let (mut tcp_read, mut tcp_write) = tcp.split();
    let mut tcp_buf = vec![0u8; (max_buffered_bytes.min(65536)).max(1024)];
    let mut gateway_ping = tokio::time::interval(Duration::from_secs(5));
    gateway_ping.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);

    loop {
        let exit_reason: &str = tokio::select! {
            ws_message = ws.recv() => {
                match ws_message {
                    Some(Ok(Message::Binary(bytes))) => {
                        info!(host, port, bytes = bytes.len(), "gateway received WSS binary frame");
                        match tcp_write.write_all(&bytes).await {
                            Ok(_) => { info!(host, port, bytes = bytes.len(), "gateway wrote Minecraft bytes upstream"); continue; }
                            Err(error) => { warn!(host, port, %error, "gateway TCP write failed"); "tcp_write_failed" }
                        }
                    }
                    Some(Ok(Message::Text(text))) => {
                        if let Ok(Heartbeat { kind: "heartbeat", .. }) = serde_json::from_str::<Heartbeat<'_>>(&text) {
                            let pong = serde_json::to_string(&Heartbeat { v: PROTOCOL_VERSION, kind: "heartbeat" }).unwrap_or_default();
                            if ws.send(Message::Text(pong.into())).await.is_err() { "ws_pong_failed" } else { continue; }
                        } else if text.contains("\"close\"") {
                            "client_close_message"
                        } else { continue; }
                    }
                    Some(Ok(Message::Ping(payload))) => {
                        if ws.send(Message::Pong(payload)).await.is_err() { "ws_pong_failed" } else { continue; }
                    }
                    Some(Ok(Message::Close(frame))) => {
                        warn!(host, port, ?frame, "WebSocket closed by client");
                        "websocket_client_close"
                    }
                    Some(Ok(Message::Pong(_))) => continue,
                    None => "websocket_closed",
                    Some(Err(error)) => {
                        warn!(host, port, %error, "WebSocket receive error");
                        "websocket_receive_error"
                    }
                }
            }
            read = tcp_read.read(&mut tcp_buf) => {
                match read {
                    Ok(0) => {
                        warn!(host, port, "gateway upstream TCP EOF");
                        "tcp_upstream_eof"
                    }
                    Ok(n) => {
                        info!(host, port, bytes = n, "gateway received bytes from upstream TCP");
                        if ws.send(Message::Binary(tcp_buf[..n].to_vec().into())).await.is_err() { "ws_binary_send_failed" } else { continue; }
                    }
                    Err(error) => {
                        warn!(host, port, %error, "TCP read error");
                        "tcp_read_error"
                    }
                }
            }
            _ = gateway_ping.tick() => {
                if ws.send(Message::Ping(bytes::Bytes::from_static(b"WST"))).await.is_err() { "gateway_ping_failed" } else { continue; }
            }
        };
        warn!(host, port, reason = exit_reason, "tunnel relay closed");
        break;
    }

    let _ = send_error(&mut ws, "upstream_closed", "upstream TCP connection closed").await;
    info!(host = %host, port, "TCP connection to upstream closed");
}
