package me.jaime.emsilens.connection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ClientClassifierTest {
    private final ClientClassifier classifier = new ClientClassifier();

    @Test
    void classifiesDeclaredVanillaAsLowConfidence() {
        final ClientClassification result = this.classifier.classify("vanilla", List.of(), false);

        assertEquals(ClientPlatform.JAVA, result.platform());
        assertEquals("Vanilla", result.clientFamily());
        assertEquals(Confidence.LOW, result.confidence());
    }

    @Test
    void loaderChannelsOverrideVanillaClaim() {
        final ClientClassification result = this.classifier.classify(
            "vanilla",
            List.of("fabric:registry/sync", "examplemod:main"),
            false
        );

        assertEquals("Fabric", result.loader());
        assertEquals("Fabric", result.clientFamily());
        assertEquals(Confidence.MEDIUM, result.confidence());
    }

    @Test
    void bedrockApiSignalHasHighConfidence() {
        final ClientClassification result = this.classifier.classify("Geyser", List.of(), true);

        assertEquals(ClientPlatform.BEDROCK, result.platform());
        assertEquals(Confidence.HIGH, result.confidence());
        assertEquals("bedrock-api", result.evidence().getFirst().key());
    }

    @Test
    void recognizesKnownClientChannel() {
        final ClientClassification result = this.classifier.classify(
            null,
            List.of("labymod3:main"),
            false
        );

        assertEquals("LabyMod", result.clientFamily());
        assertEquals(Confidence.MEDIUM, result.confidence());
    }

    @Test
    void normalizesLoaderBrandAsClientFamily() {
        final ClientClassification result = this.classifier.classify("fabric", List.of(), false);

        assertEquals("Fabric", result.clientFamily());
        assertEquals("Fabric", result.loader());
    }
}
