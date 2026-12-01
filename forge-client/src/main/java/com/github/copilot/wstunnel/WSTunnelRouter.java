package com.github.copilot.wstunnel;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

public final class WSTunnelRouter {
    private static WSTunnelConfig config;
    private static final ThreadLocal<InetSocketAddress> ORIGINAL = new ThreadLocal<>();
    private static final Queue<InetSocketAddress> QUEUE = new ConcurrentLinkedQueue<>();

    private WSTunnelRouter() {}

    public static void initialize(WSTunnelConfig cfg) { config = cfg; }

    public static boolean enabled() {
        return config != null && config.gatewayUrl != null && config.gatewayUrl.startsWith("wss://");
    }

    public static InetSocketAddress rememberDestination(InetSocketAddress destination) {
        if (!enabled() || isPingerThread() || isGatewayDestination(destination)) return destination;
        ORIGINAL.set(destination);
        QUEUE.offer(destination);
        return gatewayAddress();
    }

    public static InetSocketAddress takeDestination() {
        InetSocketAddress destination = QUEUE.poll();
        return destination == null ? ORIGINAL.get() : destination;
    }

    public static InetSocketAddress gatewayAddress() {
        URI uri = URI.create(config.gatewayUrl);
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new IllegalArgumentException("Invalid WSTunnel gateway URL");
        try {
            InetAddress address = InetAddress.getByName(host);
            WSTunnelForge.LOGGER.info("WSTunnel gateway resolved to {}:{}", address.getHostAddress(), port);
            return new InetSocketAddress(address, port);
        } catch (Exception error) {
            throw new IllegalStateException("Unable to resolve WSTunnel gateway", error);
        }
    }

    public static String gatewayUrl() { return config == null ? "" : config.gatewayUrl; }
    public static String authenticationToken() { return config == null ? "" : config.authenticationToken; }
    public static int timeoutSeconds() { return config == null ? 15 : config.connectionTimeoutSeconds; }

    public static boolean isPingerThread() {
        String name = Thread.currentThread().getName();
        return name != null && name.startsWith("Server Pinger #");
    }

    public static boolean isGatewayDestination(InetSocketAddress destination) {
        if (destination == null) return false;
        try {
            URI uri = URI.create(config.gatewayUrl);
            String gatewayHost = uri.getHost();
            if (gatewayHost != null && gatewayHost.equalsIgnoreCase(destination.getHostString())) return true;
            InetAddress gatewayAddress = InetAddress.getByName(gatewayHost);
            return gatewayAddress.equals(destination.getAddress());
        } catch (Exception error) {
            return false;
        }
    }
}
