package com.example.starter.auth.adapter;

import java.io.IOException;

import com.example.starter.auth.adapter.RejectionLog.Rejection;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Looks at the answer, outside every other filter, so no rejection is missed whoever decides it. The
 * path only chooses among the known kinds, and is never written.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RejectionLogFilter extends OncePerRequestFilter {

	private final RejectionLog log;

	RejectionLogFilter(RejectionLog log) {
		this.log = log;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		chain.doFilter(request, response);
		Rejection rejection = rejection(HttpStatus.resolve(response.getStatus()), request.getRequestURI());
		if (rejection != null) {
			log.count(rejection);
		}
	}

	/** Null if the answer rejects nobody. */
	private static Rejection rejection(HttpStatus status, String path) {
		return switch (status) {
			case TOO_MANY_REQUESTS -> Rejection.TOO_MANY_ATTEMPTS;
			case FORBIDDEN -> Rejection.FORBIDDEN;
			case UNAUTHORIZED -> RefreshController.PATH.equals(path) ? Rejection.REFRESH : Rejection.UNAUTHENTICATED;
			case BAD_REQUEST -> switch (path) {
				case LoginExchangeController.PATH, GoogleLogin.CALLBACK_PATH -> Rejection.LOGIN;
				case RefreshController.PATH -> Rejection.REFRESH;
				case ReauthenticationController.START_PATH, ReauthenticationController.EXCHANGE_PATH ->
					Rejection.REAUTHENTICATION;
				default -> null;
			};
			case null, default -> null;
		};
	}

}
