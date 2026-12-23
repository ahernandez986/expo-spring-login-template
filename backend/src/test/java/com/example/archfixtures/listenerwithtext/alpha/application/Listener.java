package com.example.archfixtures.listenerwithtext.alpha.application;

import org.springframework.modulith.events.ApplicationModuleListener;

class Listener {

	@ApplicationModuleListener
	void on(String text) {
	}

}
