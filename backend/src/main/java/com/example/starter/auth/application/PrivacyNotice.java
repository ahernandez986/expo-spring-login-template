package com.example.starter.auth.application;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The current privacy notice. Its text says which version it is, so both always change together. */
public final class PrivacyNotice {

	/** The repository is public, so the text holds this mark instead of the address. */
	private static final String CONTACT_MARK = "{{correo_de_contacto}}";

	private static final Pattern VERSION_LINE = Pattern.compile("^Versión ([A-Za-z0-9._-]{1,20}) · Vigente desde el .+$",
			Pattern.MULTILINE);

	/** Without characters that Markdown could read as something else than an address. */
	private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

	private final String version;

	private final String content;

	private PrivacyNotice(String version, String content) {
		this.version = version;
		this.content = content;
	}

	/**
	 * @param contactRequired whether people can sign in, because they must know whom to write to
	 */
	public static PrivacyNotice parse(String text, String contactEmail, boolean contactRequired) {
		Matcher version = VERSION_LINE.matcher(text);
		if (!version.find() || !text.contains(CONTACT_MARK)) {
			throw new IllegalStateException("The privacy notice needs its version and the mark of the contact email");
		}
		String email = contactEmail.strip();
		if (email.isEmpty() && contactRequired) {
			throw new IllegalStateException("PRIVACY_CONTACT_EMAIL is missing, and the login with Google needs it");
		}
		if (!email.isEmpty() && !EMAIL.matcher(email).matches()) {
			// Without the value, which could be private.
			throw new IllegalStateException("PRIVACY_CONTACT_EMAIL must be one email address");
		}
		return new PrivacyNotice(version.group(1),
				text.replace(CONTACT_MARK, email.isEmpty() ? "(correo sin configurar)" : email));
	}

	public String version() {
		return version;
	}

	/** In Spanish, in Markdown. */
	public String content() {
		return content;
	}

	/** @param accepted null if the user accepted none */
	public boolean isCurrent(String accepted) {
		return version.equals(accepted);
	}

}
