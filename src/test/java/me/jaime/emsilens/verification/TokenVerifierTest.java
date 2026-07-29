package me.jaime.emsilens.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TokenVerifierTest {
    private byte[] secret;
    private TokenVerifier verifier;
    private UUID playerId;
    private Instant now;

    @BeforeEach
    void setUp() {
        this.secret = new byte[32];
        Arrays.fill(this.secret, (byte) 7);
        this.verifier = new TokenVerifier(this.secret, Duration.ofSeconds(60), Duration.ZERO);
        this.playerId = UUID.randomUUID();
        this.now = Instant.parse("2026-07-29T12:00:00Z");
    }

    @Test
    void acceptsSignedTokenForCurrentConnection() throws Exception {
        final String token = token(this.playerId, "EmsiLauncher", this.now.minusSeconds(1), this.now.plusSeconds(30), "abc");

        final TokenVerifier.Result result = this.verifier.verify(token, this.playerId, "abc", this.now);

        assertTrue(result.valid());
        assertEquals("EmsiLauncher", result.launcherId());
    }

    @Test
    void rejectsTokenForAnotherPlayer() throws Exception {
        final String token = token(UUID.randomUUID(), "EmsiLauncher", this.now.minusSeconds(1), this.now.plusSeconds(30), "abc");

        final TokenVerifier.Result result = this.verifier.verify(token, this.playerId, "abc", this.now);

        assertFalse(result.valid());
        assertEquals("wrong-player", result.reasonKey());
    }

    @Test
    void rejectsExpiredToken() throws Exception {
        final String token = token(this.playerId, "EmsiLauncher", this.now.minusSeconds(40), this.now.minusSeconds(1), "abc");

        final TokenVerifier.Result result = this.verifier.verify(token, this.playerId, "abc", this.now);

        assertFalse(result.valid());
        assertTrue(result.expired());
    }

    @Test
    void rejectsTamperedPayload() throws Exception {
        final String token = token(this.playerId, "EmsiLauncher", this.now.minusSeconds(1), this.now.plusSeconds(30), "abc");
        final String tampered = token.replaceFirst("^[^.]+", Base64.getUrlEncoder().withoutPadding().encodeToString(
            ("v1|" + this.playerId + "|OtherLauncher|" + this.now.minusSeconds(1).getEpochSecond()
                + "|" + this.now.plusSeconds(30).getEpochSecond() + "|abc").getBytes(StandardCharsets.UTF_8)
        ));

        final TokenVerifier.Result result = this.verifier.verify(tampered, this.playerId, "abc", this.now);

        assertFalse(result.valid());
        assertEquals("invalid-signature", result.reasonKey());
    }

    private String token(
        final UUID uuid,
        final String launcher,
        final Instant issuedAt,
        final Instant expiresAt,
        final String challenge
    ) throws Exception {
        final String payload = String.join(
            "|",
            "v1",
            uuid.toString(),
            launcher,
            Long.toString(issuedAt.getEpochSecond()),
            Long.toString(expiresAt.getEpochSecond()),
            challenge
        );
        final byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(this.secret, "HmacSHA256"));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payloadBytes)
            + "."
            + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payloadBytes));
    }
}
