package com.example.starter.auth.adapter;

import java.util.regex.Pattern;

/**
 * Who issues the access tokens and who they are for (docs/adr/0013-valores-propios-de-cada-app.md).
 * They name the application, not the environment: each environment is told apart by its own key.
 */
record TokenIdentity(String issuer, String audience) {

	/** A plain name. RFC 7519 asks for a URI when it has a colon, and nothing here needs one. */
	private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{1,58}[a-z0-9]");

	TokenIdentity {
		requireName("auth.tokens.issuer", issuer);
		requireName("auth.tokens.audience", audience);
	}

	private static void requireName(String setting, String value) {
		if (!NAME.matcher(value).matches()) {
			throw new IllegalStateException(
					setting + " must have 3 to 60 lowercase letters, digits or hyphens, without a hyphen at the ends");
		}
	}

}
