package com.example.starter.auth.application;

/** The access token is still valid, but the database says that its session is no longer open. */
public class SessionClosedException extends RuntimeException {

	SessionClosedException() {
		super("The session is closed");
	}

}
