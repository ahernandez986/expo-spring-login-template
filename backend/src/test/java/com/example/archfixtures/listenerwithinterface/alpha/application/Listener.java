package com.example.archfixtures.listenerwithinterface.alpha.application;

import com.example.archfixtures.listenerwithinterface.alpha.ReceivedEvent;
import org.springframework.modulith.events.ApplicationModuleListener;

class Listener {

	@ApplicationModuleListener
	void on(ReceivedEvent event) {
	}

}
