package com.example.starter.auth.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import com.example.starter.auth.application.SessionStore.StoredRefreshToken;
import com.example.starter.auth.domain.RevocationReason;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Trades a refresh token, which stops working, for new tokens of the same session. */
@Service
public class RefreshSession {

	private final SessionStore sessions;

	private final SessionRevoker revoker;

	private final AuthorizedEmails authorizedEmails;

	private final RefreshLimit limit;

	private final SessionTokenIssuer tokens;

	private final Secrets secrets;

	private final Clock clock;

	RefreshSession(SessionStore sessions, SessionRevoker revoker, AuthorizedEmails authorizedEmails,
			RefreshLimit limit, SessionTokenIssuer tokens, Secrets secrets, Clock clock) {
		this.sessions = sessions;
		this.revoker = revoker;
		this.authorizedEmails = authorizedEmails;
		this.limit = limit;
		this.tokens = tokens;
		this.secrets = secrets;
		this.clock = clock;
	}

	/**
	 * Empty if the token does not work. It does not throw, because that would undo the revocation.
	 * <p>
	 * Of two simultaneous refreshes the second one waits, finds its token rotated and revokes the
	 * session, because nobody can tell which of the two is the thief (docs/adr/0004).
	 * @param googleLogin whether the login with Google is on. With it off, only a demo stays inside.
	 * @throws TooManyAttemptsException if the session refreshed too often. The token still works.
	 */
	@Transactional
	public Optional<SessionTokens> refresh(String refreshToken, boolean googleLogin) {
		return sessions.lockByRefreshToken(secrets.hash(refreshToken))
			.filter(stored -> !stored.sessionRevoked())
			.flatMap(stored -> renew(stored, googleLogin));
	}

	private Optional<SessionTokens> renew(StoredRefreshToken stored, boolean googleLogin) {
		// Before the expiry: a reused token gives the thief away even if it already expired.
		if (stored.rotated()) {
			revoker.revoke(stored.userId(), stored.sessionId(), RevocationReason.REFRESH_REUSE);
			return Optional.empty();
		}
		Instant now = clock.instant();
		if (!now.isBefore(stored.expiresAt())) {
			return Optional.empty();
		}
		if (!stored.demo()) {
			if (!googleLogin) {
				// The session stays, because the login can be turned on again.
				return Optional.empty();
			}
			if (!authorizedEmails.include(stored.email())) {
				revoker.revoke(stored.userId(), stored.sessionId(), RevocationReason.EMAIL_REMOVED);
				return Optional.empty();
			}
		}
		// Last, so that a session over the limit is still revoked. Nothing has changed yet.
		limit.count(stored.sessionId());
		String refreshToken = tokens.newRefreshToken();
		// The new token ends with the session, which refreshing never extends.
		sessions.rotate(stored.userId(), stored.sessionId(), secrets.hash(refreshToken), now, stored.expiresAt());
		return Optional.of(stored.demo()
				? tokens.issueForDemo(stored.userId(), stored.sessionId(), stored.demoEndsAt(), refreshToken, now)
				: tokens.issue(stored.userId(), stored.sessionId(), stored.privacyNoticeVersion(), stored.expiresAt(),
						refreshToken, now));
	}

}
