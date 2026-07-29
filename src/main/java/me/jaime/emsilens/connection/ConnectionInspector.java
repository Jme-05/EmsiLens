package me.jaime.emsilens.connection;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import me.jaime.emsilens.EmsiLensPlugin;
import me.jaime.emsilens.language.LanguageManager;
import me.jaime.emsilens.storage.ProfileRepository;
import me.jaime.emsilens.storage.StoredConnection;
import me.jaime.emsilens.verification.LauncherVerificationService;
import me.jaime.emsilens.verification.VerificationState;
import me.jaime.emsilens.verification.VerificationStatus;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;

public final class ConnectionInspector implements Listener, PluginMessageListener {
    private final EmsiLensPlugin plugin;
    private final ProfileRepository repository;
    private final LauncherVerificationService verification;
    private final ClientClassifier classifier = new ClientClassifier();
    private final ModAnalyzer modAnalyzer = new ModAnalyzer();
    private final ConnectionChangeDetector changeDetector = new ConnectionChangeDetector();
    private final PlatformDetector platformDetector = new PlatformDetector();
    private final Map<UUID, Instant> joinTimes = new ConcurrentHashMap<>();
    private final Map<UUID, ConnectionProfile> active = new ConcurrentHashMap<>();
    private final Set<UUID> announced = ConcurrentHashMap.newKeySet();
    private final Set<UUID> changesAnnounced = ConcurrentHashMap.newKeySet();

    public ConnectionInspector(
        final EmsiLensPlugin plugin,
        final ProfileRepository repository,
        final LauncherVerificationService verification
    ) {
        this.plugin = plugin;
        this.repository = repository;
        this.verification = verification;
    }

    public void start() {
        for (Player player : Bukkit.getOnlinePlayers()) this.prepare(player);
    }

    public void stop() {
        for (Player player : Bukkit.getOnlinePlayers()) this.capture(player, false);
        this.joinTimes.clear();
        this.active.clear();
        this.announced.clear();
        this.changesAnnounced.clear();
    }

    public void rescanOnline() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            this.verification.begin(player);
            this.scheduleCapture(player, 1L, false);
            this.scheduleVerificationRefresh(player);
            this.scheduleEnforcement(player);
        }
    }

    public Optional<ConnectionProfile> activeProfile(final UUID playerId) {
        return Optional.ofNullable(this.active.get(playerId));
    }

    public ConnectionProfile inspectNow(final Player player) {
        final ConnectionProfile profile = this.buildProfile(player);
        this.active.put(player.getUniqueId(), profile);
        this.repository.record(profile);
        return profile;
    }

    public List<ConnectionProfile> activeProfiles() {
        return this.active.values().stream()
            .sorted(Comparator.comparing(ConnectionProfile::playerName, String.CASE_INSENSITIVE_ORDER))
            .toList();
    }

    public PlatformDetector platformDetector() {
        return this.platformDetector;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(final PlayerJoinEvent event) {
        this.prepare(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onModIdentifierRegistered(final PlayerRegisterChannelEvent event) {
        final Player player = event.getPlayer();
        if (event.getChannel().equalsIgnoreCase(LauncherVerificationService.CHALLENGE_CHANNEL)) {
            Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
                if (this.verification.trySendChallenge(player)) this.capture(player, false);
            }, 1L);
        }
        if (this.announced.contains(player.getUniqueId())) this.scheduleCapture(player, 2L, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(final PlayerQuitEvent event) {
        final Player player = event.getPlayer();
        this.capture(player, false);
        final UUID playerId = player.getUniqueId();
        this.verification.finish(playerId);
        this.joinTimes.remove(playerId);
        this.active.remove(playerId);
        this.announced.remove(playerId);
        this.changesAnnounced.remove(playerId);
    }

    @Override
    public void onPluginMessageReceived(final String identifier, final Player player, final byte[] message) {
        if (!LauncherVerificationService.VERIFY_CHANNEL.equals(identifier)) return;
        final byte[] safeCopy = message.clone();
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(this.plugin, () -> this.handleVerification(player, safeCopy));
            return;
        }
        this.handleVerification(player, safeCopy);
    }

    private void prepare(final Player player) {
        this.joinTimes.put(player.getUniqueId(), Instant.now());
        this.verification.begin(player);
        final long delay = Math.max(1L, this.plugin.getConfig().getLong("inspection.delay-ticks", 60L));
        this.scheduleCapture(player, delay, true);
        this.scheduleVerificationRefresh(player);
        this.scheduleEnforcement(player);
    }

    private void scheduleCapture(final Player player, final long delay, final boolean announce) {
        final UUID playerId = player.getUniqueId();
        Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            final Player online = Bukkit.getPlayer(playerId);
            if (online != null && online.isOnline()) this.capture(online, announce);
        }, delay);
    }

    private void scheduleVerificationRefresh(final Player player) {
        if (!this.verification.enabled()) return;
        final UUID playerId = player.getUniqueId();
        Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            final Player online = Bukkit.getPlayer(playerId);
            if (online == null || !online.isOnline()) return;
            final VerificationStatus before = this.activeProfile(playerId)
                .map(profile -> profile.verification().status())
                .orElse(this.verification.state(playerId).status());
            final VerificationState refreshed = this.verification.state(playerId);
            if (before != refreshed.status()) {
                this.capture(online, false);
                if (this.plugin.getConfig().getBoolean("notifications.show-verification", true)) {
                    this.announceVerification(online, refreshed);
                }
            }
        }, this.verification.challengeTimeoutTicks() + 2L);
    }

    private void scheduleEnforcement(final Player player) {
        if (!this.verification.required()) return;
        final UUID playerId = player.getUniqueId();
        Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            final Player online = Bukkit.getPlayer(playerId);
            if (online == null || !online.isOnline()) return;
            if (this.verification.state(playerId).status() == VerificationStatus.VERIFIED) return;

            final String configured = this.plugin.getConfig().getString("verification.kick-message", "");
            final String message = configured == null || configured.isBlank()
                ? this.language().text("verification.kick-message")
                : configured;
            online.kick(LegacyComponentSerializer.legacyAmpersand().deserialize(message));
        }, this.verification.enforcementDelayTicks());
    }

    private void handleVerification(final Player player, final byte[] message) {
        if (!player.isOnline()) return;
        final VerificationState state = this.verification.verify(player, message);
        final ConnectionProfile profile = this.buildProfile(player);
        this.active.put(player.getUniqueId(), profile);
        this.repository.record(profile);
        if (this.plugin.getConfig().getBoolean("notifications.show-verification", true)) {
            this.announceVerification(player, state);
        }
    }

    private void capture(final Player player, final boolean announce) {
        if (!player.isOnline() && !this.joinTimes.containsKey(player.getUniqueId())) return;
        final ConnectionProfile profile = this.buildProfile(player);
        final Optional<StoredConnection> previous = this.repository.previous(
            profile.playerId(),
            profile.joinedAt()
        );
        this.active.put(player.getUniqueId(), profile);
        this.repository.record(profile);

        if (
            announce
                && this.announced.add(player.getUniqueId())
                && this.plugin.getConfig().getBoolean("notifications.show-on-join", true)
        ) {
            this.announceInspection(profile);
            this.maybeAnnounceChanges(profile, previous);
        }
    }

    private ConnectionProfile buildProfile(final Player player) {
        final int maximumIdentifiers = Math.max(
            1,
            this.plugin.getConfig().getInt("inspection.max-mod-identifiers", 128)
        );
        final boolean includeMinecraft = this.plugin.getConfig().getBoolean(
            "inspection.include-minecraft-identifiers",
            false
        );
        final List<String> identifiers = player.getListeningPluginChannels().stream()
            .filter(value -> includeMinecraft || !value.toLowerCase(Locale.ROOT).startsWith("minecraft:"))
            .sorted(String.CASE_INSENSITIVE_ORDER)
            .limit(maximumIdentifiers)
            .toList();
        final String brand = Optional.ofNullable(player.getClientBrandName())
            .map(String::trim)
            .filter(value -> !value.isBlank())
            .orElse("Not sent");
        final boolean bedrock = this.platformDetector.isBedrock(player.getUniqueId());
        final ClientClassification classification = this.classifier.classify(
            brand.equals("Not sent") ? null : brand,
            identifiers,
            bedrock
        );
        final Instant inspectedAt = Instant.now();
        final Instant joinedAt = this.joinTimes.getOrDefault(player.getUniqueId(), inspectedAt);
        final long sessionSeconds = Math.max(0L, Duration.between(joinedAt, inspectedAt).toSeconds());

        return new ConnectionProfile(
            player.getUniqueId(),
            player.getName(),
            joinedAt,
            inspectedAt,
            Bukkit.getMinecraftVersion(),
            brand,
            player.getProtocolVersion(),
            classification,
            identifiers,
            this.modAnalyzer.detect(identifiers),
            player.getPing(),
            player.locale().toLanguageTag(),
            player.getClientViewDistance(),
            sessionSeconds,
            this.verification.state(player.getUniqueId())
        );
    }

    private void announceInspection(final ConnectionProfile profile) {
        final String launcher = verificationDescription(profile.verification(), this.language());
        final Component compact = this.plugin.prefix().append(Component.text(this.language().text(
            "notification.joined",
            "player", profile.playerName(),
            "platform", this.language().platform(profile.classification().platform()),
            "client", this.clientValue(profile.classification().clientFamily()),
            "loader", this.clientValue(profile.classification().loader()),
            "launcher", launcher
        ), NamedTextColor.WHITE));

        final List<Component> detailed = new ArrayList<>();
        detailed.add(this.header(this.language().text(
            "notification.inspection-header", "player", profile.playerName()
        )));
        detailed.add(this.detail("field.platform", this.language().platform(profile.classification().platform())));
        detailed.add(this.detail("notification.declared-client", this.clientValue(profile.clientBrand())));
        detailed.add(this.detail("notification.detected-family", this.clientValue(profile.classification().clientFamily())));
        detailed.add(this.detail("field.probable-loader", this.clientValue(profile.classification().loader())));
        detailed.add(this.detail("field.confidence", this.language().confidence(profile.classification().confidence())));
        detailed.add(this.detail("field.server", "Minecraft " + profile.serverMinecraftVersion()));
        detailed.add(this.detail("field.protocol", Integer.toString(profile.protocolVersion())));
        detailed.add(this.detail("field.mod-identifiers", Integer.toString(profile.modIdentifiers().size())));
        detailed.add(this.detail("field.detected-mods", listOrNone(profile.detectedMods(), this.language())));
        detailed.add(this.detail("field.ping", profile.pingMillis() + " ms"));
        detailed.add(this.detail("field.locale", profile.locale()));
        detailed.add(this.detail("field.view-distance", profile.clientViewDistance() + " chunks"));
        detailed.add(this.detail("field.launcher", launcher, verificationColor(profile.verification())));
        for (DetectionEvidence evidence : profile.classification().evidence()) {
            detailed.add(Component.text("  - " + this.language().evidence(evidence), NamedTextColor.GRAY));
        }
        this.publish(compact, List.copyOf(detailed));
    }

    private void maybeAnnounceChanges(
        final ConnectionProfile profile,
        final Optional<StoredConnection> previous
    ) {
        if (previous.isEmpty()) return;
        if (!this.plugin.getConfig().getBoolean("notifications.show-changes", true)) return;
        if (!this.changesAnnounced.add(profile.playerId())) return;

        final List<String> changes = this.changeDetector.sincePrevious(previous.get(), profile).stream()
            .map(this::formatChange)
            .toList();
        if (changes.isEmpty()) return;
        final Component compact = this.plugin.prefix().append(Component.text(this.language().text(
            "notification.changes-compact",
            "player", profile.playerName(),
            "changes", String.join("; ", changes)
        ), NamedTextColor.WHITE));
        final List<Component> detailed = new ArrayList<>();
        detailed.add(this.header(this.language().text(
            "notification.changes-header", "player", profile.playerName()
        )));
        changes.forEach(change -> detailed.add(Component.text("  - " + change, NamedTextColor.GRAY)));
        this.publish(compact, List.copyOf(detailed));
    }

    private void announceVerification(final Player player, final VerificationState state) {
        final String description = verificationDescription(state, this.language());
        final Component compact = this.plugin.prefix().append(Component.text(this.language().text(
            "notification.verification-compact",
            "player", player.getName(),
            "launcher", description
        ), verificationColor(state)));
        final List<Component> detailed = List.of(
            this.header(this.language().text("notification.verification-header", "player", player.getName())),
            this.detail("field.status", this.language().verificationStatus(state.status()), verificationColor(state)),
            this.detail(
                "field.launcher",
                state.launcherId().isBlank() ? this.language().text("common.unidentified") : state.launcherId()
            ),
            this.detail("field.reason", this.language().verificationReason(state.reasonKey()))
        );
        this.publish(compact, detailed);
    }

    private void publish(final Component compact, final List<Component> detailed) {
        if (this.plugin.getConfig().getBoolean("notifications.console", true)) {
            sendByMode(Bukkit.getConsoleSender(), this.consoleMode(), compact, detailed);
        }
        if (!this.plugin.getConfig().getBoolean("notifications.staff", true)) return;
        final OutputMode staffMode = OutputMode.parse(
            this.plugin.getConfig().getString("notifications.staff-mode", "compact"),
            OutputMode.COMPACT
        );
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.isOp()) sendByMode(viewer, staffMode, compact, detailed);
        }
    }

    private OutputMode consoleMode() {
        return OutputMode.parse(
            this.plugin.getConfig().getString("notifications.console-mode", "detailed"),
            OutputMode.DETAILED
        );
    }

    private static void sendByMode(
        final CommandSender target,
        final OutputMode mode,
        final Component compact,
        final List<Component> detailed
    ) {
        if (mode == OutputMode.SILENT) return;
        if (mode == OutputMode.COMPACT) target.sendMessage(compact);
        else detailed.forEach(target::sendMessage);
    }

    private Component header(final String text) {
        return this.plugin.prefix().append(Component.text(text, NamedTextColor.WHITE));
    }

    private Component detail(final String labelKey, final String value) {
        return this.detail(labelKey, value, NamedTextColor.WHITE);
    }

    private Component detail(final String labelKey, final String value, final NamedTextColor valueColor) {
        return Component.text("- " + this.language().text(labelKey) + ": ", NamedTextColor.GRAY)
            .append(Component.text(value, valueColor));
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

    private LanguageManager language() {
        return this.plugin.language();
    }

    private static String listOrNone(final List<String> values, final LanguageManager language) {
        return values.isEmpty() ? language.text("common.no-extra-mods") : String.join(", ", values);
    }

    public static String verificationDescription(
        final VerificationState state,
        final LanguageManager language
    ) {
        if (!state.launcherId().isBlank()) {
            return language.verificationStatus(state.status()) + " (" + state.launcherId() + ")";
        }
        return language.verificationStatus(state.status())
            + " - " + language.verificationReason(state.reasonKey());
    }

    private static NamedTextColor verificationColor(final VerificationState state) {
        return switch (state.status()) {
            case VERIFIED -> NamedTextColor.GREEN;
            case PENDING -> NamedTextColor.YELLOW;
            case DISABLED -> NamedTextColor.GRAY;
            case UNVERIFIED, INVALID, EXPIRED -> NamedTextColor.RED;
        };
    }

    private enum OutputMode {
        SILENT,
        COMPACT,
        DETAILED;

        private static OutputMode parse(final String value, final OutputMode fallback) {
            if (value == null) return fallback;
            try {
                return OutputMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return fallback;
            }
        }
    }
}
