package me.jaime.emsilens.connection;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class ModAnalyzerTest {
    private final ModAnalyzer analyzer = new ModAnalyzer();

    @Test
    void extractsUniqueModsAndIgnoresInfrastructure() {
        assertEquals(
            List.of("fabric", "voicechat"),
            this.analyzer.detect(List.of(
                "minecraft:brand",
                "fabric:registry/sync",
                "voicechat:main",
                "fabric:screen_handler"
            ))
        );
    }

    @Test
    void returnsEmptyForInfrastructureIdentifiers() {
        assertEquals(
            List.of(),
            this.analyzer.detect(List.of("minecraft:brand", "bungeecord:main", "emsilens:challenge"))
        );
    }
}
