package com.example.starter.auth.application;

/** Asks for a purge that runs later, so that nobody waits for it. */
public interface PurgeTrigger {

	/** After recording an event, once its transaction commits. */
	void eventRecorded();

}
