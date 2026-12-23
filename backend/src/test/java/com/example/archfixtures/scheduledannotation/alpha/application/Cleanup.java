package com.example.archfixtures.scheduledannotation.alpha.application;

import org.springframework.scheduling.annotation.Scheduled;

class Cleanup {

	@Scheduled(fixedRate = 1000)
	void run() {
		// Never runs: the rule rejects it.
	}

}
