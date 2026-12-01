package com.github.copilot.wstunnel;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.CompletionStage;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;

/** Bridges Minecraft's existing Netty byte pipeline directly to a JDK WSS WebSocket. */
public final class WSTunnelNettyHandlers {
    private WSTunnelNettyHandlers() {}

    public static final class JdkWebSocketTransport extends ChannelDuplexHandler {
        private WebSocket websocket;
        private ChannelHandlerContext handlerContext;
        private boolean initialized;
        private final java.io.ByteArrayOutputStream binaryAccumulator = new java.io.ByteArrayOutputStream();
        private java.util.concurrent.CompletableFuture<Void> sendTail = java.util.concurrent.CompletableFuture.completedFuture(null);
        private final Queue<PendingWrite> pendingWrites = new ArrayDeque<>();
        private boolean flushingWrites;
        private java.util.concurrent.ScheduledFuture<?> heartbeatTask;

        @Override
        public void handlerAdded(ChannelHandlerContext ctx) {
            handlerContext = ctx;
            URI uri;
            try {
                uri = URI.create(WSTunnelRouter.gatewayUrl());
            } catch (Exception error) {
                ctx.close();
                WSTunnelClient.LOGGER.error("Invalid WSTunnel gateway URL", error);
                return;
            }

            java.net.InetSocketAddress destination = ctx.channel().attr(DESTINATION).get();
            if (destination == null) {
                destination = WSTunnelRouter.takeDestination();
            }
            if (destination == null) {
                ctx.close();
                return;
            }

            final java.net.InetSocketAddress target = destination;
            HttpClient client = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(WSTunnelRouter.timeoutSeconds())).build();
            WebSocket.Builder builder = client.newWebSocketBuilder();
            if (!WSTunnelRouter.authenticationToken().isEmpty()) {
                builder.header("Authorization", "Bearer " + WSTunnelRouter.authenticationToken());
            }

            builder.buildAsync(uri, new WebSocket.Listener() {
                @Override
                public void onOpen(WebSocket ws) {
                    ctx.executor().execute(() -> {
                        websocket = ws;
                        ws.request(1);
                        String auth = WSTunnelRouter.authenticationToken();
                        String escapedAuth = auth == null ? "" : auth.replace("\\", "\\\\").replace("\"", "\\\"");
                        String json = "{\"v\":1,\"type\":\"init\",\"host\":"
                                + javaString(target.getHostString())
                                + ",\"port\":" + target.getPort()
                                + (escapedAuth.isEmpty() ? "" : ",\"auth\":\"" + escapedAuth + "\"")
                                + "}";
                        ws.sendText(json, true).whenComplete((ok, error) -> ctx.executor().execute(() -> {
                            if (error != null) {
                                ctx.close();
                            } else {
                                initialized = true;
                                WSTunnelClient.LOGGER.info("WSTunnel WebSocket initialized for {}:{}", target.getHostString(), target.getPort());
                                startHeartbeat(ctx);
                                flushPendingWrites();
                            }
                        }));
                    });
                }

                @Override
                public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
                    byte[] chunk = new byte[data.remaining()];
                    data.get(chunk);
                    ctx.executor().execute(() -> {
                        binaryAccumulator.writeBytes(chunk);
                        if (last) {
                            byte[] complete = binaryAccumulator.toByteArray();
                            binaryAccumulator.reset();
                            if (complete.length > 0) ctx.fireChannelRead(ctx.alloc().buffer(complete.length).writeBytes(complete));
                        }
                        ws.request(1);
                    });
                    return null;
                }

                @Override
                public CompletionStage<?> onText(WebSocket ws, CharSequence text, boolean last) {
                    String json = text.toString();
                    ctx.executor().execute(() -> {
                        if (json.contains("\"type\":\"connected\"")) {
                            WSTunnelClient.LOGGER.info("WSTunnel upstream connection accepted");
                        } else if (json.contains("\"type\":\"error\"") || json.contains("\"type\":\"close\"")) {
                            WSTunnelClient.LOGGER.warn("WSTunnel gateway closed the session: {}", json);
                            ctx.close();
                        }
                        ws.request(1);
                    });
                    return null;
                }

                @Override
                public CompletionStage<?> onPong(WebSocket ws, ByteBuffer message) {
                    WSTunnelClient.LOGGER.debug("WSTunnel WebSocket Pong received");
                    ws.request(1);
                    return null;
                }

                @Override
                public void onError(WebSocket ws, Throwable error) {
                    ctx.executor().execute(() -> {
                        WSTunnelClient.LOGGER.error("WSTunnel WebSocket failed", error);
                        ctx.close();
                    });
                }

                @Override
                public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
                    ctx.executor().execute(ctx::close);
                    return null;
                }
            });
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) {
            if (!(message instanceof ByteBuf byteBuf)) {
                ctx.write(message, promise);
                return;
            }
            if (websocket == null) {
                byte[] bytes = new byte[byteBuf.readableBytes()];
                byteBuf.readBytes(bytes);
                byteBuf.release();
                synchronized (pendingWrites) { pendingWrites.add(new PendingWrite(bytes, promise)); }
                return;
            }

            byte[] bytes = new byte[byteBuf.readableBytes()];
            byteBuf.readBytes(bytes);
            byteBuf.release();

            synchronized (pendingWrites) {
                pendingWrites.add(new PendingWrite(bytes, promise));
            }
            flushPendingWrites();
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            if (heartbeatTask != null) {
                heartbeatTask.cancel(false);
                heartbeatTask = null;
            }
            if (websocket != null) websocket.sendClose(WebSocket.NORMAL_CLOSURE, "channel closed");
            super.channelInactive(ctx);
        }

        private void startHeartbeat(ChannelHandlerContext ctx) {
            if (heartbeatTask != null) return;
            heartbeatTask = ctx.executor().scheduleAtFixedRate(() -> {
                if (!ctx.channel().isActive() || websocket == null) {
                    if (heartbeatTask != null) heartbeatTask.cancel(false);
                    return;
                }
                websocket.sendPing(ByteBuffer.wrap(new byte[]{0x57, 0x53})).whenComplete((ok, error) -> {
                    if (error != null) {
                        WSTunnelClient.LOGGER.warn("WSTunnel WebSocket Ping failed", error);
                    } else {
                        WSTunnelClient.LOGGER.debug("WSTunnel WebSocket Ping sent");
                    }
                });
            }, 5, 5, java.util.concurrent.TimeUnit.SECONDS);
        }

        private void flushPendingWrites() {
            if (!initialized || websocket == null) return;
            synchronized (pendingWrites) {
                if (flushingWrites) return;
                flushingWrites = true;
            }

            PendingWrite pending;
            synchronized (pendingWrites) {
                pending = pendingWrites.poll();
            }
            if (pending == null) {
                synchronized (pendingWrites) { flushingWrites = false; }
                return;
            }

            sendTail = sendTail.thenCompose(ignored ->
                    websocket.sendBinary(ByteBuffer.wrap(pending.bytes), true).thenApply(ignoredWebSocket -> null));
            sendTail.whenComplete((ok, error) -> handlerContext.executor().execute(() -> {
                if (error != null) pending.promise.setFailure(error);
                else pending.promise.setSuccess();
                synchronized (pendingWrites) { flushingWrites = false; }
                flushPendingWrites();
            }));
        }

        private static String javaString(String value) {
            String escaped = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
            return "\"" + escaped + "\"";
        }

        private record PendingWrite(byte[] bytes, ChannelPromise promise) {}
    }

    public static final io.netty.util.AttributeKey<java.net.InetSocketAddress> DESTINATION =
            io.netty.util.AttributeKey.valueOf("wstunnel_destination");
}
