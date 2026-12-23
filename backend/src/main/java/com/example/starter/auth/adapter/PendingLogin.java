package com.example.starter.auth.adapter;

import java.io.Serializable;
import java.time.Duration;
import java.util.UUID;

/** Where the browser goes when it comes back from Google, and what it was sent there for. */
record PendingLogin(String redirectUri, String state, Purpose purpose) implements Serializable {

	/** A reauthentication never opens a session, and a login never grants a permission. */
	sealed interface Purpose extends Serializable {

		record SignIn(String codeChallenge, String privacyNoticeVersion) implements Purpose {
		}

		/** The rest waits in the database, bound to the user and to the session. */
		record Reauthenticate(UUID requestId) implements Purpose {
		}

	}

	/** Every value is safe in a URL: the address comes from a closed list, and the rest is base64url. */
	String success(String code) {
		return redirectUri + "?code=" + code + "&state=" + state;
	}

	String failure(LoginError error) {
		return redirectUri + "?error=" + error.value() + "&state=" + state;
	}

	/** Before going to Google. The app says how long to wait, because the browser would show only the error. */
	static String tooManyAttempts(String redirectUri, String state, Duration wait) {
		return redirectUri + "?error=too_many_attempts&retry_after=" + AttemptLimitsConfiguration.retryAfter(wait)
				+ "&state=" + state;
	}

	/** The LoginError values of the contract for whoever comes back from Google. */
	enum LoginError {

		UNAUTHORIZED_ACCOUNT("unauthorized_account"), CANCELLED("cancelled"), FAILED("failed");

		private final String value;

		LoginError(String value) {
			this.value = value;
		}

		String value() {
			return value;
		}

	}

}
