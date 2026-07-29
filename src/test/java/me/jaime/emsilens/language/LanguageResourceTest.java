package me.jaime.emsilens.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.TreeSet;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class LanguageResourceTest {
    @Test
    void bothLanguagesContainTheSameMessageKeys() {
        final YamlConfiguration english = load("messages_en.yml");
        final YamlConfiguration spanish = load("messages_es.yml");

        assertEquals(new TreeSet<>(english.getKeys(true)), new TreeSet<>(spanish.getKeys(true)));
        assertEquals("Yes", english.getString("common.yes-value"));
        assertEquals("No", english.getString("common.no-value"));
        assertNotNull(english.getString("verification.reason.legacy"));
    }

    private static YamlConfiguration load(final String name) {
        final var stream = LanguageResourceTest.class.getClassLoader().getResourceAsStream(name);
        assertNotNull(stream);
        return YamlConfiguration.loadConfiguration(
            new InputStreamReader(stream, StandardCharsets.UTF_8)
        );
    }
}
