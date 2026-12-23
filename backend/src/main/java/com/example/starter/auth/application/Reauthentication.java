package com.example.starter.auth.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.example.starter.auth.application.ReauthenticationStore.FinishedRequest;
import com.example.starter.auth.application.ReauthenticationStore.OpenedRequest;
import com.example.starter.auth.application.ReauthenticationStore.StartedRequest;
import com.example.starter.auth.domain.DeviceName;
import com.example.starter.auth.domain.SecurityEventType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Asks for a recent login with Google before a sensitive action. The login alone grants nothing: the
 * permission exists only when the same session trades the code with the verifier of its request. The
 * code reaches only the app, so a stolen token is not enough (docs/adr/0006-reautenticacion.md).
 * <p>
 * Every step locks the session before touching what hangs from it, in the same order as the purge.
 * Only opening the request just checks it, because the return from Google checks it again.
 */
@Service
public class Reauthentication {

	/** From the request until Google returns, as long as the browser keeps a login. */
	static final Duration REQUEST_LIFETIME = Duration.ofMinutes(10);

	/** The ID token must be newer than this. */
	static final Duration MAX_LOGIN_AGE = Duration.ofMinutes(5);

	static final Duration PERMISSION_LIFETIME = Duration.ofMinutes(5);

	private final ReauthenticationStore store;

	private final UserSessions sessions;

	private final UserStore users;

	private final SecurityEvents events;

	private final Secrets secrets;

	private final Clock clock;

	Reauthentication(ReauthenticationStore store, UserSessions sessions, UserStore users, SecurityEvents events,
			Secrets secrets, Clock clock) {
		this.store = store;
		this.sessions = sessions;
		this.users = users;
		this.events = events;
		this.secrets = secrets;
		this.clock = clock;
	}

	/** How a login completed with Google ends. */
	public sealed interface Outcome {

		record Approved(String code) implements Outcome {

			/** Records print their fields, and the code is a secret. */
			@Override
			public String toString() {
				return "Approved";
			}

		}

		enum Rejected implements Outcome {

			/** Another Google account. */
			OTHER_ACCOUNT,

			/** The request or the login is too old, the nonce is another, or the session is closed. */
			NOT_VALID

		}

	}

	public record Permission(String value, Duration lifetime) {

		/** Records print their fields, and the value is a secret. */
		@Override
		public String toString() {
			return "Permission";
		}

	}

	/**
	 * Returns the identifier that the browser brings, which only opens the login.
	 * @throws SessionClosedException if the current session is not open
	 */
	@Transactional
	public String request(UUID userId, UUID currentSessionId, String codeChallenge, String redirectUri, String state) {
		sessions.lockCurrent(userId, currentSessionId);
		String request = secrets.random();
		store.saveRequest(userId, currentSessionId, secrets.hash(request), codeChallenge, redirectUri, state,
				clock.instant().plus(REQUEST_LIFETIME));
		return request;
	}

	/** Empty if the request does not work. The nonce is the one that the ID token must bring. */
	@Transactional
	public Optional<OpenedRequest> open(String request, String nonce) {
		return store.openRequest(secrets.hash(request), secrets.hash(nonce), clock.instant());
	}

	/**
	 * It never creates a user, changes an email or opens a session. The list of authorized emails does
	 * not matter here: whoever was removed can still delete their account while their token lasts.
	 */
	@Transactional
	public Outcome finish(UUID requestId, String googleSub, String nonce, Instant issuedAt) {
		Optional<StartedRequest> started = store.findRequest(requestId);
		if (started.isEmpty()) {
			return Outcome.Rejected.NOT_VALID;
		}
		UUID userId = started.get().userId();
		UUID sessionId = started.get().sessionId();
		if (sessions.lockIfOpen(userId, sessionId).isEmpty()) {
			return Outcome.Rejected.NOT_VALID;
		}
		// After the wait for the lock.
		Instant now = clock.instant();
		Optional<FinishedRequest> finished = store.finishRequest(requestId, secrets.hash(nonce), now);
		if (finished.isEmpty() || !issuedAt.isAfter(now.minus(MAX_LOGIN_AGE))) {
			return Outcome.Rejected.NOT_VALID;
		}
		if (!users.hasGoogleAccount(userId, googleSub)) {
			return Outcome.Rejected.OTHER_ACCOUNT;
		}
		String code = secrets.random();
		store.saveCode(userId, sessionId, secrets.hash(code), finished.get().codeChallenge(),
				finished.get().redirectUri(), now.plus(FinishLogin.CODE_LIFETIME));
		return new Outcome.Approved(code);
	}

	/**
	 * Empty if the code or the verifier is not valid. It does not throw, because that would undo the
	 * use of the code: a wrong verifier also spends it.
	 * @throws SessionClosedException if the current session is not open
	 */
	@Transactional
	public Optional<Permission> exchange(UUID userId, UUID currentSessionId, String code, String codeVerifier) {
		DeviceName device = sessions.lockCurrent(userId, currentSessionId);
		Instant now = clock.instant();
		return store.useCode(userId, currentSessionId, secrets.hash(code), now)
			.filter(challenge -> secrets.matchesChallenge(codeVerifier, challenge))
			.map(challenge -> grant(userId, currentSessionId, device, now));
	}

	private Permission grant(UUID userId, UUID sessionId, DeviceName device, Instant now) {
		String permission = secrets.random();
		store.savePermission(userId, sessionId, secrets.hash(permission), now.plus(PERMISSION_LIFETIME));
		events.write(SecurityEventType.REAUTHENTICATED, userId, sessionId, device, now);
		return new Permission(permission, PERMISSION_LIFETIME);
	}

	/**
	 * Spends the permission in the transaction of the action that needs it, whose session is already
	 * locked. Returns false if it does not work.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean usePermission(UUID userId, UUID currentSessionId, String permission) {
		return store.usePermission(userId, currentSessionId, secrets.hash(permission), clock.instant());
	}

}
