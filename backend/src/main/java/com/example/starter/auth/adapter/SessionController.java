package com.example.starter.auth.adapter;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.starter.auth.application.SessionClosedException;
import com.example.starter.auth.application.SessionStore.OpenSession;
import com.example.starter.auth.application.UserSessions;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** The user and the current session always come from the access token, never from the request. */
@RestController
class SessionController {

	private final UserSessions userSessions;

	SessionController(UserSessions userSessions) {
		this.userSessions = userSessions;
	}

	record Session(UUID id, String deviceName, Instant startedAt, Instant lastUsedAt, boolean current) {

		static Session of(OpenSession session, UUID current) {
			return new Session(session.id(), session.device().value(), session.startedAt(), session.lastUsedAt(),
					session.id().equals(current));
		}

	}

	record SessionList(List<Session> sessions) {
	}

	@PostMapping("/api/v1/auth/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void logout(@AuthenticationPrincipal Jwt token) {
		userSessions.signOut(userId(token), sessionId(token));
	}

	@GetMapping("/api/v1/sessions")
	SessionList list(@AuthenticationPrincipal Jwt token) {
		UUID current = sessionId(token);
		return new SessionList(userSessions.list(userId(token), current)
			.stream()
			.map(session -> Session.of(session, current))
			.toList());
	}

	/** A session of another user gets the same answer as one that does not exist. */
	@DeleteMapping("/api/v1/sessions/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void revoke(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
		if (!userSessions.close(userId(token), sessionId(token), id)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
	}

	@PostMapping("/api/v1/sessions/revoke-others")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void revokeOthers(@AuthenticationPrincipal Jwt token) {
		userSessions.closeOthers(userId(token), sessionId(token));
	}

	/** For every controller that checks the current session. */
	@RestControllerAdvice
	static class ClosedSessions {

		@ExceptionHandler
		ErrorResponseException closed(SessionClosedException ex) {
			return SecurityConfiguration.unauthorized();
		}

	}

	static UUID userId(Jwt token) {
		return UUID.fromString(token.getSubject());
	}

	static UUID sessionId(Jwt token) {
		return UUID.fromString(token.getClaimAsString("sid"));
	}

}
