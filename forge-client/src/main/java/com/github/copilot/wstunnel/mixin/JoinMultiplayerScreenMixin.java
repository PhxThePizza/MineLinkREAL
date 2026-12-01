package com.github.copilot.wstunnel.mixin;

import java.net.InetSocketAddress;

import com.github.copilot.wstunnel.WSTunnelForge;
import com.github.copilot.wstunnel.WSTunnelRouter;

import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(JoinMultiplayerScreen.class)
public abstract class JoinMultiplayerScreenMixin {
    @ModifyVariable(
            method = "m_99702_(Lnet/minecraft/client/multiplayer/ServerData;)V",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0)
    private ServerData wstunnel$redirectJoin(ServerData serverData) {
        if (serverData == null || !WSTunnelRouter.enabled()) return serverData;
        try {
            String host = serverData.ip;
            int port = 25565;
            int separator = host.lastIndexOf(':');
            if (separator > -1) {
                port = Integer.parseInt(host.substring(separator + 1));
                host = host.substring(0, separator);
            }
            InetSocketAddress original = new InetSocketAddress(host, port);
            if (WSTunnelRouter.isGatewayDestination(original)) return serverData;
            InetSocketAddress gateway = WSTunnelRouter.rememberDestination(original);
            WSTunnelForge.LOGGER.info("WSTunnel redirecting real join {}:{} to {}:{}",
                    host, port, gateway.getHostString(), gateway.getPort());
            serverData.ip = gateway.getHostString() + ":" + gateway.getPort();
            return serverData;
        } catch (Exception error) {
            WSTunnelForge.LOGGER.error("WSTunnel failed to redirect Forge multiplayer join", error);
            return serverData;
        }
    }
}
