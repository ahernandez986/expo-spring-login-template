package com.example.starter.auth.adapter;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/** Tells the purge that someone is using the application. */
class PurgeFilter extends OncePerRequestFilter {

	private final BackgroundPurge purge;

	PurgeFilter(BackgroundPurge purge) {
		this.purge = purge;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken) {
			purge.authenticatedRequest();
		}
		chain.doFilter(request, response);
	}

}
