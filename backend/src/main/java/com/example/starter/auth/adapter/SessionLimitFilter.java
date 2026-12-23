package com.example.starter.auth.adapter;

import java.io.IOException;
import java.util.UUID;

import com.example.starter.auth.application.TooManyAttemptsException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/** Limits every route that needs an access token, also the ones that later tasks add. */
class SessionLimitFilter extends OncePerRequestFilter {

	private final AttemptLimits limits;

	SessionLimitFilter(AttemptLimits limits) {
		this.limits = limits;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken authentication) {
			try {
				limits.countRequest(UUID.fromString(authentication.getToken().getClaimAsString("sid")));
			}
			catch (TooManyAttemptsException ex) {
				// ProblemErrorController writes the body.
				response.setHeader(HttpHeaders.RETRY_AFTER, AttemptLimitsConfiguration.retryAfter(ex.retryAfter()));
				response.sendError(HttpStatus.TOO_MANY_REQUESTS.value());
				return;
			}
		}
		chain.doFilter(request, response);
	}

}
