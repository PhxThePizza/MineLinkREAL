# Minecraft WebSocket Tunnel

A transparent Minecraft Java Edition TCP-over-secure-WebSocket tunnel. The destination Minecraft server receives an ordinary TCP connection and requires no modification.

## Layout

- `gateway/`: Rust Axum/Tokio gateway.
- `client/`: Fabric Java mod for Minecraft 1.21.11.
- `forge-client/`: Forge mod for Minecraft 1.20.1.
- `protocol/`: transport protocol specification.
- `docs/`: architecture and development documentation.
- `docker/`: container deployment.

## Quick start

1. Configure `gateway/config.toml` and run `cargo run --release` in `gateway/`.
2. Build the Fabric mod in `client/` and install it in Minecraft 1.21.11.
3. Enter a gateway in `config/wstunnel.json` and the normal multiplayer address in Minecraft.

## Forge 1.20.1

1. Build the mod with Java 17:

   ```bash
   cd forge-client
   export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
   ./gradlew build
   ```

2. Install `build/libs/wstunnel-forge-0.1.0.jar` into the Forge 1.20.1 `mods/` directory.
3. Add the same `gatewayUrl` and `authenticationToken` values as the Fabric client to `config/wstunnel.json`.
