package com.example.starter.auth.application;

/** Random values that the application hands out once and keeps only as a hash. */
public interface Secrets {

	/** 256 random bits, as 43 characters that are safe in a URL. */
	String random();

	byte[] hash(String secret);

	/** PKCE with S256 (RFC 7636): the challenge is the hash of the verifier. */
	boolean matchesChallenge(String verifier, String challenge);

}
