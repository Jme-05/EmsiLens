package me.jaime.emsilens.connection;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import me.jaime.emsilens.verification.VerificationState;

public record ConnectionProfile(
    UUID playerId,
    String playerName,
    Instant joinedAt,
    Instant inspectedAt,
    String serverMinecraftVersion,
    String clientBrand,
    int protocolVersion,
    ClientClassification classification,
    List<String> modIdentifiers,
    List<String> detectedMods,
    int pingMillis,
    String locale,
    int clientViewDistance,
    long sessionDurationSeconds,
    VerificationState verification
) {
    public ConnectionProfile {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(joinedAt, "joinedAt");
        Objects.requireNonNull(inspectedAt, "inspectedAt");
        Objects.requireNonNull(serverMinecraftVersion, "serverMinecraftVersion");
        Objects.requireNonNull(clientBrand, "clientBrand");
        Objects.requireNonNull(classification, "classification");
        Objects.requireNonNull(locale, "locale");
        Objects.requireNonNull(verification, "verification");
        modIdentifiers = List.copyOf(modIdentifiers);
        detectedMods = List.copyOf(detectedMods);
    }

    public ConnectionProfile withVerification(final VerificationState newVerification, final Instant time) {
        return new ConnectionProfile(
            this.playerId,
            this.playerName,
            this.joinedAt,
            time,
            this.serverMinecraftVersion,
            this.clientBrand,
            this.protocolVersion,
            this.classification,
            this.modIdentifiers,
            this.detectedMods,
            this.pingMillis,
            this.locale,
            this.clientViewDistance,
            this.sessionDurationSeconds,
            newVerification
        );
    }
}
