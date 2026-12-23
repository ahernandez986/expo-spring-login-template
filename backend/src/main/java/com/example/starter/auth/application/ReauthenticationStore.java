package com.example.starter.auth.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Requests, codes and permissions of a reauthentication (docs/adr/0006-reautenticacion.md). */
public interface ReauthenticationStore {

	/** What the app sent when it asked, except for the address and the state. */
	record StartedRequest(UUID userId, UUID sessionId) {
	}

	/** Where to return to the app once Google answers. */
	record OpenedRequest(UUID id, String redirectUri, String state) {
	}

	/** What the return from Google needs from the request that it finishes. */
	record FinishedRequest(String codeChallenge, String redirectUri) {
	}

	void saveRequest(UUID userId, UUID sessionId, byte[] requestHash, String codeChallenge, String redirectUri,
			String state, Instant expiresAt);

	/**
	 * Uses the request and keeps the nonce that Google must return. Empty if it is unknown, expired or
	 * already used, also at the same time, or if its session is closed.
	 */
	Optional<OpenedRequest> openRequest(byte[] requestHash, byte[] nonceHash, Instant now);

	/** Whose request it is. It locks nothing, because the session must be locked first. */
	Optional<StartedRequest> findRequest(UUID requestId);

	/** Deletes the request, so it finishes once. Empty if it expired or the nonce is another. */
	Optional<FinishedRequest> finishRequest(UUID requestId, byte[] nonceHash, Instant now);

	void saveCode(UUID userId, UUID sessionId, byte[] codeHash, String codeChallenge, String redirectUri,
			Instant expiresAt);

	/**
	 * Marks the code as used and returns its challenge. Empty, without using it, if the code is of
	 * another session or of a login.
	 */
	Optional<String> useCode(UUID userId, UUID sessionId, byte[] codeHash, Instant now);

	void savePermission(UUID userId, UUID sessionId, byte[] permissionHash, Instant expiresAt);

	/** Returns false if it is unknown, expired, already used or of another session, or if its session is closed. */
	boolean usePermission(UUID userId, UUID sessionId, byte[] permissionHash, Instant now);

}
