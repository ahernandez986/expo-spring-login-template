package com.example.starter.auth.adapter;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Hides the messages of unexpected exceptions before Tomcat logs them, because they can contain
 * personal data. The log keeps their types and stack traces.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class ExceptionMessageFilter extends OncePerRequestFilter {

	private static final int MAX_CAUSES = 10;

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		try {
			chain.doFilter(request, response);
		}
		catch (Exception | Error ex) {
			throw withoutMessage(ex, MAX_CAUSES);
		}
	}

	private static HiddenMessageException withoutMessage(Throwable original, int causesLeft) {
		Throwable cause = original.getCause();
		HiddenMessageException copy = new HiddenMessageException(original.getClass().getName(),
				cause == null || causesLeft == 0 ? null : withoutMessage(cause, causesLeft - 1));
		copy.setStackTrace(original.getStackTrace());
		return copy;
	}

	private static class HiddenMessageException extends RuntimeException {

		HiddenMessageException(String originalType, Throwable cause) {
			super(originalType, cause);
		}

	}

}
