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
public record AccessTokenClaims(UUID userId, UUID sessionId, String privacyNoticeVersion, boolean demo,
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
		return until(sessionEndsAt, userId, sessionId, privacyNoticeVersion, false, now);
	}

	/** The token never outlives the demo. Fails if the demo already ended. */
	public static AccessTokenClaims forDemo(UUID userId, UUID sessionId, Instant demoEndsAt, Instant now) {
		return until(demoEndsAt, userId, sessionId, null, true, now);
	}

	private static AccessTokenClaims until(Instant endsAt, UUID userId, UUID sessionId, String privacyNoticeVersion,
			boolean demo, Instant now) {
		Instant issuedAt = now.truncatedTo(ChronoUnit.SECONDS);
		Instant end = endsAt.truncatedTo(ChronoUnit.SECONDS);
		Instant expiresAt = issuedAt.plus(LIFETIME);
		return new AccessTokenClaims(userId, sessionId, privacyNoticeVersion, demo, issuedAt,
				end.isBefore(expiresAt) ? end : expiresAt);
	}

}
