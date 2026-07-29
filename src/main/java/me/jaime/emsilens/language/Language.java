package me.jaime.emsilens.language;

import java.util.Locale;
import java.util.Optional;

public enum Language {
    ENGLISH("english", "messages_en.yml"),
    SPANISH("spanish", "messages_es.yml");

    private final String configValue;
    private final String fileName;

    Language(final String configValue, final String fileName) {
        this.configValue = configValue;
        this.fileName = fileName;
    }

    public String configValue() {
        return this.configValue;
    }

    public String fileName() {
        return this.fileName;
    }

    public static Optional<Language> parse(final String value) {
        if (value == null) return Optional.empty();
        final String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (Language language : values()) {
            if (language.configValue.equals(normalized)) return Optional.of(language);
        }
        return Optional.empty();
    }
}
