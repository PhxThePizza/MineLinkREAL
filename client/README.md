# WSTunnel Fabric Client

Target: Minecraft 1.21.11, Fabric Loader 0.20.1, Fabric API 0.141.6+1.21.11.

```bash
./gradlew build
```

Place `build/libs/wstunnel-0.1.0.jar` in your Minecraft `mods` directory.

Create `<config>/wstunnel.json`:

```json
{
  "gatewayUrl": "wss://tunnel.example.com/tunnel",
  "connectionTimeoutSeconds": 15,
  "authenticationToken": "",
  "logging": "INFO",
  "maxBufferedBytes": 4194304
}
```

Use a normal multiplayer server address. The mod retains it and sends it to the gateway in the versioned initialization frame. It does not modify Minecraft packet bytes. Integrated single-player remains unchanged.
