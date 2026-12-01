# WSTunnel Gateway

Standalone Axum/Tokio WebSocket-to-TCP gateway.

```bash
cp config.example.toml config.toml
cargo run --release
```

Set `WS_TUNNEL_CONFIG=/path/to/config.toml`. The gateway listens on `listen` and exposes `/tunnel` and `/health`.

Authentication is required when `auth_tokens` is non-empty. Send a token in `Authorization: Bearer ...` or in the protocol initialization message.

The default policy blocks loopback, private, link-local, multicast, documentation, reserved, and special IPv4/IPv6 ranges. Non-empty `destination_allowlist` is an additional exact-host or `*.domain` policy.
