package com.example.starter.auth.application;

import java.util.regex.Pattern;

/**
 * How a refresh token looks: the prefix of the application, a mark and 256 random bits. The contract,
 * the app and the gitleaks rule repeat the prefix, and a test compares them. With another prefix no
 * open session can be renewed, but none is revoked: it is not a way to close them.
 */
public final class RefreshTokenFormat {

	private static final Pattern PREFIX = Pattern.compile("[a-z][a-z0-9]{1,9}");

	private static final String MARK = "_rt_";

	private final String start;

	private final Pattern token;

	public RefreshTokenFormat(String prefix) {
		if (!PREFIX.matcher(prefix).matches()) {
			throw new IllegalStateException(
					"auth.tokens.refresh-prefix must have 2 to 10 lowercase letters or digits, starting with a letter");
		}
		this.start = prefix + MARK;
		this.token = Pattern.compile(start + "[A-Za-z0-9_-]{43}");
	}

	String withRandom(String random) {
		return start + random;
	}

	/** Lets a malformed token be rejected without asking the database. */
	public boolean matches(String value) {
		return value != null && token.matcher(value).matches();
	}

}
