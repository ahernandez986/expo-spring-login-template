package com.example.starter.auth.application;

import java.time.Duration;

/** The attempt was rejected and changed nothing. */
public class TooManyAttemptsException extends RuntimeException {

	private final transient Duration retryAfter;

	/** Without a stack trace, because an attack would create many. */
	public TooManyAttemptsException(Duration retryAfter) {
		super("Too many attempts", null, false, false);
		this.retryAfter = retryAfter;
	}

	public Duration retryAfter() {
		return retryAfter;
	}

}
