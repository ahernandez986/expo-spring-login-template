package com.example.starter.auth.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.starter.auth.domain.DeviceName;
import com.example.starter.auth.domain.RevocationReason;

public interface SessionStore {

	/** @param lastUsedAt the last refresh, not the last request */
	record OpenSession(UUID id, DeviceName device, Instant startedAt, Instant lastUsedAt) {
	}

	/**
	 * A refresh token with what decides whether it still works.
	 *
	 * @param rotated whether another token already replaced it
	 * @param email null for a demo
	 * @param privacyNoticeVersion the accepted version, or null if the user accepted none
	 * @param demoEndsAt null unless it is a demo
	 */
	record StoredRefreshToken(UUID userId, UUID sessionId, boolean sessionRevoked, boolean rotated, Instant expiresAt,
			String email, String privacyNoticeVersion, Instant demoEndsAt) {

		/** Never decided by a missing email. */
		boolean demo() {
			return demoEndsAt != null;
		}

		/** Records print their fields, and the email is personal data. */
		@Override
		public String toString() {
			return "StoredRefreshToken";
		}

	}

	/** Creates the session with its first refresh token, and returns its identifier. */
	UUID open(UUID userId, DeviceName device, byte[] refreshTokenHash, Instant now, Instant expiresAt);

	/**
	 * Finds a refresh token and locks its session until the transaction ends, so what it returns cannot
	 * change meanwhile. Empty if the token is unknown.
	 */
	Optional<StoredRefreshToken> lockByRefreshToken(byte[] refreshTokenHash);

	/**
	 * Replaces the active refresh token and records the use of the session.
	 * @param tokenExpiresAt when the new token expires. The session keeps its own end.
	 */
	void rotate(UUID userId, UUID sessionId, byte[] newRefreshTokenHash, Instant now, Instant tokenExpiresAt);

	/** The sessions neither revoked nor expired, the last used first. */
	List<OpenSession> findOpen(UUID userId, Instant now);

	/** The identifiers of the open sessions, locked until the transaction ends. */
	List<UUID> lockOpen(UUID userId, Instant now);

	/** Locks one session until the transaction ends and returns its device. Empty if it is not open. */
	Optional<DeviceName> lockIfOpen(UUID userId, UUID sessionId, Instant now);

	/** Locks every session of the user until the transaction ends, also the closed ones. */
	void lockAll(UUID userId);

	/** Returns the device of the session, or empty if it was already revoked or is not of this user. */
	Optional<DeviceName> revoke(UUID userId, UUID sessionId, RevocationReason reason, Instant now);

}
