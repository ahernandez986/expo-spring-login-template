package com.example.starter.auth.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Where the purge deletes. */
public interface ExpiredData {

	/**
	 * Deletes the rows whose date is not after the limit, without waiting for those that another
	 * transaction is using. Needs a transaction.
	 * @return the identifiers of the deleted rows, never more than the maximum
	 */
	List<UUID> delete(ExpiredRows rows, Instant limit, int maximum);

}
