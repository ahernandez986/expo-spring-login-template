package com.example.starter.auth.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * What an access token says about its user. Tokens hold whole seconds, so the dates have no
 * fraction.
 *
 * @param privacyNoticeVersion the accepted version, or null if the user accepted none
 */
public record AccessTokenClaims(UUID userId, UUID sessionId, String privacyNoticeVersion,
		Instant issuedAt, Instant expiresAt) {

	public static final Duration LIFETIME = Duration.ofMinutes(15);

	public AccessTokenClaims {
		Objects.requireNonNull(userId);
		Objects.requireNonNull(sessionId);
		if (!expiresAt.isAfter(issuedAt)) {
			throw new IllegalArgumentException("An access token cannot expire before it is issued");
		}
	}

	/** The token never outlives the session. Fails if the session already ended. */
	public static AccessTokenClaims forUser(UUID userId, UUID sessionId, String privacyNoticeVersion,
			Instant sessionEndsAt, Instant now) {
		Instant issuedAt = now.truncatedTo(ChronoUnit.SECONDS);
		Instant end = sessionEndsAt.truncatedTo(ChronoUnit.SECONDS);
		Instant expiresAt = issuedAt.plus(LIFETIME);
		return new AccessTokenClaims(userId, sessionId, privacyNoticeVersion, issuedAt,
				end.isBefore(expiresAt) ? end : expiresAt);
	}

}
