package com.example.starter.auth.adapter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.example.starter.auth.application.RecentRevocations;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Requires every claim, because the validators of Spring Security accept a token without some of
 * them, and the key selector accepts one without a kid. The signature is already verified here. It
 * also rejects the tokens of sessions and users revoked a short time ago.
 */
class AccessTokenValidator implements OAuth2TokenValidator<Jwt> {

	private static final Duration CLOCK_TOLERANCE = Duration.ofSeconds(30);

	private static final OAuth2TokenValidatorResult INVALID = OAuth2TokenValidatorResult
		.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN));

	private final TokenIdentity identity;

	private final Clock clock;

	private final RecentRevocations revocations;

	AccessTokenValidator(TokenIdentity identity, Clock clock, RecentRevocations revocations) {
		this.identity = identity;
		this.clock = clock;
		this.revocations = revocations;
	}

	@Override
	public OAuth2TokenValidatorResult validate(Jwt jwt) {
		boolean valid = jwt.getHeaders().get("kid") != null
				&& identity.issuer().equals(jwt.getClaimAsString("iss"))
				&& jwt.getAudience() != null && jwt.getAudience().contains(identity.audience())
				&& isUuid(jwt.getSubject()) && isUuid(jwt.getClaimAsString("sid"))
				&& jwt.getClaims().get("demo") instanceof Boolean demo
				// The demo ends exactly on time.
				&& isCurrent(jwt, demo ? Duration.ZERO : CLOCK_TOLERANCE)
				&& !revocations.include(UUID.fromString(jwt.getClaimAsString("sid")))
				&& !revocations.include(UUID.fromString(jwt.getSubject()));
		return valid ? OAuth2TokenValidatorResult.success() : INVALID;
	}

	private boolean isCurrent(Jwt jwt, Duration tolerance) {
		Instant now = clock.instant();
		return jwt.getExpiresAt() != null && now.isBefore(jwt.getExpiresAt().plus(tolerance))
				&& jwt.getNotBefore() != null && !now.plus(tolerance).isBefore(jwt.getNotBefore());
	}

	private static boolean isUuid(String value) {
		try {
			return value != null && UUID.fromString(value).toString().equals(value);
		}
		catch (IllegalArgumentException ex) {
			return false;
		}
	}

}
