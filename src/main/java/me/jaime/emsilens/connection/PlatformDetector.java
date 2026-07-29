package me.jaime.emsilens.connection;

import java.lang.reflect.Method;
import java.util.UUID;

public final class PlatformDetector {
    private final Method floodgateInstance;
    private final Method floodgateCheck;
    private final Method geyserInstance;
    private final Method geyserConnection;

    public PlatformDetector() {
        Method resolvedFloodgateInstance = null;
        Method resolvedFloodgateCheck = null;
        Method resolvedGeyserInstance = null;
        Method resolvedGeyserConnection = null;

        try {
            final Class<?> floodgate = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            resolvedFloodgateInstance = floodgate.getMethod("getInstance");
            resolvedFloodgateCheck = floodgate.getMethod("isFloodgatePlayer", UUID.class);
        } catch (ReflectiveOperationException ignored) {
            // Floodgate es una dependencia opcional.
        }

        try {
            final Class<?> geyser = Class.forName("org.geysermc.geyser.api.GeyserApi");
            resolvedGeyserInstance = geyser.getMethod("api");
            resolvedGeyserConnection = geyser.getMethod("connectionByUuid", UUID.class);
        } catch (ReflectiveOperationException ignored) {
            // Geyser es una dependencia opcional.
        }

        this.floodgateInstance = resolvedFloodgateInstance;
        this.floodgateCheck = resolvedFloodgateCheck;
        this.geyserInstance = resolvedGeyserInstance;
        this.geyserConnection = resolvedGeyserConnection;
    }

    public boolean isBedrock(final UUID playerId) {
        if (this.checkFloodgate(playerId)) return true;
        return this.checkGeyser(playerId);
    }

    public boolean floodgateAvailable() {
        return this.floodgateInstance != null && this.floodgateCheck != null;
    }

    public boolean geyserAvailable() {
        return this.geyserInstance != null && this.geyserConnection != null;
    }

    private boolean checkFloodgate(final UUID playerId) {
        if (!this.floodgateAvailable()) return false;
        try {
            final Object api = this.floodgateInstance.invoke(null);
            return Boolean.TRUE.equals(this.floodgateCheck.invoke(api, playerId));
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return false;
        }
    }

    private boolean checkGeyser(final UUID playerId) {
        if (!this.geyserAvailable()) return false;
        try {
            final Object api = this.geyserInstance.invoke(null);
            return api != null && this.geyserConnection.invoke(api, playerId) != null;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return false;
        }
    }
}
