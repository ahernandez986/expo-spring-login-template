package com.example.starter.auth.adapter;

import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;

/** Keeps a login in an HTTP session that only lives until Google sends the browser back. */
class PendingLoginRepository implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

	private static final String NAME = PendingLogin.class.getName();

	/** Every login starts with its own session, so nobody can prepare one for another person. */
	@Override
	public void saveAuthorizationRequest(OAuth2AuthorizationRequest login, HttpServletRequest request,
			HttpServletResponse response) {
		HttpSession previous = request.getSession(false);
		if (previous != null) {
			previous.invalidate();
		}
		request.getSession().setAttribute(NAME, login);
	}

	/** Null unless Google returns the state of the login that this browser started. */
	@Override
	public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		return session != null && session.getAttribute(NAME) instanceof OAuth2AuthorizationRequest login
				&& login.getState().equals(request.getParameter(OAuth2ParameterNames.STATE)) ? login : null;
	}

	/** Ends the session at once, whatever the result of the login is. */
	@Override
	public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
			HttpServletResponse response) {
		OAuth2AuthorizationRequest login = loadAuthorizationRequest(request);
		if (login != null) {
			request.getSession(false).invalidate();
			request.setAttribute(NAME, login.getAttribute(NAME));
		}
		return login;
	}

	static OAuth2AuthorizationRequest with(PendingLogin pending, OAuth2AuthorizationRequest login) {
		return OAuth2AuthorizationRequest.from(login).attributes(attributes -> attributes.put(NAME, pending)).build();
	}

	/** The login that this callback finishes. Empty if it was not recognized. */
	static Optional<PendingLogin> finished(HttpServletRequest request) {
		return Optional.ofNullable((PendingLogin) request.getAttribute(NAME));
	}

}
