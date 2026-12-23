package com.example.archfixtures.valid.beta.application;

import com.example.archfixtures.valid.alpha.ChangedEvent;
import org.springframework.modulith.events.ApplicationModuleListener;

class ChangeListener {

	@ApplicationModuleListener
	void on(ChangedEvent event) {
	}

}
