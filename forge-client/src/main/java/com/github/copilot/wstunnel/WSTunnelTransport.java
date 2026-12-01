package com.github.copilot.wstunnel;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.util.AttributeKey;

public final class WSTunnelTransport {
    private WSTunnelTransport() {}

    public static final AttributeKey<InetSocketAddress> DESTINATION =
            AttributeKey.valueOf("wstunnel_destination");

    public static final class Handler extends ChannelDuplexHandler {
        private WebSocket websocket;
        private ChannelHandlerContext handlerContext;
        private boolean initialized;
        private final java.io.ByteArrayOutputStream binaryAccumulator = new java.io.ByteArrayOutputStream();
        private CompletableFuture<Void> sendTail = CompletableFuture.completedFuture(null);
        private final Queue<PendingWrite> pendingWrites = new ArrayDeque<>();
        private boolean flushingWrites;
        private ScheduledFuture<?> heartbeatTask;

        @Override
        public void handlerAdded(ChannelHandlerContext ctx) {
            handlerContext = ctx;
            InetSocketAddress target = ctx.channel().attr(DESTINATION).get();
            if (target == null) target = WSTunnelRouter.takeDestination();
            if (target == null) { ctx.close(); return; }

            URI uri;
            try {
                uri = URI.create(WSTunnelRouter.gatewayUrl());
            } catch (Exception error) {
                ctx.close();
                WSTunnelForge.LOGGER.error("Invalid WSTunnel gateway URL", error);
                return;
            }

            InetSocketAddress finalTarget = target;
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(WSTunnelRouter.timeoutSeconds()))
                    .build();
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
                        String json = "{\"v\":1,\"type\":\"init\",\"host\":"
                                + javaString(finalTarget.getHostString())
                                + ",\"port\":" + finalTarget.getPort()
                                + (auth.isEmpty() ? "" : ",\"auth\":" + javaString(auth))
                                + "}";
                        ws.sendText(json, true).whenComplete((ok, error) -> ctx.executor().execute(() -> {
                            if (error != null) {
                                ctx.close();
                            } else {
                                initialized = true;
                                WSTunnelForge.LOGGER.info("WSTunnel WebSocket initialized for {}:{}", finalTarget.getHostString(), finalTarget.getPort());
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
                            if (complete.length > 0) {
                                ctx.fireChannelRead(ctx.alloc().buffer(complete.length).writeBytes(complete));
                            }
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
                            WSTunnelForge.LOGGER.info("WSTunnel upstream connection accepted");
                        } else if (json.contains("\"type\":\"error\"") || json.contains("\"type\":\"close\"")) {
                            WSTunnelForge.LOGGER.warn("WSTunnel gateway closed the session: {}", json);
                            ctx.close();
                        }
                        ws.request(1);
                    });
                    return null;
                }

                @Override
                public CompletionStage<?> onPong(WebSocket ws, ByteBuffer message) {
                    ws.request(1);
                    return null;
                }

                @Override
                public void onError(WebSocket ws, Throwable error) {
                    ctx.executor().execute(() -> {
                        WSTunnelForge.LOGGER.error("WSTunnel WebSocket failed", error);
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
            int readable = byteBuf.readableBytes();
            byte[] bytes = new byte[readable];
            byteBuf.readBytes(bytes);
            byteBuf.release();
            WSTunnelForge.LOGGER.info("WSTunnel queued {} Minecraft outbound bytes", readable);
            synchronized (pendingWrites) { pendingWrites.add(new PendingWrite(bytes, promise)); }
            flushPendingWrites();
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            if (heartbeatTask != null) heartbeatTask.cancel(false);
            if (websocket != null) websocket.sendClose(WebSocket.NORMAL_CLOSURE, "channel closed");
            super.channelInactive(ctx);
        }

        private void startHeartbeat(ChannelHandlerContext ctx) {
            if (heartbeatTask != null) return;
            heartbeatTask = ctx.executor().scheduleAtFixedRate(() -> {
                if (!ctx.channel().isActive() || websocket == null) return;
                websocket.sendPing(ByteBuffer.wrap(new byte[]{0x57, 0x53}));
            }, 5, 5, TimeUnit.SECONDS);
        }

        private void flushPendingWrites() {
            if (!initialized || websocket == null) return;
            synchronized (pendingWrites) {
                if (flushingWrites) return;
                flushingWrites = true;
            }
            PendingWrite pending;
            synchronized (pendingWrites) { pending = pendingWrites.poll(); }
            if (pending == null) {
                synchronized (pendingWrites) { flushingWrites = false; }
                return;
            }
            WSTunnelForge.LOGGER.info("WSTunnel sending {} Minecraft outbound bytes over WSS", pending.bytes.length);
            sendTail = sendTail.thenCompose(ignored ->
                    websocket.sendBinary(ByteBuffer.wrap(pending.bytes), true).thenApply(ignoredWebSocket -> null));
            sendTail.whenComplete((ok, error) -> handlerContext.executor().execute(() -> {
                if (error != null) pending.promise.setFailure(error); else pending.promise.setSuccess();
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
}
