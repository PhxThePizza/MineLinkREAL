package com.github.copilot.wstunnel.mixin;

import java.net.InetSocketAddress;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.github.copilot.wstunnel.WSTunnelClient;
import com.github.copilot.wstunnel.WSTunnelNettyHandlers;
import com.github.copilot.wstunnel.WSTunnelRouter;

import io.netty.channel.ChannelPipeline;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;
import net.minecraft.network.handler.PacketSizeLogger;

/** Redirects multiplayer address resolution and inserts the WSS byte-stream adapter. */
@Mixin(ClientConnection.class)
public abstract class ClientConnectionMixin {
    @ModifyVariable(method = "connect(Ljava/net/InetSocketAddress;Lnet/minecraft/network/NetworkingBackend;Lnet/minecraft/network/ClientConnection;)Lio/netty/channel/ChannelFuture;",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static InetSocketAddress wstunnel$redirectAddress(InetSocketAddress address) {
        if (address == null) return null;
        return WSTunnelRouter.rememberDestination(address);
    }

    @ModifyVariable(method = "connect(Ljava/net/InetSocketAddress;Lnet/minecraft/network/NetworkingBackend;Lnet/minecraft/util/profiler/MultiValueDebugSampleLogImpl;)Lnet/minecraft/network/ClientConnection;",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static InetSocketAddress wstunnel$redirectProfilerAddress(InetSocketAddress address) {
        if (address == null) return null;
        return WSTunnelRouter.rememberDestination(address);
    }

    @Inject(method = "addHandlers(Lio/netty/channel/ChannelPipeline;Lnet/minecraft/network/NetworkSide;ZLnet/minecraft/network/handler/PacketSizeLogger;)V",
            at = @At("HEAD"))
    private static void wstunnel$addWebSocketHandlers(ChannelPipeline pipeline, NetworkSide side, boolean local, PacketSizeLogger packetSizeLogger, CallbackInfo ci) {
        if (!WSTunnelRouter.enabled() || local) return;
        try {
            InetSocketAddress destination = WSTunnelRouter.takeDestination();
            if (destination == null) {
                WSTunnelClient.LOGGER.info("WSTunnel pipeline skipped; no redirected destination queued");
                return;
            }
            WSTunnelClient.LOGGER.info("WSTunnel installing transport for destination {}:{}", destination.getHostString(), destination.getPort());
            pipeline.channel().attr(WSTunnelNettyHandlers.DESTINATION).set(destination);
            pipeline.addFirst("wstunnel_transport", new WSTunnelNettyHandlers.JdkWebSocketTransport());
        } catch (Exception error) {
            WSTunnelClient.LOGGER.error("Failed to configure WSTunnel pipeline", error);
        }
    }
}
