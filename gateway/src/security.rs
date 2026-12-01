use std::{net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr}, time::Duration};
use tokio::net::TcpStream;

pub fn validate_host(allowlist: &[String], host: &str) -> Result<(), &'static str> {
    if host.is_empty() || host.len() > 253 { return Err("destination hostname is invalid"); }
    if host.chars().any(|c| !(c.is_ascii_alphanumeric() || c == '.' || c == '-' || c == ':')) {
        return Err("destination hostname contains invalid characters");
    }
    let host = host.trim_end_matches('.').to_ascii_lowercase();
    if let Ok(ip) = host.parse::<IpAddr>() {
        if ip_is_blocked(ip) { return Err("destination IP is blocked"); }
        if !allowlist.is_empty() && !allowlist_allows(allowlist, &host) {
            return Err("destination is not allowlisted");
        }
        return Ok(());
    }
    if host.split('.').any(|label| label.is_empty() || label.len() > 63) {
        return Err("destination hostname is invalid");
    }
    if !allowlist.is_empty() && !allowlist_allows(allowlist, &host) {
        return Err("destination is not allowlisted");
    }
    Ok(())
}

fn allowlist_allows(allowlist: &[String], host: &str) -> bool {
    allowlist.iter().any(|entry| {
        let entry = entry.trim().to_ascii_lowercase();
        if let Some(suffix) = entry.strip_prefix("*." ) { host == suffix || host.ends_with(&format!(".{suffix}")) }
        else { entry == host }
    })
}

pub async fn resolve_and_validate(host: &str, timeout: Duration) -> Result<Vec<IpAddr>, &'static str> {
    if let Ok(ip) = host.parse::<IpAddr>() {
        if ip_is_blocked(ip) { return Err("destination IP is blocked"); }
        return Ok(vec![ip]);
    }
    let result = tokio::time::timeout(timeout, tokio::net::lookup_host((host, 0))).await
        .map_err(|_| "DNS resolution timed out")?
        .map_err(|_| "DNS resolution failed")?;
    let ips: Vec<IpAddr> = result.map(|a| a.ip()).collect();
    if ips.is_empty() { return Err("destination resolved to no addresses"); }
    let public: Vec<IpAddr> = ips.into_iter().filter(|ip| !ip_is_blocked(*ip)).collect();
    if public.is_empty() { return Err("destination resolved only to blocked addresses"); }
    Ok(public)
}

pub async fn connect_resolved(addrs: Vec<IpAddr>, port: u16, timeout: Duration) -> Result<TcpStream, &'static str> {
    let mut last_error = "all resolved destination connections failed";
    for ip in addrs {
        let addr = SocketAddr::new(ip, port);
        match tokio::time::timeout(timeout, TcpStream::connect(addr)).await {
            Ok(Ok(stream)) => {
                let _ = stream.set_nodelay(true);
                let socket_ref = socket2::SockRef::from(&stream);
                let keepalive = socket2::TcpKeepalive::new()
                    .with_time(Duration::from_secs(10))
                    .with_interval(Duration::from_secs(5))
                    .with_retries(3);
                let _ = socket_ref.set_tcp_keepalive(&keepalive);
                return Ok(stream);
            }
            Ok(Err(error)) => { tracing::debug!(%addr, error = %error, "upstream connection failed"); last_error = "all resolved destination connections failed"; }
            Err(_) => last_error = "upstream connection timed out",
        }
    }
    Err(last_error)
}

fn ip_is_blocked(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(ip) => ip_is_blocked_v4(ip),
        IpAddr::V6(ip) => ip_is_blocked_v6(ip),
    }
}

fn ip_is_blocked_v4(ip: Ipv4Addr) -> bool {
    let o = ip.octets();
    o[0] == 0 || o[0] == 10 || o[0] >= 224
        || (o[0] == 127)
        || (o[0] == 169 && o[1] == 254)
        || (o[0] == 172 && (16..=31).contains(&o[1]))
        || (o[0] == 192 && o[1] == 168)
        || (o[0] == 100 && (64..=127).contains(&o[1]))
        || (o[0] == 198 && (o[1] == 18 || o[1] == 19))
        || (o[0] == 192 && o[1] == 0 && o[2] == 0)
        || (o[0] == 192 && o[1] == 0 && o[2] == 2)
        || (o[0] == 198 && o[1] == 51 && o[2] == 100)
        || (o[0] == 203 && o[1] == 0 && o[2] == 113)
        || (o[0] == 255)
}

fn ip_is_blocked_v6(ip: Ipv6Addr) -> bool {
    ip.is_unspecified() || ip.is_loopback() || ip.is_multicast()
        || ip.is_unique_local() || ip.is_unicast_link_local()
        || (ip.segments()[0] & 0xffc0) == 0x2002
        || (ip.segments()[0] & 0xffc0) == 0x3ff0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_loopback_and_private_addresses() {
        assert!(validate_host(&[], "127.0.0.1").is_err());
        assert!(validate_host(&[], "10.0.0.1").is_err());
        assert!(validate_host(&[], "192.168.1.2").is_err());
        assert!(validate_host(&[], "::1").is_err());
    }

    #[test]
    fn allowlist_supports_exact_and_wildcard_hosts() {
        let allow = vec!["mc.example.net".to_string(), "*.games.example".to_string()];
        assert!(validate_host(&allow, "mc.example.net").is_ok());
        assert!(validate_host(&allow, "eu.games.example").is_ok());
        assert!(validate_host(&allow, "other.invalid").is_err());
    }
}
