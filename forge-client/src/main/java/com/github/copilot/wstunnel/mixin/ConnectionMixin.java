package com.github.copilot.wstunnel.mixin;

import com.github.copilot.wstunnel.WSTunnelForge;
import com.github.copilot.wstunnel.WSTunnelRouter;
import com.github.copilot.wstunnel.WSTunnelTransport;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
public abstract class ConnectionMixin {
    @Inject(method = "channelActive(Lio/netty/channel/ChannelHandlerContext;)V", at = @At("HEAD"))
    private void wstunnel$addTransport(ChannelHandlerContext context, CallbackInfo ci) {
        if (!WSTunnelRouter.enabled()) return;
        try {
            java.net.InetSocketAddress destination = WSTunnelRouter.takeDestination();
            if (destination == null) return;

            ChannelPipeline pipeline = context.pipeline();
            if (pipeline.get("wstunnel_transport") != null) return;
            WSTunnelForge.LOGGER.info("WSTunnel installing transport for destination {}:{}", destination.getHostString(), destination.getPort());
            pipeline.channel().attr(WSTunnelTransport.DESTINATION).set(destination);
            pipeline.addFirst("wstunnel_transport", new WSTunnelTransport.Handler());
        } catch (Exception error) {
            WSTunnelForge.LOGGER.error("Failed to install WSTunnel transport", error);
        }
    }
}
