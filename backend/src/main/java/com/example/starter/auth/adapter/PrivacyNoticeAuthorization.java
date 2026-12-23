package com.example.starter.auth.adapter;

import java.net.URI;
import java.util.function.Supplier;

import com.example.starter.auth.application.PrivacyNotice;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * Requires a token whose user accepted the current notice, without asking the database. Only a demo
 * is exempt, never a token without a version (docs/adr/0004-emision-propia-de-tokens.md).
 */
class PrivacyNoticeAuthorization implements AuthorizationManager<RequestAuthorizationContext> {

	static final URI PROBLEM_TYPE = URI.create("/problems/privacy-notice-outdated");

	/** Tells this rejection apart from any other, because the app must show the notice. */
	static final AuthorizationDecision OUTDATED = new AuthorizationDecision(false);

	private static final AuthorizationDecision GRANTED = new AuthorizationDecision(true);

	private static final AuthorizationDecision NOT_AUTHENTICATED = new AuthorizationDecision(false);

	private final PrivacyNotice notice;

	PrivacyNoticeAuthorization(PrivacyNotice notice) {
		this.notice = notice;
	}

	@Override
	public AuthorizationResult authorize(Supplier<? extends Authentication> authentication,
			RequestAuthorizationContext context) {
		if (!(authentication.get() instanceof JwtAuthenticationToken authenticated)) {
			return NOT_AUTHENTICATED;
		}
		Jwt token = authenticated.getToken();
		return isDemo(token) || notice.isCurrent(token.getClaimAsString("pv")) ? GRANTED : OUTDATED;
	}

	static boolean isDemo(Jwt token) {
		return Boolean.TRUE.equals(token.getClaimAsBoolean("demo"));
	}

}
