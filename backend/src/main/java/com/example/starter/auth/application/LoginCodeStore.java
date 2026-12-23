package com.example.starter.auth.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** One-time codes that the app trades for the tokens of a session. */
public interface LoginCodeStore {

	/** @param privacyNoticeVersion the version that the app showed when the login started */
	record UsedLoginCode(UUID userId, String codeChallenge, String privacyNoticeVersion) {
	}

	/** The session that a used code opened. */
	record OpenedSession(UUID userId, UUID sessionId, String codeChallenge) {
	}

	void save(UUID userId, byte[] codeHash, String codeChallenge, String redirectUri, String privacyNoticeVersion,
			Instant expiresAt);

	/** Marks the code as used. Empty if it is unknown, expired or already used, also at the same time. */
	Optional<UsedLoginCode> use(byte[] codeHash, Instant now);

	/** Remembers the session that a code opened, in the transaction that used the code. */
	void opened(byte[] codeHash, UUID sessionId);

	/** Empty if the code is unknown, was not used, or opened nothing. */
	Optional<OpenedSession> findOpened(byte[] codeHash);

}
