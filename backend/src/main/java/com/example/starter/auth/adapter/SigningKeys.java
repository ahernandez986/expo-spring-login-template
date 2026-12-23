package com.example.starter.auth.adapter;

import java.text.ParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;

/**
 * The key that signs access tokens, and the public part of every key that verifies them.
 *
 * <p>
 * No error includes the configured text or the original exception, because either could contain the
 * private key.
 */
record SigningKeys(ECKey active, JWKSet verification) {

	/** Reads a JWK Set where only the active key has its private part. */
	static SigningKeys parse(String jwkSet) {
		List<JWK> keys;
		try {
			keys = JWKSet.parse(jwkSet).getKeys();
		}
		catch (ParseException | RuntimeException ex) {
			throw invalid("it is not a JWK Set");
		}
		ECKey active = null;
		List<JWK> verification = new ArrayList<>();
		Set<String> ids = new HashSet<>();
		for (JWK jwk : keys) {
			if (!(jwk instanceof ECKey key) || !Curve.P_256.equals(key.getCurve())) {
				throw invalid("every key must use the P-256 curve");
			}
			if (key.getAlgorithm() != null && !JWSAlgorithm.ES256.equals(key.getAlgorithm())
					|| key.getKeyUse() != null && !KeyUse.SIGNATURE.equals(key.getKeyUse())) {
				throw invalid("every key must be for ES256 signatures");
			}
			if (key.getKeyID() == null || key.getKeyID().isBlank() || !ids.add(key.getKeyID())) {
				throw invalid("every key needs its own kid");
			}
			// Built again so that no other field of the configuration is published.
			ECKey.Builder builder = new ECKey.Builder(Curve.P_256, key.getX(), key.getY()).keyID(key.getKeyID())
				.keyUse(KeyUse.SIGNATURE)
				.algorithm(JWSAlgorithm.ES256);
			verification.add(builder.build());
			if (key.isPrivate()) {
				if (active != null) {
					throw invalid("only the active key can have its private part");
				}
				active = builder.d(key.getD()).build();
			}
		}
		if (active == null) {
			throw invalid("the active key needs its private part");
		}
		requireMatchingParts(active);
		return new SigningKeys(active, new JWKSet(verification));
	}

	/** A key that is lost when the application stops. */
	static SigningKeys temporary() {
		try {
			ECKey key = new ECKeyGenerator(Curve.P_256).keyIDFromThumbprint(true)
				.keyUse(KeyUse.SIGNATURE)
				.algorithm(JWSAlgorithm.ES256)
				.generate();
			return new SigningKeys(key, new JWKSet(key.toPublicJWK()));
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("The temporary signing key could not be created", ex);
		}
	}

	/** Otherwise the application would start and reject every token that it signs. */
	private static void requireMatchingParts(ECKey key) {
		boolean matches;
		try {
			JWSObject probe = new JWSObject(new JWSHeader(JWSAlgorithm.ES256), new Payload("probe"));
			probe.sign(new ECDSASigner(key));
			matches = probe.verify(new ECDSAVerifier(key.toPublicJWK()));
		}
		catch (JOSEException | RuntimeException ex) {
			matches = false;
		}
		if (!matches) {
			throw invalid("the private part of the active key does not match its public part");
		}
	}

	private static IllegalStateException invalid(String reason) {
		return new IllegalStateException("AUTH_SIGNING_KEYS is invalid: " + reason);
	}

	/** Records print their fields, and the active key contains its private part. */
	@Override
	public String toString() {
		return "SigningKeys[active=" + active.getKeyID() + "]";
	}

}
