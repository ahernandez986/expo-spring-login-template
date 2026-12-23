package com.example.starter.auth.adapter;

import java.net.URI;
import java.time.Duration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;

/** Sends the browser to Google, for a login or a reauthentication. GoogleLoginConfiguration receives it. */
@Component
class GoogleRedirect {

	/** Only a new deployment turns the login on. */
	private static final Duration RETRY_AFTER = Duration.ofHours(1);

	private final PendingLoginRepository pendingLogins;

	private final DefaultOAuth2AuthorizationRequestResolver requests;

	GoogleRedirect(GoogleLogin google, PendingLoginRepository pendingLogins) {
		this.pendingLogins = pendingLogins;
		this.requests = google.enabled() ? requests(google) : null;
	}

	/** Answers 503 if the login is turned off. */
	void requireEnabled() {
		if (requests == null) {
			ErrorResponseException unavailable = new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE);
			unavailable.getHeaders().set(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER.toSeconds()));
			throw unavailable;
		}
	}

	/** A new request to Google, with its own state, nonce and PKCE verifier. */
	OAuth2AuthorizationRequest prepare(HttpServletRequest request) {
		return requests.resolve(request, GoogleLogin.REGISTRATION_ID);
	}

	ResponseEntity<Void> send(OAuth2AuthorizationRequest prepared, PendingLogin pending, HttpServletRequest request,
			HttpServletResponse response) {
		OAuth2AuthorizationRequest login = PendingLoginRepository.with(pending, prepared);
		pendingLogins.saveAuthorizationRequest(login, request, response);
		return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(login.getAuthorizationRequestUri())).build();
	}

	private static DefaultOAuth2AuthorizationRequestResolver requests(GoogleLogin google) {
		var resolver = new DefaultOAuth2AuthorizationRequestResolver(
				new InMemoryClientRegistrationRepository(google.client()));
		// Google would otherwise choose the only open account without asking.
		resolver.setAuthorizationRequestCustomizer(
				login -> login.additionalParameters(parameters -> parameters.put("prompt", "select_account")));
		return resolver;
	}

}
