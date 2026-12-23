package com.example.starter.auth.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class Sha256SecretsTests {

	private final Sha256Secrets secrets = new Sha256Secrets();

	/** The example of RFC 7636, appendix B. */
	@Test
	void aVerifierMatchesOnlyItsChallenge() {
		String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
		String challenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

		assertThat(secrets.matchesChallenge(verifier, challenge)).isTrue();
		assertThat(secrets.matchesChallenge(verifier + "x", challenge)).isFalse();
		assertThat(secrets.matchesChallenge(challenge, challenge)).isFalse();
	}

	@Test
	void randomValuesAre256BitsAndDoNotRepeat() {
		assertThat(Stream.generate(secrets::random).limit(1000)).doesNotHaveDuplicates()
			.allMatch(value -> value.matches("[A-Za-z0-9_-]{43}"));
	}

}
