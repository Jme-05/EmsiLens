package me.jaime.emsilens.verification;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class TokenVerifier {
    private static final Pattern LAUNCHER_ID = Pattern.compile("[A-Za-z0-9._-]{1,32}");
    private static final int MAX_TOKEN_LENGTH = 4096;

    private final byte[] secret;
    private final Duration maxLifetime;
    private final Duration clockSkew;

    public TokenVerifier(final byte[] secret, final Duration maxLifetime, final Duration clockSkew) {
        if (secret.length < 32) {
            throw new IllegalArgumentException("The verification key must contain at least 32 bytes");
        }
        this.secret = secret.clone();
        this.maxLifetime = Objects.requireNonNull(maxLifetime, "maxLifetime");
        this.clockSkew = Objects.requireNonNull(clockSkew, "clockSkew");
    }

    public Result verify(
        final String token,
        final UUID expectedPlayer,
        final String expectedChallenge,
        final Instant now
    ) {
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
            return Result.invalid("invalid-format");
        }

        final String[] tokenParts = token.split("\\.", -1);
        if (tokenParts.length != 2) return Result.invalid("invalid-format");

        final byte[] payloadBytes;
        final byte[] providedSignature;
        try {
            payloadBytes = Base64.getUrlDecoder().decode(tokenParts[0]);
            providedSignature = Base64.getUrlDecoder().decode(tokenParts[1]);
        } catch (IllegalArgumentException exception) {
            return Result.invalid("invalid-base64");
        }

        final byte[] expectedSignature;
        try {
            expectedSignature = hmac(payloadBytes);
        } catch (GeneralSecurityException exception) {
            return Result.invalid("signature-error");
        }
        if (!MessageDigest.isEqual(expectedSignature, providedSignature)) {
            return Result.invalid("invalid-signature");
        }

        final String payload = new String(payloadBytes, StandardCharsets.UTF_8);
        final String[] fields = payload.split("\\|", -1);
        if (fields.length != 6 || !fields[0].equals("v1")) {
            return Result.invalid("invalid-payload");
        }

        final UUID playerId;
        final long issuedAt;
        final long expiresAt;
        try {
            playerId = UUID.fromString(fields[1]);
            issuedAt = Long.parseLong(fields[3]);
            expiresAt = Long.parseLong(fields[4]);
        } catch (IllegalArgumentException exception) {
            return Result.invalid("invalid-claims");
        }

        final String launcherId = fields[2];
        if (!LAUNCHER_ID.matcher(launcherId).matches()) return Result.invalid("invalid-launcher");
        if (!playerId.equals(expectedPlayer)) return Result.invalid("wrong-player");
        if (!MessageDigest.isEqual(
            fields[5].getBytes(StandardCharsets.UTF_8),
            expectedChallenge.getBytes(StandardCharsets.UTF_8)
        )) {
            return Result.invalid("challenge-mismatch");
        }

        final Instant issued = Instant.ofEpochSecond(issuedAt);
        final Instant expires = Instant.ofEpochSecond(expiresAt);
        if (!expires.isAfter(issued) || Duration.between(issued, expires).compareTo(this.maxLifetime) > 0) {
            return Result.invalid("invalid-duration");
        }
        if (issued.isAfter(now.plus(this.clockSkew))) return Result.invalid("future-token");
        if (expires.isBefore(now.minus(this.clockSkew))) return Result.expired("expired");

        return Result.valid(launcherId, issued, expires);
    }

    private byte[] hmac(final byte[] payload) throws GeneralSecurityException {
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(this.secret, "HmacSHA256"));
        return mac.doFinal(payload);
    }

    public record Result(
        boolean valid,
        boolean expired,
        String launcherId,
        Instant issuedAt,
        Instant expiresAt,
        String reasonKey
    ) {
        private static Result valid(final String launcherId, final Instant issuedAt, final Instant expiresAt) {
            return new Result(true, false, launcherId, issuedAt, expiresAt, "token-valid");
        }

        private static Result invalid(final String reasonKey) {
            return new Result(false, false, "", Instant.EPOCH, Instant.EPOCH, reasonKey);
        }

        private static Result expired(final String reasonKey) {
            return new Result(false, true, "", Instant.EPOCH, Instant.EPOCH, reasonKey);
        }
    }
}
