package com.example.archfixtures.scheduledtask.alpha.application;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class Cleanup {

	void start() {
		Executors.newSingleThreadScheduledExecutor().scheduleAtFixedRate(() -> {
		}, 1, 1, TimeUnit.HOURS);
	}

}
