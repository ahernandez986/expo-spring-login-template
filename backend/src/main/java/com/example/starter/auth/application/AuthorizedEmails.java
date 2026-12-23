package com.example.starter.auth.application;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Decides who can use the application. The email only opens the door: the identity is always the sub
 * of Google. Every login and every refresh must ask.
 */
public final class AuthorizedEmails {

	/**
	 * Only Gmail, where Google itself guarantees who owns the address. Only ASCII, because some other
	 * characters become plain letters in lowercase and could imitate an authorized address.
	 */
	private static final Pattern GMAIL = Pattern.compile("[A-Za-z0-9._-]+@gmail\\.com", Pattern.CASE_INSENSITIVE);

	private final Set<String> emails;

	private AuthorizedEmails(Set<String> emails) {
		this.emails = emails;
	}

	/** Reads addresses separated by commas. A blank list authorizes nobody. */
	public static AuthorizedEmails parse(String list) {
		if (list.isBlank()) {
			return new AuthorizedEmails(Set.of());
		}
		Set<String> emails = Stream.of(list.split(",", -1)).map(String::strip).collect(Collectors.toSet());
		if (!emails.stream().allMatch(AuthorizedEmails::isGmail)) {
			// Without the value, which is personal data.
			throw new IllegalStateException(
					"AUTH_ALLOWED_EMAILS must be complete @gmail.com addresses separated by commas");
		}
		return new AuthorizedEmails(emails.stream().map(AuthorizedEmails::normalize).collect(Collectors.toSet()));
	}

	public boolean include(String email) {
		return isGmail(email) && emails.contains(normalize(email));
	}

	private static boolean isGmail(String email) {
		return GMAIL.matcher(email).matches();
	}

	private static String normalize(String email) {
		return email.toLowerCase(Locale.ROOT);
	}

}
