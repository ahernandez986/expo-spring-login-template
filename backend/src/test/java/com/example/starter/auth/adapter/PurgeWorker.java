package com.example.starter.auth.adapter;

import java.util.concurrent.TimeUnit;

import org.springframework.context.ApplicationContext;

/** Lets the tests wait for the purge, which runs in its own thread. */
public final class PurgeWorker {

	private PurgeWorker() {
	}

	/** Returns when every purge requested until now has finished. */
	public static void await(ApplicationContext context) throws Exception {
		context.getBean(BackgroundPurge.class).worker.submit(() -> {
		}).get(20, TimeUnit.SECONDS);
	}

}
