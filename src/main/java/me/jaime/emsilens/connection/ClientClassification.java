package me.jaime.emsilens.connection;

import java.util.List;

public record ClientClassification(
    ClientPlatform platform,
    String clientFamily,
    String loader,
    Confidence confidence,
    List<DetectionEvidence> evidence
) {
    public ClientClassification {
        evidence = List.copyOf(evidence);
    }
}
