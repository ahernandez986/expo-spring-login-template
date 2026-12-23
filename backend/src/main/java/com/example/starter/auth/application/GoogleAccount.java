package com.example.starter.auth.application;

import java.util.Objects;

/**
 * What the login keeps from the ID token of Google. The sub identifies the user; the email never does.
 *
 * @param emailVerified whether Google confirmed that the email belongs to this account
 * @param name null if Google did not send it
 */
public record GoogleAccount(String sub, String email, boolean emailVerified, String name) {

	public GoogleAccount {
		Objects.requireNonNull(sub);
		Objects.requireNonNull(email);
	}

	/** Records print their fields, and these are personal data. */
	@Override
	public String toString() {
		return "GoogleAccount";
	}

}
