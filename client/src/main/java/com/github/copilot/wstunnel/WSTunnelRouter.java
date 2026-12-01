package com.github.copilot.wstunnel;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Keeps the original multiplayer destination while a redirected Netty connection is established. */
public final class WSTunnelRouter {
    private static WSTunnelClient.Config config;
    private static final Map<InetSocketAddress, InetSocketAddress> ACTIVE_DESTINATIONS = new ConcurrentHashMap<>();
    private static final ThreadLocal<InetSocketAddress> ORIGINAL_DESTINATION = new ThreadLocal<>();
    private static final Queue<InetSocketAddress> DESTINATION_QUEUE = new ConcurrentLinkedQueue<>();

    private WSTunnelRouter() {}

    public static void initialize(WSTunnelClient.Config cfg) {
        config = cfg;
    }

    public static boolean enabled() {
        return config != null && config.gatewayUrl != null && config.gatewayUrl.startsWith("wss://");
    }

    public static InetSocketAddress rememberDestination(InetSocketAddress destination) {
        if (!enabled() || isPingerThread()) return destination;
        InetSocketAddress gateway = gatewayAddress();
        ORIGINAL_DESTINATION.set(destination);
        ACTIVE_DESTINATIONS.put(gateway, destination);
        DESTINATION_QUEUE.offer(destination);
        return gateway;
    }

    public static InetSocketAddress originalDestination(InetSocketAddress gateway) {
        InetSocketAddress destination = ORIGINAL_DESTINATION.get();
        if (destination == null && gateway != null) destination = ACTIVE_DESTINATIONS.remove(gateway);
        ORIGINAL_DESTINATION.remove();
        return destination;
    }

    public static InetSocketAddress gatewayAddress() {
        URI uri = URI.create(config.gatewayUrl);
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Invalid WSTunnel gateway URL");
        }
        try {
            InetAddress address = InetAddress.getByName(host);
            if (address.isAnyLocalAddress()) {
                throw new IllegalArgumentException("WSTunnel gateway resolved to an unspecified address");
            }
            WSTunnelClient.LOGGER.info("WSTunnel gateway resolved to {}:{}", address.getHostAddress(), port);
            return new InetSocketAddress(address, port);
        } catch (Exception error) {
            WSTunnelClient.LOGGER.error("Unable to resolve WSTunnel gateway: {}", host, error);
            throw new IllegalStateException("Unable to resolve WSTunnel gateway", error);
        }
    }

    public static String gatewayUrl() { return config.gatewayUrl; }
    public static String authenticationToken() { return config.authenticationToken; }
    public static int timeoutSeconds() { return config.connectionTimeoutSeconds; }
    public static int maxBufferedBytes() { return config.maxBufferedBytes; }
    public static Queue<InetSocketAddress> destinationQueue() { return DESTINATION_QUEUE; }
    public static InetSocketAddress takeDestination() {
        InetSocketAddress destination = DESTINATION_QUEUE.poll();
        if (destination == null) destination = ORIGINAL_DESTINATION.get();
        return destination;
    }

    public static boolean isPingerThread() {
        String name = Thread.currentThread().getName();
        return name != null && name.startsWith("Server Pinger #");
    }
}
