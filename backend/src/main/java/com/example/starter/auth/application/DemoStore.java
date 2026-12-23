package com.example.starter.auth.application;

import java.time.Instant;
import java.util.UUID;

/** Temporary users without a Google account. */
public interface DemoStore {

	/** @param nextEnd when the first of them ends, or null if there are none */
	record ActiveDemos(int count, Instant nextEnd) {
	}

	/** Makes other starts wait until the transaction ends, so that none counts the demos too early. */
	void lockStarts();

	ActiveDemos findActive(Instant now);

	/** Returns the identifier of the new user. */
	UUID create(Instant now, Instant endsAt);

}
