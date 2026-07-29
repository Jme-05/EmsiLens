package me.jaime.emsilens.language;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.logging.Level;
import me.jaime.emsilens.connection.ClientPlatform;
import me.jaime.emsilens.connection.Confidence;
import me.jaime.emsilens.connection.DetectionEvidence;
import me.jaime.emsilens.verification.VerificationStatus;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class LanguageManager {
    private final JavaPlugin plugin;
    private YamlConfiguration english;
    private YamlConfiguration active;
    private Language language;

    public LanguageManager(final JavaPlugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.ensureFiles();
        this.reload();
    }

    public void reload() {
        this.english = this.load(Language.ENGLISH);
        this.language = Language.parse(this.plugin.getConfig().getString("language", "english"))
            .orElse(Language.ENGLISH);
        this.active = this.language == Language.ENGLISH ? this.english : this.load(this.language);
    }

    public void setLanguage(final Language language) {
        this.plugin.getConfig().set("language", language.configValue());
        this.plugin.saveConfig();
        this.reload();
    }

    public Language language() {
        return this.language;
    }

    public String text(final String key, final Object... replacements) {
        String value = this.active.getString(key);
        if (value == null) value = this.english.getString(key, key);
        if (value == null) value = key;
        if (replacements.length % 2 != 0) {
            throw new IllegalArgumentException("Replacements must be key-value pairs");
        }
        for (int index = 0; index < replacements.length; index += 2) {
            value = value.replace(
                "{" + replacements[index] + "}",
                String.valueOf(replacements[index + 1])
            );
        }
        return value;
    }

    public String platform(final ClientPlatform platform) {
        return this.text("platform." + platform.name().toLowerCase(java.util.Locale.ROOT));
    }

    public String confidence(final Confidence confidence) {
        return this.text("confidence." + confidence.name().toLowerCase(java.util.Locale.ROOT));
    }

    public String verificationStatus(final VerificationStatus status) {
        return this.text("verification.status." + status.name().toLowerCase(java.util.Locale.ROOT));
    }

    public String verificationReason(final String reasonKey) {
        final String normalized = reasonKey == null || reasonKey.isBlank() ? "legacy" : reasonKey;
        return this.text("verification.reason." + normalized);
    }

    public String evidence(final DetectionEvidence evidence) {
        return this.text("evidence." + evidence.key(), "value", evidence.value());
    }

    private void ensureFiles() {
        this.plugin.getDataFolder().mkdirs();
        for (Language candidate : Language.values()) {
            final File file = new File(this.plugin.getDataFolder(), candidate.fileName());
            if (!file.exists()) this.plugin.saveResource(candidate.fileName(), false);
        }
    }

    private YamlConfiguration load(final Language language) {
        final File file = new File(this.plugin.getDataFolder(), language.fileName());
        try {
            final YamlConfiguration loaded = YamlConfiguration.loadConfiguration(file);
            try (InputStream resource = this.plugin.getResource(language.fileName())) {
                if (resource != null) {
                    final YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(resource, StandardCharsets.UTF_8)
                    );
                    loaded.setDefaults(defaults);
                }
            }
            return loaded;
        } catch (IOException | RuntimeException exception) {
            this.plugin.getLogger().log(
                Level.SEVERE,
                "Could not load language file " + language.fileName(),
                exception
            );
            return new YamlConfiguration();
        }
    }
}
