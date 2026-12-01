package com.github.copilot.wstunnel;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod("wstunnel")
public final class WSTunnelForge {
    public static final Logger LOGGER = LoggerFactory.getLogger("WSTunnelForge");

    public WSTunnelForge() {
        try {
            WSTunnelRouter.initialize(WSTunnelConfig.load(FMLPaths.CONFIGDIR.get().resolve("wstunnel.json")));
            LOGGER.info("WSTunnel Forge initialized; gateway: {}", WSTunnelConfig.redactGateway(WSTunnelRouter.gatewayUrl()));
        } catch (Exception error) {
            LOGGER.error("Failed to initialize WSTunnel Forge", error);
        }
    }
}
