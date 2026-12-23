package com.example.starter.auth.application;

import java.util.UUID;

/** How often one session can refresh, wherever the requests come from. */
public interface RefreshLimit {

	/** @throws TooManyAttemptsException if the session is over its limit */
	void count(UUID sessionId);

}
