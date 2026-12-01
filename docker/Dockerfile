FROM rust:1.93 AS build
WORKDIR /app
COPY gateway/Cargo.toml gateway/Cargo.lock* ./
COPY gateway/src ./src
RUN cargo build --release

FROM debian:trixie-slim
RUN apt-get update && apt-get install -y ca-certificates && rm -rf /var/lib/apt/lists/*
COPY --from=build /app/target/release/ws-tunnel-gateway /usr/local/bin/ws-tunnel-gateway
COPY gateway/config.example.toml /config.toml
ENV WS_TUNNEL_CONFIG=/config.toml
EXPOSE 8080
USER 65534:65534
ENTRYPOINT ["/usr/local/bin/ws-tunnel-gateway"]
