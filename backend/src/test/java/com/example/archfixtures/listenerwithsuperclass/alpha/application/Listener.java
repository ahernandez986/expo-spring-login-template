package com.example.archfixtures.listenerwithsuperclass.alpha.application;

import com.example.archfixtures.listenerwithsuperclass.alpha.ReceivedEvent;
import org.springframework.modulith.events.ApplicationModuleListener;

class Listener {

	@ApplicationModuleListener
	void on(ReceivedEvent event) {
	}

}
