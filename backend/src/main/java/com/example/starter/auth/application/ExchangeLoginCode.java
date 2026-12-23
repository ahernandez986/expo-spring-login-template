package com.example.starter.auth.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.example.starter.auth.application.LoginCodeStore.UsedLoginCode;
import com.example.starter.auth.domain.DeviceName;
import com.example.starter.auth.domain.RevocationReason;
import com.example.starter.auth.domain.SecurityEventType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Trades a login code for the tokens of a new session. */
@Service
public class ExchangeLoginCode {

	private final LoginCodeStore codes;

	private final SessionStore sessions;

	private final SessionRevoker revoker;

	private final UserStore users;

	private final PrivacyNotice notice;

	private final SecurityEvents events;

	private final SessionTokenIssuer tokens;

	private final Secrets secrets;

	private final Clock clock;

	ExchangeLoginCode(LoginCodeStore codes, SessionStore sessions, SessionRevoker revoker, UserStore users,
			PrivacyNotice notice, SecurityEvents events, SessionTokenIssuer tokens, Secrets secrets, Clock clock) {
		this.codes = codes;
		this.sessions = sessions;
		this.revoker = revoker;
		this.users = users;
		this.notice = notice;
		this.events = events;
		this.tokens = tokens;
		this.secrets = secrets;
		this.clock = clock;
	}

	/**
	 * Empty if the code or the verifier is not valid. It does not throw, because that would undo the
	 * use of the code: a wrong verifier also spends it, so a stolen code allows a single attempt.
	 * <p>
	 * Using a code again with its verifier closes the session that it opened, because nobody can tell
	 * which of the two is the thief. Without the verifier nothing closes: otherwise a stolen code would
	 * be enough to throw its owner out.
	 */
	@Transactional
	public Optional<SessionTokens> exchange(String code, String codeVerifier, DeviceName device) {
		Instant now = clock.instant();
		byte[] codeHash = secrets.hash(code);
		Optional<UsedLoginCode> firstUse = codes.use(codeHash, now);
		if (firstUse.isEmpty()) {
			codes.findOpened(codeHash)
				.filter(opened -> secrets.matchesChallenge(codeVerifier, opened.codeChallenge()))
				.ifPresent(opened -> revoker.revoke(opened.userId(), opened.sessionId(), RevocationReason.CODE_REUSE));
		}
		return firstUse.filter(used -> secrets.matchesChallenge(codeVerifier, used.codeChallenge()))
			.map(used -> openSession(codeHash, used, device, now));
	}

	private SessionTokens openSession(byte[] codeHash, UsedLoginCode used, DeviceName device, Instant now) {
		UUID userId = used.userId();
		String accepted = acceptedNotice(used, now);
		String refreshToken = tokens.newRefreshToken();
		Instant endsAt = SessionTokenIssuer.endOfSession(now);
		UUID sessionId = sessions.open(userId, device, secrets.hash(refreshToken), now, endsAt);
		codes.opened(codeHash, sessionId);
		events.write(SecurityEventType.SIGNED_IN, userId, sessionId, device, now);
		return tokens.issue(userId, sessionId, accepted, endsAt, refreshToken, now);
	}

	/**
	 * Continuing with Google accepts the notice that the app showed. If it changed meanwhile, the login
	 * goes on with the version that the user had accepted before, if any, and the API asks for the new one.
	 */
	private String acceptedNotice(UsedLoginCode used, Instant now) {
		if (notice.isCurrent(used.privacyNoticeVersion())) {
			users.acceptPrivacyNotice(used.userId(), used.privacyNoticeVersion(), now);
			return used.privacyNoticeVersion();
		}
		return users.findProfile(used.userId()).orElseThrow().privacyNoticeVersion();
	}

}
