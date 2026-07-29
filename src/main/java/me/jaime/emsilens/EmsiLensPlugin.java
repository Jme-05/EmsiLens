package me.jaime.emsilens;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import me.jaime.emsilens.command.AdminCommandVisibility;
import me.jaime.emsilens.command.EmsiLensCommand;
import me.jaime.emsilens.connection.ConnectionInspector;
import me.jaime.emsilens.language.LanguageManager;
import me.jaime.emsilens.storage.ProfileRepository;
import me.jaime.emsilens.verification.LauncherVerificationService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class EmsiLensPlugin extends JavaPlugin {
    private LanguageManager language;
    private ProfileRepository repository;
    private LauncherVerificationService verification;
    private ConnectionInspector inspector;

    @Override
    public void onEnable() {
        this.saveDefaultConfig();
        this.language = new LanguageManager(this);
        this.migrateConfiguration();
        this.language.reload();
        this.repository = new ProfileRepository(this);
        this.verification = new LauncherVerificationService(this);
        this.inspector = new ConnectionInspector(this, this.repository, this.verification);

        this.getServer().getMessenger().registerOutgoingPluginChannel(
            this,
            LauncherVerificationService.CHALLENGE_CHANNEL
        );
        this.getServer().getMessenger().registerIncomingPluginChannel(
            this,
            LauncherVerificationService.VERIFY_CHANNEL,
            this.inspector
        );
        this.getServer().getPluginManager().registerEvents(this.inspector, this);
        this.getServer().getPluginManager().registerEvents(new AdminCommandVisibility(), this);

        final EmsiLensCommand commandHandler = new EmsiLensCommand(this);
        final PluginCommand command = Objects.requireNonNull(
            this.getCommand("emsilens"),
            "Missing /emsilens in plugin.yml"
        );
        command.setExecutor(commandHandler);
        command.setTabCompleter(commandHandler);

        this.inspector.start();
        this.getLogger().info(this.language.text(
            "log.enabled",
            "version", this.getPluginMeta().getVersion(),
            "required", this.language.text(this.verification.required() ? "common.yes-value" : "common.no-value"),
            "language", this.language.language().configValue()
        ));
    }

    @Override
    public void onDisable() {
        if (this.inspector != null) this.inspector.stop();
        if (this.verification != null) this.verification.clear();
        if (this.repository != null) this.repository.flush();
        this.getServer().getMessenger().unregisterIncomingPluginChannel(this);
        this.getServer().getMessenger().unregisterOutgoingPluginChannel(this);
        if (this.language != null) this.getLogger().info(this.language.text("log.disabled"));
    }

    public void reloadPlugin() {
        this.reloadConfig();
        this.language.reload();
        this.verification.reload();
        this.inspector.rescanOnline();
    }

    public Component prefix() {
        return Component.text("[EmsiLens] ", NamedTextColor.GRAY);
    }

    public LanguageManager language() {
        return this.language;
    }

    public ProfileRepository repository() {
        return this.repository;
    }

    public LauncherVerificationService verification() {
        return this.verification;
    }

    public ConnectionInspector inspector() {
        return this.inspector;
    }

    private void migrateConfiguration() {
        if (this.getConfig().getInt("config-version", 0) >= 3) return;

        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("language", this.getConfig().getString("language", "english"));
        values.put("inspection.delay-ticks", this.getConfig().getLong("inspection.delay-ticks", 60L));
        values.put(
            "inspection.max-mod-identifiers",
            this.getConfig().getInt(
                "inspection.max-mod-identifiers",
                this.getConfig().getInt("inspection.max-channels", 128)
            )
        );
        values.put(
            "inspection.include-minecraft-identifiers",
            this.getConfig().getBoolean(
                "inspection.include-minecraft-identifiers",
                this.getConfig().getBoolean("inspection.include-minecraft-channels", false)
            )
        );
        values.put("verification.enabled", this.getConfig().getBoolean("verification.enabled", true));
        values.put("verification.required", this.getConfig().getBoolean("verification.required", false));
        values.put("verification.challenge-timeout-seconds", this.getConfig().getInt("verification.challenge-timeout-seconds", 30));
        values.put("verification.token-max-lifetime-seconds", this.getConfig().getInt("verification.token-max-lifetime-seconds", 60));
        values.put("verification.allowed-clock-skew-seconds", this.getConfig().getInt("verification.allowed-clock-skew-seconds", 5));
        values.put("verification.enforcement-delay-seconds", this.getConfig().getInt("verification.enforcement-delay-seconds", 20));
        String kickMessage = this.getConfig().getString("verification.kick-message", "");
        if (kickMessage != null && kickMessage.contains("No fue posible verificar tu launcher")) kickMessage = "";
        values.put("verification.kick-message", kickMessage == null ? "" : kickMessage);
        values.put("notifications.console-mode", this.getConfig().getString("notifications.console-mode", "detailed"));
        values.put("notifications.staff-mode", this.getConfig().getString("notifications.staff-mode", "compact"));
        values.put("notifications.console", this.getConfig().getBoolean("notifications.console", true));
        values.put("notifications.staff", this.getConfig().getBoolean("notifications.staff", true));
        values.put("notifications.show-on-join", this.getConfig().getBoolean("notifications.show-on-join", true));
        values.put("notifications.show-verification", this.getConfig().getBoolean("notifications.show-verification", true));
        values.put("notifications.show-changes", this.getConfig().getBoolean("notifications.show-changes", true));

        final Path configFile = this.getDataFolder().toPath().resolve("config.yml");
        final Path backupFile = this.getDataFolder().toPath().resolve("config-pre-0.3.yml");
        try {
            if (Files.exists(configFile) && !Files.exists(backupFile)) {
                Files.copy(configFile, backupFile, StandardCopyOption.COPY_ATTRIBUTES);
            }
            this.saveResource("config.yml", true);
            this.reloadConfig();
            values.forEach(this.getConfig()::set);
            this.getConfig().set("config-version", 3);
            this.saveConfig();
            this.getLogger().info(this.language.text("log.config-migrated"));
        } catch (IOException exception) {
            this.getLogger().log(
                Level.SEVERE,
                this.language.text("log.config-migration-failed"),
                exception
            );
        }
    }
}
