package com.example.starter.auth.adapter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

import com.example.starter.auth.application.Secrets;
import org.springframework.stereotype.Component;

@Component
class Sha256Secrets implements Secrets {

	private static final int BYTES = 32;

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

	@Override
	public String random() {
		byte[] value = new byte[BYTES];
		RANDOM.nextBytes(value);
		return BASE64_URL.encodeToString(value);
	}

	/** A fast hash is enough because the values are random, not passwords. */
	@Override
	public byte[] hash(String secret) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Every Java platform has SHA-256", ex);
		}
	}

	@Override
	public boolean matchesChallenge(String verifier, String challenge) {
		return MessageDigest.isEqual(BASE64_URL.encode(hash(verifier)), challenge.getBytes(StandardCharsets.UTF_8));
	}

}
