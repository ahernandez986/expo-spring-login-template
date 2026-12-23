package com.example.starter.auth.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.starter.auth.application.RecentRevocations;
import com.example.starter.auth.domain.AccessTokenClaims;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.PlainObject;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jose.util.JSONObjectUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;

class AccessTokenTests {

	private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");

	private static final TokenIdentity IDENTITY = new TokenIdentity("starter", "starter-api");

	private static final UUID USER = UUID.randomUUID();

	private static final UUID SESSION = UUID.randomUUID();

	private final SigningKeys keys = SigningKeys.temporary();

	private final Map<String, Object> claims = claims(false);

	@Test
	void aUserTokenHasOnlyTheExpectedClaims() throws Exception {
		String token = new JwtAccessTokenSigner(keys, IDENTITY)
			.sign(AccessTokenClaims.forUser(USER, SESSION, "invented-1", NOW.plusSeconds(86_400), NOW));

		JWSObject parsed = JWSObject.parse(token);
		assertThat(parsed.getHeader().toJSONObject()).containsOnly(Map.entry("alg", "ES256"),
				Map.entry("kid", keys.active().getKeyID()));
		assertThat(parsed.getPayload().toJSONObject()).isEqualTo(Map.of("iss", "starter", "aud",
				"starter-api", "sub", USER.toString(), "sid", SESSION.toString(), "pv", "invented-1", "demo",
				false, "iat", NOW.getEpochSecond(), "nbf", NOW.getEpochSecond(), "exp", NOW.getEpochSecond() + 900));
		assertThat(decode(token, 0).getSubject()).isEqualTo(USER.toString());
	}

	@Test
	void aTokenWithoutAcceptedNoticeOmitsItsVersion() {
		String token = new JwtAccessTokenSigner(keys, IDENTITY).sign(AccessTokenClaims.forUser(USER, SESSION, null, NOW.plusSeconds(86_400), NOW));

		assertThat(decode(token, 0).getClaims()).doesNotContainKey("pv").containsEntry("demo", false);
	}

	/** The demo ends in 60 seconds. */
	@ParameterizedTest
	@CsvSource({ "0, true", "59, true", "60, false", "61, false", "-1, false" })
	void aDemoTokenHasNoTolerance(long seconds, boolean valid) {
		String token = new JwtAccessTokenSigner(keys, IDENTITY)
			.sign(AccessTokenClaims.forDemo(USER, SESSION, NOW.plusSeconds(60), NOW));

		assertThat(accepts(token, seconds)).isEqualTo(valid);
	}

	/** The token lasts 900 seconds. */
	@ParameterizedTest
	@CsvSource({ "-31, false", "-30, true", "899, true", "929, true", "930, false" })
	void aUserTokenHasThirtySecondsOfTolerance(long seconds, boolean valid) {
		String token = new JwtAccessTokenSigner(keys, IDENTITY)
			.sign(AccessTokenClaims.forUser(USER, SESSION, "invented-1", NOW.plusSeconds(86_400), NOW));

		assertThat(accepts(token, seconds)).isEqualTo(valid);
	}

	@Test
	void theTokenOfTheOtherTestsIsValid() throws Exception {
		assertThat(accepts(es256(claims))).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "iss", "aud", "exp", "nbf", "sub", "sid", "demo" })
	void everyClaimIsRequired(String claim) throws Exception {
		claims.remove(claim);

		assertThat(accepts(es256(claims))).isFalse();
	}

	@ParameterizedTest
	@CsvSource({ "iss, other", "iss, ''", "aud, other", "exp, text", "nbf, text", "sub, 1234567890", "sub, 1-1-1-1-1",
			"sid, other", "demo, true" })
	void wrongClaimsAreRejected(String claim, String value) throws Exception {
		claims.put(claim, value);

		assertThat(accepts(es256(claims))).isFalse();
	}

	@Test
	void anUnsignedTokenIsRejected() {
		assertThat(accepts(new PlainObject(new Payload(claims)).serialize())).isFalse();
		assertThat(accepts(new PlainObject(new PlainHeader.Builder().customParam("kid", keys.active().getKeyID()).build(),
				new Payload(claims))
			.serialize())).isFalse();
	}

	@Test
	void aSignatureMadeWithThePublicKeyAsSecretIsRejected() throws Exception {
		for (byte[] secret : List.of(keys.active().toECPublicKey().getEncoded(),
				keys.verification().toString().getBytes(StandardCharsets.UTF_8))) {
			assertThat(accepts(sign(header(JWSAlgorithm.HS256), new MACSigner(secret)))).isFalse();
		}
	}

	/** The keys are trusted here, so only the list of algorithms can reject these tokens. */
	@Test
	void otherAlgorithmsAreRejectedEvenWithATrustedKey() throws Exception {
		RSAKey rsa = new RSAKeyGenerator(2048).keyID("rsa").generate();
		ECKey p384 = new ECKeyGenerator(Curve.P_384).keyID("p384").generate();
		SigningKeys trusted = new SigningKeys(keys.active(),
				new JWKSet(List.of(keys.active().toPublicJWK(), rsa.toPublicJWK(), p384.toPublicJWK())));

		assertThat(accepts(trusted, es256(claims), 0)).isTrue();
		assertThat(accepts(trusted, sign(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("rsa").build(),
				new RSASSASigner(rsa)), 0))
			.isFalse();
		assertThat(accepts(trusted, sign(new JWSHeader.Builder(JWSAlgorithm.ES384).keyID("p384").build(),
				new ECDSASigner(p384)), 0))
			.isFalse();
	}

	@Test
	void alteredTokensAreRejected() throws Exception {
		String[] parts = es256(claims).split("\\.");
		Map<String, Object> altered = claims(false);
		altered.put("sub", UUID.randomUUID().toString());
		byte[] signature = new Base64URL(parts[2]).decode();
		signature[10] ^= 1;

		assertThat(accepts(parts[0] + "." + Base64URL.encode(JSONObjectUtils.toJSONString(altered)) + "." + parts[2]))
			.isFalse();
		assertThat(accepts(parts[0] + "." + parts[1] + "." + Base64URL.encode(signature))).isFalse();
		assertThat(accepts(parts[0] + "." + parts[1] + ".")).isFalse();
		assertThat(accepts(parts[0] + "." + parts[1] + "." + Base64URL.encode(new byte[64]))).isFalse();
	}

	@Test
	void unknownKeysAreRejected() throws Exception {
		ECKey other = SigningKeys.temporary().active();
		JWSSigner signer = new ECDSASigner(other);

		assertThat(accepts(sign(header(JWSAlgorithm.ES256), signer))).as("known kid, other key").isFalse();
		assertThat(accepts(sign(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(other.getKeyID()).build(), signer)))
			.as("unknown kid")
			.isFalse();
		assertThat(accepts(sign(
				new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(other.getKeyID()).jwk(other.toPublicJWK()).build(),
				signer)))
			.as("key inside the token")
			.isFalse();
	}

	@Test
	void aTokenWithoutKidIsRejectedEvenIfItsSignatureIsValid() throws Exception {
		assertThat(accepts(sign(new JWSHeader.Builder(JWSAlgorithm.ES256).type(JOSEObjectType.JWT).build(),
				new ECDSASigner(keys.active()))))
			.isFalse();
	}

	@Test
	void afterANormalRotationEarlierTokensWorkUntilTheyExpire() {
		String earlier = new JwtAccessTokenSigner(keys, IDENTITY)
			.sign(AccessTokenClaims.forUser(USER, SESSION, "invented-1", NOW.plusSeconds(86_400), NOW));
		ECKey next = SigningKeys.temporary().active();
		SigningKeys rotated = SigningKeys
			.parse(new JWKSet(List.of(next, keys.active().toPublicJWK())).toString(false));
		String later = new JwtAccessTokenSigner(rotated, IDENTITY)
			.sign(AccessTokenClaims.forUser(USER, SESSION, "invented-1", NOW.plusSeconds(86_400), NOW));

		assertThat(accepts(rotated, earlier, 899)).isTrue();
		assertThat(accepts(rotated, earlier, 930)).isFalse();
		assertThat(accepts(rotated, later, 0)).isTrue();
		assertThat(decode(rotated, later, 0).getHeaders()).containsEntry("kid", next.getKeyID());
	}

	@Test
	void afterAnEmergencyRotationEarlierTokensStopWorking() {
		String earlier = new JwtAccessTokenSigner(keys, IDENTITY)
			.sign(AccessTokenClaims.forUser(USER, SESSION, "invented-1", NOW.plusSeconds(86_400), NOW));

		assertThat(accepts(SigningKeys.temporary(), earlier, 0)).isFalse();
	}

	/** Revoked in the same second in which the token was issued, the worst case for the list. */
	@Test
	void aRevokedSessionOrUserIsRejectedAlsoDuringTheTolerance() {
		FakeGoogle.MovableClock clock = new FakeGoogle.MovableClock();
		String token = new JwtAccessTokenSigner(keys, IDENTITY)
			.sign(AccessTokenClaims.forUser(USER, SESSION, "invented-1", NOW.plusSeconds(86_400), NOW));
		for (UUID revoked : List.of(SESSION, USER, UUID.randomUUID())) {
			RecentRevocations revocations = new RecentRevocations(clock);
			clock.stopAt(NOW);
			revocations.add(revoked);
			var decoder = AccessTokenConfiguration.decoder(keys, IDENTITY, clock, revocations);

			for (long seconds : List.of(0L, 899L, 929L)) {
				clock.stopAt(NOW.plusSeconds(seconds));
				if (revoked.equals(SESSION) || revoked.equals(USER)) {
					assertThatExceptionOfType(BadJwtException.class).isThrownBy(() -> decoder.decode(token));
				}
				else {
					assertThat(decoder.decode(token)).isNotNull();
				}
			}
		}
	}

	private static Map<String, Object> claims(boolean demo) {
		return new java.util.HashMap<>(Map.of("iss", "starter", "aud", "starter-api", "sub",
				USER.toString(), "sid", SESSION.toString(), "demo", demo, "iat", NOW.getEpochSecond(), "nbf",
				NOW.getEpochSecond(), "exp", NOW.getEpochSecond() + 900));
	}

	private JWSHeader header(JWSAlgorithm algorithm) {
		return new JWSHeader.Builder(algorithm).keyID(keys.active().getKeyID()).build();
	}

	private String es256(Map<String, Object> payload) throws Exception {
		JWSObject token = new JWSObject(header(JWSAlgorithm.ES256), new Payload(payload));
		token.sign(new ECDSASigner(keys.active()));
		return token.serialize();
	}

	private String sign(JWSHeader header, JWSSigner signer) throws Exception {
		JWSObject token = new JWSObject(header, new Payload(claims));
		token.sign(signer);
		return token.serialize();
	}

	private boolean accepts(String token) {
		return accepts(token, 0);
	}

	private boolean accepts(String token, long seconds) {
		return accepts(keys, token, seconds);
	}

	private static boolean accepts(SigningKeys keys, String token, long seconds) {
		try {
			decode(keys, token, seconds);
			return true;
		}
		catch (BadJwtException ex) {
			// Any other exception would answer 500 instead of 401.
			return false;
		}
	}

	private Jwt decode(String token, long seconds) {
		return decode(keys, token, seconds);
	}

	private static Jwt decode(SigningKeys keys, String token, long seconds) {
		Clock clock = Clock.fixed(NOW.plusSeconds(seconds), ZoneOffset.UTC);
		return AccessTokenConfiguration.decoder(keys, IDENTITY, clock, new RecentRevocations(clock)).decode(token);
	}

	@Test
	void rejectionsDoNotRepeatTheToken() throws Exception {
		claims.put("iss", "invented private text");
		String token = es256(claims);

		assertThatExceptionOfType(BadJwtException.class).isThrownBy(() -> decode(token, 0))
			.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("invented private text", token));
	}

}
