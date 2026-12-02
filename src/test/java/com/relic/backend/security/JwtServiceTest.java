package com.relic.backend.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String VALID_SECRET = "unit-test-signing-key-at-least-32-bytes-long";

    @Test
    void generatesATokenThatRoundTripsTheUsernameAndIsValid() {
        JwtService jwtService = new JwtService(VALID_SECRET, 15);

        String token = jwtService.generateAccessToken("alice", "MANAGER");

        assertThat(jwtService.isValid(token)).isTrue();
        assertThat(jwtService.extractUsername(token)).isEqualTo("alice");
    }

    @Test
    void rejectsATokenThatWasNeverIssuedByThisKey() {
        JwtService issuer = new JwtService(VALID_SECRET, 15);
        JwtService differentKey = new JwtService("a-completely-different-32-byte-plus-secret-key", 15);

        String token = issuer.generateAccessToken("alice", "MANAGER");

        // Signed with a different key - must not be accepted as valid, or
        // a leaked/rotated-out secret would still let old tokens through.
        assertThat(differentKey.isValid(token)).isFalse();
    }

    @Test
    void rejectsAnAlreadyExpiredToken() {
        // Zero minutes means the expiration is effectively "now", so the
        // token is already expired as soon as it's issued.
        JwtService jwtService = new JwtService(VALID_SECRET, 0);

        String token = jwtService.generateAccessToken("alice", "DEVELOPER");

        assertThat(jwtService.isValid(token)).isFalse();
    }

    @Test
    void rejectsAMalformedToken() {
        JwtService jwtService = new JwtService(VALID_SECRET, 15);

        assertThat(jwtService.isValid("not-a-real-jwt")).isFalse();
    }

    @Test
    void failsAtConstructionRatherThanSigningWithATooShortKey() {
        // HS256 needs a key of at least 256 bits (32 bytes). A short
        // secret must fail loudly at startup, not silently sign tokens
        // with a brute-forceable key.
        assertThatThrownBy(() -> new JwtService("too-short", 15))
                .isInstanceOf(io.jsonwebtoken.security.WeakKeyException.class);
    }
}
