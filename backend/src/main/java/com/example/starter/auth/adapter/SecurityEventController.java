package com.example.starter.auth.adapter;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.starter.auth.application.SecurityEvents.SecurityEventEntry;
import com.example.starter.auth.application.UserSecurityEvents;
import com.example.starter.auth.domain.SecurityEventType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SecurityEventController {

	private final UserSecurityEvents events;

	SecurityEventController(UserSecurityEvents events) {
		this.events = events;
	}

	record SecurityEventItem(UUID id, SecurityEventType type, String deviceName, Instant occurredAt) {

		static SecurityEventItem of(SecurityEventEntry event) {
			return new SecurityEventItem(event.id(), event.type(), event.device().value(), event.occurredAt());
		}

	}

	record SecurityEventList(List<SecurityEventItem> events) {
	}

	/** The user always comes from the access token, never from the request. */
	@GetMapping("/api/v1/security-events")
	SecurityEventList list(@AuthenticationPrincipal Jwt token) {
		return new SecurityEventList(events.list(SessionController.userId(token), SessionController.sessionId(token))
			.stream()
			.map(SecurityEventItem::of)
			.toList());
	}

}
