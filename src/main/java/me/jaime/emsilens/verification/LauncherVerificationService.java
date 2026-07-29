package me.jaime.emsilens.verification;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import me.jaime.emsilens.EmsiLensPlugin;
import org.bukkit.entity.Player;

public final class LauncherVerificationService {
    public static final String CHALLENGE_CHANNEL = "emsilens:challenge";
    public static final String VERIFY_CHANNEL = "emsilens:verify";

    private static final int SECRET_BYTES = 32;
    private static final int CHALLENGE_BYTES = 24;
    private static final int MAX_MESSAGE_BYTES = 4096;

    private final EmsiLensPlugin plugin;
    private final SecureRandom random = new SecureRandom();
    private final Map<UUID, Challenge> challenges = new ConcurrentHashMap<>();
    private final Map<UUID, VerificationState> states = new ConcurrentHashMap<>();

    private volatile boolean enabled;
    private volatile boolean required;
    private volatile int challengeTimeoutSeconds;
    private volatile int enforcementDelaySeconds;
    private volatile TokenVerifier verifier;

    public LauncherVerificationService(final EmsiLensPlugin plugin) {
        this.plugin = plugin;
        this.reload();
    }

    public void reload() {
        this.enabled = this.plugin.getConfig().getBoolean("verification.enabled", true);
        this.required = this.plugin.getConfig().getBoolean("verification.required", false);
        this.challengeTimeoutSeconds = Math.max(
            5,
            this.plugin.getConfig().getInt("verification.challenge-timeout-seconds", 30)
        );
        this.enforcementDelaySeconds = Math.max(
            5,
            this.plugin.getConfig().getInt("verification.enforcement-delay-seconds", 20)
        );

        if (!this.enabled) {
            this.verifier = null;
            this.challenges.clear();
            this.states.replaceAll((ignored, state) -> VerificationState.disabled());
            return;
        }

        final int maxLifetime = Math.max(
            10,
            this.plugin.getConfig().getInt("verification.token-max-lifetime-seconds", 60)
        );
        final int clockSkew = Math.max(
            0,
            this.plugin.getConfig().getInt("verification.allowed-clock-skew-seconds", 5)
        );

        try {
            this.verifier = new TokenVerifier(
                this.loadOrCreateSecret(),
                Duration.ofSeconds(maxLifetime),
                Duration.ofSeconds(clockSkew)
            );
        } catch (IOException | IllegalArgumentException exception) {
            this.enabled = false;
            this.required = false;
            this.verifier = null;
            this.plugin.getLogger().log(
                Level.SEVERE,
                this.plugin.language().text("log.verification-disabled"),
                exception
            );
        }
    }

    public void begin(final Player player) {
        if (!this.enabled || this.verifier == null) {
            this.states.put(player.getUniqueId(), VerificationState.disabled());
            return;
        }

        final Instant issuedAt = Instant.now();
        final Instant expiresAt = issuedAt.plusSeconds(this.challengeTimeoutSeconds);
        final Challenge challenge = new Challenge(this.randomToken(CHALLENGE_BYTES), issuedAt, expiresAt);
        this.challenges.put(player.getUniqueId(), challenge);
        this.states.put(player.getUniqueId(), VerificationState.unverified());
        this.trySendChallenge(player);
    }

    public boolean trySendChallenge(final Player player) {
        if (!this.enabled || !player.isOnline()) return false;
        if (!player.getListeningPluginChannels().contains(CHALLENGE_CHANNEL)) return false;
        final Challenge challenge = this.challenges.get(player.getUniqueId());
        if (challenge == null || challenge.expiresAt().isBefore(Instant.now())) return false;

        final String payload = String.join(
            "|",
            "v1",
            challenge.value(),
            Long.toString(challenge.issuedAt().getEpochSecond()),
            Long.toString(challenge.expiresAt().getEpochSecond())
        );
        try {
            player.sendPluginMessage(
                this.plugin,
                CHALLENGE_CHANNEL,
                payload.getBytes(StandardCharsets.UTF_8)
            );
            this.states.put(
                player.getUniqueId(),
                new VerificationState(VerificationStatus.PENDING, "", "waiting-token")
            );
            return true;
        } catch (IllegalArgumentException exception) {
            this.plugin.getLogger().fine(
                "The client used by " + player.getName() + " is not listening for EmsiLens messages yet"
            );
            return false;
        }
    }

    public VerificationState verify(final Player player, final byte[] message) {
        final UUID playerId = player.getUniqueId();
        if (!this.enabled || this.verifier == null) return VerificationState.disabled();

        final VerificationState current = this.state(playerId);
        if (current.status() == VerificationStatus.VERIFIED) return current;

        final Challenge challenge = this.challenges.get(playerId);
        if (challenge == null) return this.remember(playerId, VerificationStatus.INVALID, "no-challenge");
        if (challenge.expiresAt().isBefore(Instant.now())) {
            this.challenges.remove(playerId);
            return this.remember(playerId, VerificationStatus.EXPIRED, "challenge-expired");
        }
        if (message.length == 0 || message.length > MAX_MESSAGE_BYTES) {
            return this.remember(playerId, VerificationStatus.INVALID, "invalid-message-size");
        }

        final TokenVerifier.Result result = this.verifier.verify(
            new String(message, StandardCharsets.UTF_8),
            playerId,
            challenge.value(),
            Instant.now()
        );

        final VerificationState state;
        if (result.valid()) {
            state = new VerificationState(VerificationStatus.VERIFIED, result.launcherId(), result.reasonKey());
            this.challenges.remove(playerId);
        } else if (result.expired()) {
            state = new VerificationState(VerificationStatus.EXPIRED, "", result.reasonKey());
        } else {
            state = new VerificationState(VerificationStatus.INVALID, "", result.reasonKey());
        }
        this.states.put(playerId, state);
        return state;
    }

    public VerificationState state(final UUID playerId) {
        if (!this.enabled) return VerificationState.disabled();
        final Challenge challenge = this.challenges.get(playerId);
        final VerificationState state = this.states.getOrDefault(playerId, VerificationState.unverified());
        if (challenge != null && challenge.expiresAt().isBefore(Instant.now())) {
            this.challenges.remove(playerId);
            if (state.status() == VerificationStatus.PENDING) {
                return this.remember(playerId, VerificationStatus.UNVERIFIED, "token-timeout");
            }
        }
        return state;
    }

    public void finish(final UUID playerId) {
        this.challenges.remove(playerId);
        this.states.remove(playerId);
    }

    public void clear() {
        this.challenges.clear();
        this.states.clear();
    }

    public boolean enabled() {
        return this.enabled;
    }

    public boolean required() {
        return this.enabled && this.required;
    }

    public long enforcementDelayTicks() {
        return this.enforcementDelaySeconds * 20L;
    }

    public long challengeTimeoutTicks() {
        return this.challengeTimeoutSeconds * 20L;
    }

    public long verifiedCount() {
        return this.states.values().stream()
            .filter(state -> state.status() == VerificationStatus.VERIFIED)
            .count();
    }

    private VerificationState remember(
        final UUID playerId,
        final VerificationStatus status,
        final String reasonKey
    ) {
        final VerificationState state = new VerificationState(status, "", reasonKey);
        this.states.put(playerId, state);
        return state;
    }

    private byte[] loadOrCreateSecret() throws IOException {
        final Path dataDirectory = this.plugin.getDataFolder().toPath();
        Files.createDirectories(dataDirectory);
        final Path secretFile = dataDirectory.resolve("secret.key");
        if (Files.exists(secretFile)) {
            final byte[] decoded;
            try {
                decoded = Base64.getUrlDecoder().decode(
                    Files.readString(secretFile, StandardCharsets.UTF_8).trim()
                );
            } catch (IllegalArgumentException exception) {
                throw new IOException("secret.key does not contain valid URL-safe Base64", exception);
            }
            if (decoded.length < SECRET_BYTES) throw new IOException("secret.key is too short");
            return decoded;
        }

        final byte[] secret = new byte[SECRET_BYTES];
        this.random.nextBytes(secret);
        final String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Files.writeString(
            secretFile,
            encoded + System.lineSeparator(),
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE
        );
        this.plugin.getLogger().info(this.plugin.language().text("log.secret-created"));
        return secret;
    }

    private String randomToken(final int bytes) {
        final byte[] value = new byte[bytes];
        this.random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private record Challenge(String value, Instant issuedAt, Instant expiresAt) {
    }
}
