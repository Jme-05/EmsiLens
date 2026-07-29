package me.jaime.emsilens.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Stream;
import me.jaime.emsilens.EmsiLensPlugin;
import me.jaime.emsilens.connection.ClientPlatform;
import me.jaime.emsilens.connection.Confidence;
import me.jaime.emsilens.connection.ConnectionProfile;
import me.jaime.emsilens.connection.DetectionEvidence;
import me.jaime.emsilens.connection.ModAnalyzer;
import me.jaime.emsilens.verification.VerificationStatus;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

public final class ProfileRepository {
    private static final int SCHEMA_VERSION = 1;

    private final EmsiLensPlugin plugin;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private final Path playersDirectory;
    private final Path legacyFile;
    private final Path migrationMarker;
    private final Map<UUID, PlayerData> players = new HashMap<>();
    private final Map<String, UUID> names = new HashMap<>();

    public ProfileRepository(final EmsiLensPlugin plugin) {
        this.plugin = plugin;
        final Path dataDirectory = plugin.getDataFolder().toPath();
        this.playersDirectory = dataDirectory.resolve("players");
        this.legacyFile = dataDirectory.resolve("players.yml");
        this.migrationMarker = dataDirectory.resolve("migration-json-v1.done");
        this.load();
    }

    public synchronized void record(final ConnectionProfile profile) {
        final StoredConnection connection = fromProfile(profile);
        final PlayerData player = this.players.computeIfAbsent(
            profile.playerId(),
            ignored -> new PlayerData(profile.playerId(), profile.playerName(), new ArrayList<>())
        );
        player.lastKnownName = profile.playerName();
        this.names.put(profile.playerName().toLowerCase(Locale.ROOT), profile.playerId());

        boolean replaced = false;
        for (int index = 0; index < player.connections.size(); index++) {
            if (player.connections.get(index).joinedAt().equals(profile.joinedAt())) {
                player.connections.set(index, connection);
                replaced = true;
                break;
            }
        }
        if (!replaced) player.connections.add(connection);
        player.connections.sort(Comparator.comparing(StoredConnection::joinedAt));
        this.save(player);
    }

    public synchronized Optional<StoredConnection> latest(final String playerNameOrId) {
        return this.find(playerNameOrId).flatMap(player -> player.connections.stream()
            .max(Comparator.comparing(StoredConnection::joinedAt)
                .thenComparing(StoredConnection::inspectedAt)));
    }

    public synchronized List<StoredConnection> history(final String playerNameOrId, final int maximum) {
        return this.find(playerNameOrId)
            .map(player -> player.connections.stream()
                .sorted(Comparator.comparing(StoredConnection::joinedAt).reversed())
                .limit(Math.max(1, maximum))
                .toList())
            .orElseGet(List::of);
    }

    public synchronized Optional<StoredConnection> previous(
        final UUID playerId,
        final Instant currentJoin
    ) {
        final PlayerData player = this.players.get(playerId);
        if (player == null) return Optional.empty();
        return player.connections.stream()
            .filter(connection -> connection.joinedAt().isBefore(currentJoin))
            .max(Comparator.comparing(StoredConnection::joinedAt));
    }

    public synchronized int playerCount() {
        return this.players.size();
    }

    public synchronized long connectionCount() {
        return this.players.values().stream().mapToLong(player -> player.connections.size()).sum();
    }

    public synchronized void flush() {
        for (PlayerData player : this.players.values()) this.save(player);
    }

    private void load() {
        try {
            Files.createDirectories(this.playersDirectory);
        } catch (IOException exception) {
            this.plugin.getLogger().log(Level.SEVERE, this.plugin.language().text(
                "log.repository-load-failed", "file", this.playersDirectory
            ), exception);
            return;
        }

        try (Stream<Path> files = Files.list(this.playersDirectory)) {
            files.filter(path -> path.getFileName().toString().endsWith(".json"))
                .sorted()
                .forEach(this::loadPlayer);
        } catch (IOException exception) {
            this.plugin.getLogger().log(Level.SEVERE, this.plugin.language().text(
                "log.repository-load-failed", "file", this.playersDirectory
            ), exception);
        }

        if (Files.exists(this.legacyFile) && !Files.exists(this.migrationMarker)) {
            this.migrateLegacy();
        }
    }

    private void loadPlayer(final Path file) {
        try {
            final PlayerFile decoded = this.gson.fromJson(
                Files.readString(file, StandardCharsets.UTF_8),
                PlayerFile.class
            );
            if (decoded == null || decoded.playerId == null) throw new JsonParseException("Missing playerId");
            final UUID playerId = UUID.fromString(decoded.playerId);
            final List<StoredConnection> connections = decoded.connections == null
                ? new ArrayList<>()
                : decoded.connections.stream()
                    .map(entry -> this.decode(playerId, entry))
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            connections.sort(Comparator.comparing(StoredConnection::joinedAt));
            final String name = decoded.lastKnownName == null || decoded.lastKnownName.isBlank()
                ? playerId.toString()
                : decoded.lastKnownName;
            this.put(new PlayerData(playerId, name, connections));
        } catch (IOException | IllegalArgumentException | JsonParseException exception) {
            this.plugin.getLogger().log(Level.SEVERE, this.plugin.language().text(
                "log.repository-load-failed", "file", file.getFileName()
            ), exception);
        }
    }

    private void migrateLegacy() {
        this.plugin.getLogger().info(this.plugin.language().text("log.migration-started"));
        try {
            final YamlConfiguration legacy = new YamlConfiguration();
            legacy.load(this.legacyFile.toFile());
            final ConfigurationSection section = legacy.getConfigurationSection("players");
            int migrated = 0;
            boolean allSaved = true;
            if (section != null) {
                for (String rawId : section.getKeys(false)) {
                    final UUID playerId;
                    try {
                        playerId = UUID.fromString(rawId);
                    } catch (IllegalArgumentException ignored) {
                        continue;
                    }
                    final String root = "players." + rawId;
                    final String name = legacy.getString(root + ".name", rawId);
                    final Map<Long, StoredConnection> byJoin = new LinkedHashMap<>();
                    for (Map<?, ?> raw : legacy.getMapList(root + ".history")) {
                        final StoredConnection connection = this.decodeLegacy(raw, playerId, name);
                        byJoin.put(connection.joinedAt().toEpochMilli(), connection);
                    }
                    final ConfigurationSection latest = legacy.getConfigurationSection(root + ".latest");
                    if (latest != null) {
                        final StoredConnection connection = this.decodeLegacy(latest.getValues(false), playerId, name);
                        byJoin.put(connection.joinedAt().toEpochMilli(), connection);
                    }

                    final PlayerData player = this.players.computeIfAbsent(
                        playerId,
                        ignored -> new PlayerData(playerId, name, new ArrayList<>())
                    );
                    player.lastKnownName = name;
                    final Map<Long, StoredConnection> merged = new LinkedHashMap<>();
                    player.connections.forEach(value -> merged.put(value.joinedAt().toEpochMilli(), value));
                    byJoin.forEach(merged::putIfAbsent);
                    player.connections.clear();
                    player.connections.addAll(merged.values());
                    player.connections.sort(Comparator.comparing(StoredConnection::joinedAt));
                    this.put(player);
                    if (this.save(player)) migrated++;
                    else allSaved = false;
                }
            }
            if (!allSaved) throw new IOException("One or more player files could not be saved");
            Files.writeString(
                this.migrationMarker,
                "Migration completed at " + Instant.now() + System.lineSeparator(),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE
            );
            this.plugin.getLogger().info(this.plugin.language().text(
                "log.migration-completed", "players", migrated
            ));
        } catch (IOException | InvalidConfigurationException | RuntimeException exception) {
            this.plugin.getLogger().log(
                Level.SEVERE,
                this.plugin.language().text("log.migration-failed"),
                exception
            );
        }
    }

    private boolean save(final PlayerData player) {
        final Path target = this.playersDirectory.resolve(player.playerId + ".json");
        final Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        final PlayerFile encoded = new PlayerFile();
        encoded.schemaVersion = SCHEMA_VERSION;
        encoded.playerId = player.playerId.toString();
        encoded.lastKnownName = player.lastKnownName;
        encoded.connections = player.connections.stream().map(this::encode).toList();
        try {
            Files.writeString(
                temporary,
                this.gson.toJson(encoded) + System.lineSeparator(),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
            );
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException exception) {
            this.plugin.getLogger().log(Level.SEVERE, this.plugin.language().text(
                "log.repository-save-failed", "file", target.getFileName()
            ), exception);
            return false;
        }
    }

    private Optional<PlayerData> find(final String input) {
        if (input == null || input.isBlank()) return Optional.empty();
        try {
            return Optional.ofNullable(this.players.get(UUID.fromString(input)));
        } catch (IllegalArgumentException ignored) {
            return Optional.ofNullable(this.names.get(input.toLowerCase(Locale.ROOT)))
                .map(this.players::get);
        }
    }

    private void put(final PlayerData player) {
        this.players.put(player.playerId, player);
        this.names.put(player.lastKnownName.toLowerCase(Locale.ROOT), player.playerId);
    }

    private ConnectionEntry encode(final StoredConnection source) {
        final ConnectionEntry entry = new ConnectionEntry();
        entry.playerName = source.playerName();
        entry.joinedAt = source.joinedAt().toEpochMilli();
        entry.inspectedAt = source.inspectedAt().toEpochMilli();
        entry.serverMinecraftVersion = source.serverMinecraftVersion();
        entry.clientBrand = source.clientBrand();
        entry.protocolVersion = source.protocolVersion();
        entry.platform = source.platform().name();
        entry.clientFamily = source.clientFamily();
        entry.loader = source.loader();
        entry.confidence = source.confidence().name();
        entry.modIdentifiers = source.modIdentifiers();
        entry.detectedMods = source.detectedMods();
        entry.evidence = source.evidence();
        entry.pingMillis = source.pingMillis();
        entry.locale = source.locale();
        entry.clientViewDistance = source.clientViewDistance();
        entry.sessionDurationSeconds = source.sessionDurationSeconds();
        entry.verificationStatus = source.verificationStatus().name();
        entry.verificationReason = source.verificationReason();
        entry.launcherId = source.launcherId();
        return entry;
    }

    private StoredConnection decode(final UUID playerId, final ConnectionEntry entry) {
        return new StoredConnection(
            playerId,
            fallback(entry.playerName, "Unknown"),
            Instant.ofEpochMilli(entry.joinedAt),
            Instant.ofEpochMilli(entry.inspectedAt),
            fallback(entry.serverMinecraftVersion, "Unknown"),
            fallback(entry.clientBrand, "Not sent"),
            entry.protocolVersion,
            parseEnum(ClientPlatform.class, entry.platform, ClientPlatform.UNKNOWN),
            fallback(entry.clientFamily, "Unknown"),
            fallback(entry.loader, "Not detected"),
            parseEnum(Confidence.class, entry.confidence, Confidence.UNKNOWN),
            safeList(entry.modIdentifiers),
            safeList(entry.detectedMods),
            entry.evidence == null ? List.of() : List.copyOf(entry.evidence),
            entry.pingMillis,
            fallback(entry.locale, "Unknown"),
            entry.clientViewDistance,
            entry.sessionDurationSeconds,
            parseEnum(VerificationStatus.class, entry.verificationStatus, VerificationStatus.UNVERIFIED),
            fallback(entry.verificationReason, "legacy"),
            fallback(entry.launcherId, "")
        );
    }

    private StoredConnection decodeLegacy(final Map<?, ?> raw, final UUID playerId, final String playerName) {
        final Map<String, Object> map = normalize(raw);
        final List<String> identifiers = asStringList(map.get("channels"));
        List<String> mods = asStringList(map.get("channel-signals"));
        if (mods.isEmpty()) mods = new ModAnalyzer().detect(identifiers);
        return new StoredConnection(
            playerId,
            cleanLegacy(fallback(map.get("name"), playerName)),
            Instant.ofEpochMilli(asLong(map.get("joined-at"), 0L)),
            Instant.ofEpochMilli(asLong(map.get("inspected-at"), 0L)),
            cleanLegacy(fallback(map.get("server-version"), "Unknown")),
            cleanLegacy(fallback(map.get("brand"), "Not sent")),
            (int) asLong(map.get("protocol"), -1L),
            parseEnum(ClientPlatform.class, map.get("platform"), ClientPlatform.UNKNOWN),
            cleanLegacy(fallback(map.get("client"), "Unknown")),
            cleanLegacy(fallback(map.get("loader"), "Not detected")),
            parseEnum(Confidence.class, map.get("confidence"), Confidence.UNKNOWN),
            identifiers,
            mods,
            migrateEvidence(asStringList(map.get("evidence"))),
            (int) asLong(map.get("ping-ms"), -1L),
            cleanLegacy(fallback(map.get("locale"), "Unknown")),
            (int) asLong(map.get("client-view-distance"), -1L),
            asLong(map.get("session-seconds"), 0L),
            parseEnum(VerificationStatus.class, map.get("verification"), VerificationStatus.UNVERIFIED),
            migrateReason(fallback(map.get("verification-detail"), "")),
            fallback(map.get("launcher"), "")
        );
    }

    private static StoredConnection fromProfile(final ConnectionProfile profile) {
        return new StoredConnection(
            profile.playerId(),
            profile.playerName(),
            profile.joinedAt(),
            profile.inspectedAt(),
            profile.serverMinecraftVersion(),
            profile.clientBrand(),
            profile.protocolVersion(),
            profile.classification().platform(),
            profile.classification().clientFamily(),
            profile.classification().loader(),
            profile.classification().confidence(),
            profile.modIdentifiers(),
            profile.detectedMods(),
            profile.classification().evidence(),
            profile.pingMillis(),
            profile.locale(),
            profile.clientViewDistance(),
            profile.sessionDurationSeconds(),
            profile.verification().status(),
            profile.verification().reasonKey(),
            profile.verification().launcherId()
        );
    }

    private static List<DetectionEvidence> migrateEvidence(final List<String> oldEvidence) {
        final List<DetectionEvidence> migrated = new ArrayList<>();
        for (String raw : oldEvidence) {
            final String value = normalized(raw);
            if (value.contains("geyser/floodgate")) migrated.add(new DetectionEvidence("bedrock-api"));
            else if (value.contains("no envio una marca")) migrated.add(new DetectionEvidence("no-brand"));
            else if (value.contains("vanilla") && value.contains("falsific")) migrated.add(new DetectionEvidence("vanilla-spoofable"));
            else if (value.startsWith("marca declarada:")) migrated.add(new DetectionEvidence("brand-declared", afterColon(raw)));
            else if (value.startsWith("marca no reconocida:")) migrated.add(new DetectionEvidence("unknown-brand", afterColon(raw)));
            else if (value.contains("senales de ")) migrated.add(new DetectionEvidence("loader-signal", raw.substring(raw.toLowerCase(Locale.ROOT).lastIndexOf(" de ") + 4)));
            else if (value.startsWith("canal declarado por ")) migrated.add(new DetectionEvidence("client-signal", raw.substring(raw.toLowerCase(Locale.ROOT).indexOf(" por ") + 5)));
            else if (value.startsWith("la marca declara ")) migrated.add(new DetectionEvidence("known-brand", raw.substring(raw.toLowerCase(Locale.ROOT).indexOf(" declara ") + 9)));
            else migrated.add(new DetectionEvidence("legacy", raw));
        }
        return List.copyOf(migrated);
    }

    private static String migrateReason(final String raw) {
        final String value = normalized(raw);
        if (value.contains("desactiv")) return "disabled";
        if (value.contains("esperando token")) return "waiting-token";
        if (value.contains("no existe un desafio")) return "no-challenge";
        if (value.contains("desafio") && value.contains("expiro")) return "challenge-expired";
        if (value.contains("tamano invalido")) return "invalid-message-size";
        if (value.contains("firmado") && value.contains("valid")) return "token-valid";
        if (value.contains("antes del limite")) return "token-timeout";
        if (value.contains("formato de token")) return "invalid-format";
        if (value.contains("base64")) return "invalid-base64";
        if (value.contains("no se pudo validar la firma")) return "signature-error";
        if (value.contains("firma invalida")) return "invalid-signature";
        if (value.contains("payload")) return "invalid-payload";
        if (value.contains("claims")) return "invalid-claims";
        if (value.contains("identificador de launcher")) return "invalid-launcher";
        if (value.contains("otro jugador")) return "wrong-player";
        if (value.contains("no coincide")) return "challenge-mismatch";
        if (value.contains("duracion de token")) return "invalid-duration";
        if (value.contains("en el futuro")) return "future-token";
        if (value.contains("token expiro")) return "expired";
        if (value.contains("no detectado") || value.contains("no puede identificarse")) return "companion-not-detected";
        return "legacy";
    }

    private static String cleanLegacy(final String value) {
        return switch (normalized(value)) {
            case "desconocido", "desconocida" -> "Unknown";
            case "no detectado" -> "Not detected";
            case "no enviada" -> "Not sent";
            case "vanilla declarado" -> "Vanilla";
            default -> value;
        };
    }

    private static String normalized(final String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT);
    }

    private static String afterColon(final String value) {
        final int index = value.indexOf(':');
        return index < 0 ? value : value.substring(index + 1).trim();
    }

    private static Map<String, Object> normalize(final Map<?, ?> raw) {
        final Map<String, Object> result = new LinkedHashMap<>();
        raw.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    private static List<String> asStringList(final Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        return list.stream().map(String::valueOf).toList();
    }

    private static List<String> safeList(final List<String> value) {
        return value == null ? List.of() : List.copyOf(value);
    }

    private static long asLong(final Object value, final long fallback) {
        if (value instanceof Number number) return number.longValue();
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String fallback(final Object value, final String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private static <E extends Enum<E>> E parseEnum(
        final Class<E> type,
        final Object value,
        final E fallback
    ) {
        try {
            return Enum.valueOf(type, String.valueOf(value));
        } catch (IllegalArgumentException | NullPointerException ignored) {
            return fallback;
        }
    }

    private static final class PlayerData {
        private final UUID playerId;
        private String lastKnownName;
        private final List<StoredConnection> connections;

        private PlayerData(
            final UUID playerId,
            final String lastKnownName,
            final List<StoredConnection> connections
        ) {
            this.playerId = playerId;
            this.lastKnownName = lastKnownName;
            this.connections = connections;
        }
    }

    private static final class PlayerFile {
        private int schemaVersion;
        private String playerId;
        private String lastKnownName;
        private List<ConnectionEntry> connections;
    }

    private static final class ConnectionEntry {
        private String playerName;
        private long joinedAt;
        private long inspectedAt;
        private String serverMinecraftVersion;
        private String clientBrand;
        private int protocolVersion;
        private String platform;
        private String clientFamily;
        private String loader;
        private String confidence;
        private List<String> modIdentifiers;
        private List<String> detectedMods;
        private List<DetectionEvidence> evidence;
        private int pingMillis;
        private String locale;
        private int clientViewDistance;
        private long sessionDurationSeconds;
        private String verificationStatus;
        private String verificationReason;
        private String launcherId;
    }
}
