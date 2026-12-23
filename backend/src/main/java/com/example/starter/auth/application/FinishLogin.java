package com.example.starter.auth.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/** Turns a login completed with Google into a one-time code for the app. */
@Service
public class FinishLogin {

	static final Duration CODE_LIFETIME = Duration.ofSeconds(60);

	private final AuthorizedEmails authorizedEmails;

	private final TransactionOperations transaction;

	private final UserStore users;

	private final LoginCodeStore codes;

	private final Secrets secrets;

	private final Clock clock;

	FinishLogin(AuthorizedEmails authorizedEmails, TransactionOperations transaction, UserStore users,
			LoginCodeStore codes, Secrets secrets, Clock clock) {
		this.authorizedEmails = authorizedEmails;
		this.transaction = transaction;
		this.users = users;
		this.codes = codes;
		this.secrets = secrets;
		this.clock = clock;
	}

	/**
	 * The version of the privacy notice waits with the code. Only the exchange may record it as
	 * accepted, because it proves that the login comes back to whoever started it.
	 * <p>
	 * Empty if the person is not authorized. That is decided before the transaction, which would take a
	 * connection and wake up the database.
	 */
	public Optional<String> finish(GoogleAccount account, String codeChallenge, String redirectUri,
			String privacyNoticeVersion) {
		if (!account.emailVerified() || !authorizedEmails.include(account.email())) {
			return Optional.empty();
		}
		return Optional.of(transaction
			.execute(status -> saveCode(account, codeChallenge, redirectUri, privacyNoticeVersion)));
	}

	private String saveCode(GoogleAccount account, String codeChallenge, String redirectUri,
			String privacyNoticeVersion) {
		Instant now = clock.instant();
		UUID userId = users.findOrCreate(account, now);
		String code = secrets.random();
		codes.save(userId, secrets.hash(code), codeChallenge, redirectUri, privacyNoticeVersion,
				now.plus(CODE_LIFETIME));
		return code;
	}

}
