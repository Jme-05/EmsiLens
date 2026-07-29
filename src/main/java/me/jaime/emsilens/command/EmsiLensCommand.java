package me.jaime.emsilens.command;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import me.jaime.emsilens.EmsiLensPlugin;
import me.jaime.emsilens.connection.ClientPlatform;
import me.jaime.emsilens.connection.ConnectionChange;
import me.jaime.emsilens.connection.ConnectionChangeDetector;
import me.jaime.emsilens.connection.ConnectionInspector;
import me.jaime.emsilens.connection.ConnectionProfile;
import me.jaime.emsilens.connection.DetectionEvidence;
import me.jaime.emsilens.language.Language;
import me.jaime.emsilens.language.LanguageManager;
import me.jaime.emsilens.storage.StoredConnection;
import me.jaime.emsilens.verification.VerificationState;
import me.jaime.emsilens.verification.VerificationStatus;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class EmsiLensCommand implements TabExecutor {
    private static final DateTimeFormatter DATE = DateTimeFormatter
        .ofPattern("yyyy-MM-dd HH:mm:ss")
        .withZone(ZoneId.systemDefault());
    private static final int HISTORY_PER_PAGE = 10;
    private static final int MODS_PER_PAGE = 12;
    private static final List<String> SUBCOMMANDS = List.of(
        "info", "history", "mods", "compare", "list", "status", "reload", "language", "help"
    );

    private final EmsiLensPlugin plugin;
    private final ConnectionChangeDetector changeDetector = new ConnectionChangeDetector();

    public EmsiLensCommand(final EmsiLensPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(
        final @NotNull CommandSender sender,
        final @NotNull Command command,
        final @NotNull String label,
        final @NotNull String[] args
    ) {
        if (sender instanceof Player player && !player.isOp()) {
            sender.sendMessage(Component.text(this.language().text("command.hidden"), NamedTextColor.RED));
            return true;
        }
        if (args.length == 0) {
            this.sendHelp(sender, label);
            return true;
        }

        return switch (args[0].toLowerCase(Locale.ROOT)) {
            case "info" -> this.info(sender, label, args);
            case "history" -> this.history(sender, label, args);
            case "mods" -> this.mods(sender, label, args);
            case "compare" -> this.compare(sender, label, args);
            case "list" -> this.list(sender);
            case "status" -> this.status(sender);
            case "reload" -> this.reload(sender);
            case "language" -> this.language(sender, label, args);
            case "help" -> {
                this.sendHelp(sender, label);
                yield true;
            }
            default -> {
                this.error(sender, this.language().text("command.unknown", "label", label));
                yield true;
            }
        };
    }

    @Override
    public @Nullable List<String> onTabComplete(
        final @NotNull CommandSender sender,
        final @NotNull Command command,
        final @NotNull String alias,
        final @NotNull String[] args
    ) {
        if (sender instanceof Player player && !player.isOp()) return List.of();
        if (args.length == 1) return filter(SUBCOMMANDS, args[0]);
        if (args.length == 2 && List.of("info", "history", "mods", "compare")
            .contains(args[0].toLowerCase(Locale.ROOT))) {
            return filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("language")) {
            return filter(List.of("english", "spanish"), args[1]);
        }
        return List.of();
    }

    private boolean info(final CommandSender sender, final String label, final String[] args) {
        final String target;
        if (args.length >= 2) target = args[1];
        else if (sender instanceof Player player) target = player.getName();
        else {
            this.error(sender, this.language().text("command.usage-info", "label", label));
            return true;
        }

        final Player online = findOnline(target);
        if (online != null) {
            this.showProfile(sender, this.plugin.inspector().inspectNow(online));
            return true;
        }
        final Optional<StoredConnection> stored = this.plugin.repository().latest(target);
        if (stored.isEmpty()) {
            this.error(sender, this.language().text("command.no-info", "player", target));
            return true;
        }
        this.showStored(sender, stored.get());
        return true;
    }

    private boolean history(final CommandSender sender, final String label, final String[] args) {
        if (args.length < 2) {
            this.error(sender, this.language().text("command.usage-history", "label", label));
            return true;
        }
        final List<StoredConnection> complete = this.plugin.repository().history(args[1], Integer.MAX_VALUE);
        if (complete.isEmpty()) {
            this.error(sender, this.language().text("command.no-history", "player", args[1]));
            return true;
        }
        final int requestedPage = args.length >= 3 ? parsePositive(args[2], 1) : 1;
        final int pages = Math.max(1, (complete.size() + HISTORY_PER_PAGE - 1) / HISTORY_PER_PAGE);
        final int page = Math.min(requestedPage, pages);
        final int start = (page - 1) * HISTORY_PER_PAGE;
        final int end = Math.min(complete.size(), start + HISTORY_PER_PAGE);

        sender.sendMessage(this.header(this.language().text(
            "command.history-header",
            "player", complete.getFirst().playerName(),
            "page", page,
            "pages", pages,
            "count", complete.size()
        )));
        for (StoredConnection entry : complete.subList(start, end)) {
            sender.sendMessage(Component.text("- " + DATE.format(entry.joinedAt()), NamedTextColor.GRAY)
                .append(Component.text(" | " + this.clientValue(entry.clientFamily()), NamedTextColor.WHITE))
                .append(Component.text(" / " + this.clientValue(entry.loader()), NamedTextColor.GRAY))
                .append(Component.text(
                    " | " + this.language().verificationStatus(entry.verificationStatus()),
                    statusColor(entry.verificationStatus())
                ))
                .append(Component.text(" | " + formatDuration(entry.sessionDurationSeconds()), NamedTextColor.GRAY)));
        }
        return true;
    }

    private boolean mods(final CommandSender sender, final String label, final String[] args) {
        if (args.length < 2) {
            this.error(sender, this.language().text("command.usage-mods", "label", label));
            return true;
        }
        final int requestedPage = args.length >= 3 ? parsePositive(args[2], 1) : 1;
        final Player online = findOnline(args[1]);
        final String playerName;
        final List<String> identifiers;
        final List<String> mods;
        if (online != null) {
            final ConnectionProfile profile = this.plugin.inspector().inspectNow(online);
            playerName = profile.playerName();
            identifiers = profile.modIdentifiers();
            mods = profile.detectedMods();
        } else {
            final Optional<StoredConnection> stored = this.plugin.repository().latest(args[1]);
            if (stored.isEmpty()) {
                this.error(sender, this.language().text("command.no-mods", "player", args[1]));
                return true;
            }
            playerName = stored.get().playerName();
            identifiers = stored.get().modIdentifiers();
            mods = stored.get().detectedMods();
        }

        final int pages = Math.max(1, (identifiers.size() + MODS_PER_PAGE - 1) / MODS_PER_PAGE);
        final int page = Math.min(requestedPage, pages);
        final int start = Math.min(identifiers.size(), (page - 1) * MODS_PER_PAGE);
        final int end = Math.min(identifiers.size(), start + MODS_PER_PAGE);
        sender.sendMessage(this.header(this.language().text(
            "command.mods-header", "player", playerName, "page", page, "pages", pages
        )));
        this.field(
            sender,
            "field.detected-mods",
            mods.isEmpty() ? this.language().text("common.no-extra-mods") : String.join(", ", mods)
        );
        if (identifiers.isEmpty()) {
            sender.sendMessage(Component.text(this.language().text("command.no-mod-identifiers"), NamedTextColor.GRAY));
            return true;
        }
        for (String identifier : identifiers.subList(start, end)) {
            sender.sendMessage(Component.text("  - " + identifier, NamedTextColor.GRAY));
        }
        return true;
    }

    private boolean compare(final CommandSender sender, final String label, final String[] args) {
        if (args.length < 2) {
            this.error(sender, this.language().text("command.usage-compare", "label", label));
            return true;
        }
        final List<StoredConnection> history = this.plugin.repository().history(args[1], 2);
        if (history.size() < 2) {
            this.error(sender, this.language().text(
                "command.not-enough-connections", "player", args[1]
            ));
            return true;
        }
        final StoredConnection newer = history.get(0);
        final StoredConnection older = history.get(1);
        final List<String> changes = this.changeDetector.compare(older, newer).stream()
            .map(this::formatChange)
            .toList();

        sender.sendMessage(this.header(this.language().text(
            "command.comparison-header", "player", newer.playerName()
        )));
        this.field(sender, "field.previous", DATE.format(older.joinedAt()));
        this.field(sender, "field.current", DATE.format(newer.joinedAt()));
        if (changes.isEmpty()) {
            sender.sendMessage(Component.text(this.language().text("command.no-changes"), NamedTextColor.GRAY));
            return true;
        }
        changes.forEach(change -> sender.sendMessage(Component.text("  - " + change, NamedTextColor.GRAY)));
        return true;
    }

    private boolean list(final CommandSender sender) {
        final List<ConnectionProfile> profiles = this.plugin.inspector().activeProfiles();
        sender.sendMessage(this.header(this.language().text(
            "command.active-header", "count", profiles.size()
        )));
        if (profiles.isEmpty()) {
            sender.sendMessage(Component.text(this.language().text("command.no-active"), NamedTextColor.GRAY));
            return true;
        }
        for (ConnectionProfile profile : profiles) {
            final long elapsed = Math.max(0L, Duration.between(profile.joinedAt(), Instant.now()).toSeconds());
            sender.sendMessage(Component.text("- " + profile.playerName(), NamedTextColor.WHITE)
                .append(Component.text(" | " + this.clientValue(profile.classification().clientFamily()), NamedTextColor.GRAY))
                .append(Component.text(" / " + this.clientValue(profile.classification().loader()), NamedTextColor.GRAY))
                .append(Component.text(
                    " | " + this.language().verificationStatus(profile.verification().status()),
                    statusColor(profile.verification().status())
                ))
                .append(Component.text(" | " + formatDuration(elapsed), NamedTextColor.GRAY)));
        }
        return true;
    }

    private boolean status(final CommandSender sender) {
        sender.sendMessage(this.header(this.language().text("command.status-header")));
        this.field(sender, "field.version", this.plugin.getPluginMeta().getVersion());
        this.field(sender, "field.compatible-minecraft", "26.1.2-26.2");
        this.field(sender, "field.current-server", Bukkit.getMinecraftVersion());
        this.field(sender, "field.language", this.language().language().configValue());
        this.field(sender, "field.active-inspections", Integer.toString(this.plugin.inspector().activeProfiles().size()));
        this.field(sender, "field.stored-players", Integer.toString(this.plugin.repository().playerCount()));
        this.field(sender, "field.stored-connections", Long.toString(this.plugin.repository().connectionCount()));
        this.field(sender, "field.verification", this.booleanState(this.plugin.verification().enabled()));
        this.field(sender, "field.required-verification", this.yesNo(this.plugin.verification().required()));
        this.field(sender, "field.verified-launchers", Long.toString(this.plugin.verification().verifiedCount()));
        this.field(sender, "field.floodgate", this.availability(this.plugin.inspector().platformDetector().floodgateAvailable()));
        this.field(sender, "field.geyser", this.availability(this.plugin.inspector().platformDetector().geyserAvailable()));
        return true;
    }

    private boolean reload(final CommandSender sender) {
        this.plugin.reloadPlugin();
        sender.sendMessage(this.plugin.prefix().append(Component.text(
            this.language().text("command.reload-success"),
            NamedTextColor.GREEN
        )));
        return true;
    }

    private boolean language(
        final CommandSender sender,
        final String label,
        final String[] args
    ) {
        if (args.length < 2) {
            this.error(sender, this.language().text("command.usage-language", "label", label));
            return true;
        }
        final Optional<Language> selected = Language.parse(args[1]);
        if (selected.isEmpty()) {
            this.error(sender, this.language().text("command.invalid-language"));
            return true;
        }
        this.language().setLanguage(selected.get());
        sender.sendMessage(this.plugin.prefix().append(Component.text(this.language().text(
            "command.language-changed",
            "language", this.language().text("language." + selected.get().configValue())
        ), NamedTextColor.GREEN)));
        return true;
    }

    private void showProfile(final CommandSender sender, final ConnectionProfile profile) {
        sender.sendMessage(this.header(this.language().text(
            "command.connection-header", "player", profile.playerName()
        )));
        this.field(sender, "field.uuid", profile.playerId().toString());
        this.field(sender, "field.joined", DATE.format(profile.joinedAt()));
        this.field(sender, "field.session", formatDuration(profile.sessionDurationSeconds()));
        this.field(sender, "field.platform", this.language().platform(profile.classification().platform()));
        this.field(sender, "field.client", this.clientValue(profile.classification().clientFamily()));
        this.field(sender, "field.declared-brand", this.clientValue(profile.clientBrand()));
        this.field(sender, "field.loader", this.clientValue(profile.classification().loader()));
        this.field(sender, "field.confidence", this.language().confidence(profile.classification().confidence()));
        this.field(sender, "field.server", profile.serverMinecraftVersion());
        this.field(sender, "field.protocol", Integer.toString(profile.protocolVersion()));
        this.field(sender, "field.ping", profile.pingMillis() + " ms");
        this.field(sender, "field.locale", profile.locale());
        this.field(sender, "field.view-distance", profile.clientViewDistance() + " chunks");
        this.field(sender, "field.mod-identifiers", Integer.toString(profile.modIdentifiers().size()));
        this.field(sender, "field.detected-mods", listOrNone(profile.detectedMods(), this.language()));
        this.field(sender, "field.launcher", ConnectionInspector.verificationDescription(
            profile.verification(), this.language()
        ));
        this.showEvidence(sender, profile.classification().evidence());
    }

    private void showStored(final CommandSender sender, final StoredConnection profile) {
        sender.sendMessage(this.header(this.language().text(
            "command.last-connection-header", "player", profile.playerName()
        )));
        this.field(sender, "field.uuid", profile.playerId().toString());
        this.field(sender, "field.joined", DATE.format(profile.joinedAt()));
        this.field(sender, "field.duration", formatDuration(profile.sessionDurationSeconds()));
        this.field(sender, "field.platform", this.language().platform(profile.platform()));
        this.field(sender, "field.client", this.clientValue(profile.clientFamily()));
        this.field(sender, "field.declared-brand", this.clientValue(profile.clientBrand()));
        this.field(sender, "field.loader", this.clientValue(profile.loader()));
        this.field(sender, "field.confidence", this.language().confidence(profile.confidence()));
        this.field(sender, "field.server", profile.serverMinecraftVersion());
        this.field(sender, "field.protocol", Integer.toString(profile.protocolVersion()));
        this.field(sender, "field.last-ping", profile.pingMillis() + " ms");
        this.field(sender, "field.locale", profile.locale());
        this.field(sender, "field.view-distance", profile.clientViewDistance() + " chunks");
        this.field(sender, "field.mod-identifiers", Integer.toString(profile.modIdentifiers().size()));
        this.field(sender, "field.detected-mods", listOrNone(profile.detectedMods(), this.language()));
        this.field(sender, "field.launcher", verificationDescription(profile));
        this.showEvidence(sender, profile.evidence());
    }

    private void showEvidence(final CommandSender sender, final List<DetectionEvidence> evidence) {
        if (evidence.isEmpty()) return;
        this.field(sender, "field.evidence", Integer.toString(evidence.size()));
        for (DetectionEvidence item : evidence) {
            sender.sendMessage(Component.text("  - " + this.language().evidence(item), NamedTextColor.GRAY));
        }
    }

    private void sendHelp(final CommandSender sender, final String label) {
        sender.sendMessage(this.header(this.language().text("command.help-header")));
        this.helpLine(sender, label, "info [player]", "help.info");
        this.helpLine(sender, label, "history <player> [page]", "help.history");
        this.helpLine(sender, label, "mods <player> [page]", "help.mods");
        this.helpLine(sender, label, "compare <player>", "help.compare");
        this.helpLine(sender, label, "list", "help.list");
        this.helpLine(sender, label, "status", "help.status");
        this.helpLine(sender, label, "reload", "help.reload");
        this.helpLine(sender, label, "language <english|spanish>", "help.language");
    }

    private void helpLine(
        final CommandSender sender,
        final String label,
        final String command,
        final String descriptionKey
    ) {
        sender.sendMessage(Component.text("/" + label + " " + command, NamedTextColor.WHITE)
            .append(Component.text(" - " + this.language().text(descriptionKey), NamedTextColor.GRAY)));
    }

    private void field(final CommandSender sender, final String labelKey, final String value) {
        sender.sendMessage(Component.text(this.language().text(labelKey) + ": ", NamedTextColor.GRAY)
            .append(Component.text(value, NamedTextColor.WHITE)));
    }

    private Component header(final String text) {
        return this.plugin.prefix().append(Component.text(text, NamedTextColor.WHITE));
    }

    private void error(final CommandSender sender, final String message) {
        sender.sendMessage(this.plugin.prefix().append(Component.text(message, NamedTextColor.RED)));
    }

    private String formatChange(final ConnectionChange change) {
        if (change.key().equals("mods-added") || change.key().equals("mods-removed")) {
            return this.language().text("change." + change.key(), "value", change.after());
        }
        return this.language().text(
            "change.value",
            "label", this.language().text("change." + change.key()),
            "before", this.changeValue(change.key(), change.before()),
            "after", this.changeValue(change.key(), change.after())
        );
    }

    private String changeValue(final String key, final String value) {
        if (key.equals("platform")) {
            try {
                return this.language().platform(ClientPlatform.valueOf(value));
            } catch (IllegalArgumentException ignored) {
                return value;
            }
        }
        if (key.equals("launcher")) {
            try {
                return this.language().verificationStatus(VerificationStatus.valueOf(value));
            } catch (IllegalArgumentException ignored) {
                return value;
            }
        }
        return this.clientValue(value);
    }

    private String verificationDescription(final StoredConnection connection) {
        if (!connection.launcherId().isBlank()) {
            return this.language().verificationStatus(connection.verificationStatus())
                + " (" + connection.launcherId() + ")";
        }
        return this.language().verificationStatus(connection.verificationStatus())
            + " - " + this.language().verificationReason(connection.verificationReason());
    }

    private String clientValue(final String value) {
        if (value == null) return this.language().text("common.unknown");
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "unknown", "desconocido", "desconocida" -> this.language().text("common.unknown");
            case "not detected", "no detectado" -> this.language().text("common.not-detected");
            case "not sent", "no enviada" -> this.language().text("common.not-sent");
            case "vanilla", "vanilla declarado" -> this.language().text("client-family.vanilla");
            default -> value;
        };
    }

    private String booleanState(final boolean value) {
        return this.language().text(value ? "common.enabled" : "common.disabled");
    }

    private String yesNo(final boolean value) {
        return this.language().text(value ? "common.yes-value" : "common.no-value");
    }

    private String availability(final boolean value) {
        return this.language().text(value ? "common.available" : "common.not-detected");
    }

    private LanguageManager language() {
        return this.plugin.language();
    }

    private static Player findOnline(final String input) {
        final Player exact = Bukkit.getPlayerExact(input);
        if (exact != null) return exact;
        return Bukkit.getOnlinePlayers().stream()
            .filter(player -> player.getName().equalsIgnoreCase(input))
            .findFirst()
            .orElse(null);
    }

    private static String listOrNone(final List<String> values, final LanguageManager language) {
        return values.isEmpty() ? language.text("common.no-extra-mods") : String.join(", ", values);
    }

    private static NamedTextColor statusColor(final VerificationStatus status) {
        return switch (status) {
            case VERIFIED -> NamedTextColor.GREEN;
            case PENDING -> NamedTextColor.YELLOW;
            case DISABLED -> NamedTextColor.GRAY;
            case UNVERIFIED, INVALID, EXPIRED -> NamedTextColor.RED;
        };
    }

    private static int parsePositive(final String value, final int fallback) {
        try {
            return Math.max(1, Integer.parseInt(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String formatDuration(final long totalSeconds) {
        final long safe = Math.max(0L, totalSeconds);
        final long hours = safe / 3600L;
        final long minutes = (safe % 3600L) / 60L;
        final long seconds = safe % 60L;
        if (hours > 0L) return hours + "h " + minutes + "m " + seconds + "s";
        if (minutes > 0L) return minutes + "m " + seconds + "s";
        return seconds + "s";
    }

    private static List<String> filter(final List<String> values, final String prefix) {
        final String normalized = prefix.toLowerCase(Locale.ROOT);
        return values.stream()
            .filter(value -> value.toLowerCase(Locale.ROOT).startsWith(normalized))
            .sorted(String.CASE_INSENSITIVE_ORDER)
            .toList();
    }
}
