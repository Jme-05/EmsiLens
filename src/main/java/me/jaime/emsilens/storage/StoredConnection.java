package me.jaime.emsilens.storage;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import me.jaime.emsilens.connection.ClientPlatform;
import me.jaime.emsilens.connection.Confidence;
import me.jaime.emsilens.connection.DetectionEvidence;
import me.jaime.emsilens.verification.VerificationStatus;

public record StoredConnection(
    UUID playerId,
    String playerName,
    Instant joinedAt,
    Instant inspectedAt,
    String serverMinecraftVersion,
    String clientBrand,
    int protocolVersion,
    ClientPlatform platform,
    String clientFamily,
    String loader,
    Confidence confidence,
    List<String> modIdentifiers,
    List<String> detectedMods,
    List<DetectionEvidence> evidence,
    int pingMillis,
    String locale,
    int clientViewDistance,
    long sessionDurationSeconds,
    VerificationStatus verificationStatus,
    String verificationReason,
    String launcherId
) {
    public StoredConnection {
        modIdentifiers = List.copyOf(modIdentifiers);
        detectedMods = List.copyOf(detectedMods);
        evidence = List.copyOf(evidence);
    }
}
