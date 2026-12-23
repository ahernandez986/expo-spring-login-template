package com.example.archfixtures.programmaticlistener.alpha.application;

import org.springframework.context.PayloadApplicationEvent;
import org.springframework.transaction.event.TransactionalApplicationListener;

class Listeners {

	TransactionalApplicationListener<PayloadApplicationEvent<String>> text() {
		return TransactionalApplicationListener.forPayload(text -> {
		});
	}

}
