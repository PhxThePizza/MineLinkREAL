# Development

## Gateway

```bash
cd gateway
cp config.example.toml config.toml
cargo test
cargo run --release
```

Local echo validation: implement a TCP listener and connect through a WebSocket client using `/tunnel` with `host` set to a permitted local test name or literal public test address. Loopback destinations are intentionally blocked in the production policy.

## Client

```bash
cd client
./gradlew build
```

Java 21 and Gradle 9 are required. Use the pinned Yarn/Fabric versions in `build.gradle`.

## Validation

1. Run Rust unit tests and echo tests.
2. Test fragmented and concurrent WebSocket frames.
3. Run a local Minecraft server and join through the gateway.
4. Verify login, encryption, compression, movement, chunks, and clean disconnect.
5. Only test public Minecraft destinations with written authorization.
