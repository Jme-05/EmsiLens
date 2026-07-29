package me.jaime.emsilens.connection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import me.jaime.emsilens.storage.StoredConnection;
import me.jaime.emsilens.verification.VerificationState;
import me.jaime.emsilens.verification.VerificationStatus;
import org.junit.jupiter.api.Test;

class ConnectionChangeDetectorTest {
    private final ConnectionChangeDetector detector = new ConnectionChangeDetector();

    @Test
    void reportsLoaderAndModChanges() {
        final StoredConnection previous = stored("Vanilla", "Not detected", List.of());
        final ConnectionProfile current = current("Fabric", "Fabric", List.of("fabric", "voicechat"));

        final List<ConnectionChange> changes = this.detector.sincePrevious(previous, current);

        assertTrue(changes.stream().anyMatch(change -> change.key().equals("loader")));
        assertTrue(changes.stream().anyMatch(change -> change.key().equals("mods-added")
            && change.after().contains("fabric")));
    }

    @Test
    void reportsNoChangesForSameFingerprint() {
        final StoredConnection previous = stored("Fabric", "Fabric", List.of("fabric"));
        final ConnectionProfile current = current("Fabric", "Fabric", List.of("fabric"));

        assertEquals(List.of(), this.detector.sincePrevious(previous, current));
    }

    private static StoredConnection stored(
        final String family,
        final String loader,
        final List<String> mods
    ) {
        return new StoredConnection(
            UUID.fromString("00000000-0000-0000-0000-000000000001"),
            "TestPlayer",
            Instant.parse("2026-07-29T12:00:00Z"),
            Instant.parse("2026-07-29T12:00:03Z"),
            "26.2",
            family.equals("Fabric") ? "fabric" : "vanilla",
            1,
            ClientPlatform.JAVA,
            family,
            loader,
            loader.equals("Fabric") ? Confidence.MEDIUM : Confidence.LOW,
            mods.stream().map(mod -> mod + ":main").toList(),
            mods,
            List.of(),
            20,
            "en-US",
            12,
            30,
            VerificationStatus.UNVERIFIED,
            "companion-not-detected",
            ""
        );
    }

    private static ConnectionProfile current(
        final String family,
        final String loader,
        final List<String> mods
    ) {
        final Instant joined = Instant.parse("2026-07-29T13:00:00Z");
        return new ConnectionProfile(
            UUID.fromString("00000000-0000-0000-0000-000000000001"),
            "TestPlayer",
            joined,
            joined.plusSeconds(3),
            "26.2",
            family.equals("Fabric") ? "fabric" : "vanilla",
            1,
            new ClientClassification(
                ClientPlatform.JAVA,
                family,
                loader,
                loader.equals("Fabric") ? Confidence.MEDIUM : Confidence.LOW,
                List.of()
            ),
            mods.stream().map(mod -> mod + ":main").toList(),
            mods,
            20,
            "en-US",
            12,
            3,
            VerificationState.unverified()
        );
    }
}
