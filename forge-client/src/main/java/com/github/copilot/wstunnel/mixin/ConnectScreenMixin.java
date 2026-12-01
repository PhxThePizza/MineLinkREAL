package com.github.copilot.wstunnel.mixin;

import java.net.InetSocketAddress;

import com.github.copilot.wstunnel.WSTunnelForge;
import com.github.copilot.wstunnel.WSTunnelRouter;

import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(net.minecraft.client.gui.screens.ConnectScreen.class)
public abstract class ConnectScreenMixin {
    @ModifyVariable(
            method = "startConnecting(Lnet/minecraft/client/gui/screens/Screen;Lnet/minecraft/client/Minecraft;Lnet/minecraft/client/multiplayer/resolver/ServerAddress;Lnet/minecraft/client/multiplayer/ServerData;Z)V",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 2)
    private static ServerAddress wstunnel$redirectServerAddress(ServerAddress address) {
        if (address == null || !WSTunnelRouter.enabled()) return address;
        try {
            InetSocketAddress original = new InetSocketAddress(address.getHost(), address.getPort());
            InetSocketAddress gateway = WSTunnelRouter.rememberDestination(original);
            WSTunnelForge.LOGGER.info("WSTunnel redirecting real join {}:{} to {}:{}",
                    address.getHost(), address.getPort(),
                    gateway.getHostString(), gateway.getPort());
            return new ServerAddress(gateway.getHostString(), gateway.getPort());
        } catch (Exception error) {
            WSTunnelForge.LOGGER.error("WSTunnel failed to redirect Forge server join", error);
            return address;
        }
    }
}
