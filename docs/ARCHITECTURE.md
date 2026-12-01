# Architecture

```text
Minecraft Client
  -> Netty Pipeline
  -> WSTunnel client transport
  -> WSS
  -> Rust Axum gateway
  -> resolved public TCP SocketAddr
  -> ordinary Minecraft server
```

The gateway never parses Minecraft packets. Binary WebSocket frames are simply concatenated to a TCP byte stream and TCP reads are emitted as binary frames. This preserves login, encryption, compression, chunk data, and packet ordering.

Security boundaries are enforced before upstream connection: authentication, destination allowlist, DNS resolution, IP range blocking, resolved-address pinning, frame limits, idle timeout, and global/per-user connection limits.
