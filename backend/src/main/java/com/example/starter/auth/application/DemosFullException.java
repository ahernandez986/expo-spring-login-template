package com.example.starter.auth.application;

import java.time.Duration;

/** There is no place for another demo. Nothing was created. */
public class DemosFullException extends RuntimeException {

	private final transient Duration retryAfter;

	/** Without a stack trace, because it is an expected answer. */
	public DemosFullException(Duration retryAfter) {
		super("Too many active demos", null, false, false);
		this.retryAfter = retryAfter;
	}

	/** Until the first active demo ends. */
	public Duration retryAfter() {
		return retryAfter;
	}

}
