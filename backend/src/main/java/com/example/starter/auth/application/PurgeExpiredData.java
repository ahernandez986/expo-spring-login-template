package com.example.starter.auth.application;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/** Deletes what expired, in small transactions (docs/adr/0009-purga-sin-sondeo.md). */
@Service
public class PurgeExpiredData {

	static final int BATCH = 100;

	/** What remains waits for the next purge. */
	static final int MAX_BATCHES = 10;

	private static final Logger log = LoggerFactory.getLogger(PurgeExpiredData.class);

	private final ExpiredData data;

	private final TransactionOperations transaction;

	private final Clock clock;

	PurgeExpiredData(ExpiredData data, TransactionOperations transaction, Clock clock) {
		this.data = data;
		this.transaction = transaction;
		this.clock = clock;
	}

	public void purgeAll() {
		for (ExpiredRows rows : ExpiredRows.values()) {
			purge(rows);
		}
	}

	/** Never fails, so one kind of row does not stop the others. */
	public void purge(ExpiredRows rows) {
		try {
			int deleted = BATCH;
			for (int i = 0; i < MAX_BATCHES && deleted == BATCH; i++) {
				deleted = transaction.execute(status -> deleteBatch(rows));
			}
		}
		catch (RuntimeException ex) {
			// Without its message, which could hold personal data.
			log.warn("The purge of {} failed with {}", rows, ex.getClass().getName());
		}
	}

	private int deleteBatch(ExpiredRows rows) {
		return data.delete(rows, clock.instant().minus(rows.kept()), BATCH).size();
	}

}
