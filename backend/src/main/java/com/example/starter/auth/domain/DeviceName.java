package com.example.starter.auth.domain;

import java.util.regex.Pattern;

/** Model of the device, not the name that its owner gave it. */
public record DeviceName(String value) {

	private static final int MAX_LENGTH = 60;

	/** No control characters, no leading space and no half of a surrogate pair, which cannot be stored. */
	private static final Pattern VALID = Pattern
		.compile("[^\\x{0}-\\x{20}\\x{7F}\\p{Cs}][^\\x{0}-\\x{1F}\\x{7F}\\p{Cs}]*");

	public DeviceName {
		if (value == null || value.codePointCount(0, value.length()) > MAX_LENGTH || !VALID.matcher(value).matches()) {
			throw new IllegalArgumentException("Invalid device name");
		}
	}

}
