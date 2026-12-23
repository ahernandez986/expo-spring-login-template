package com.example.apiprobe;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Routes outside the contract that cause errors. Lives outside the application to avoid scanning. */
@RestController
public class ApiProbe implements HealthIndicator {

	public static final String PRIVATE_TEXT = "invented private text";

	public final AtomicBoolean down = new AtomicBoolean();

	public record Input(int number) {
	}

	@GetMapping("/probe/failure")
	void fail() {
		throw new IllegalStateException(PRIVATE_TEXT, new IllegalArgumentException(PRIVATE_TEXT));
	}

	@GetMapping("/probe/denied")
	void deny() {
		throw new AccessDeniedException(PRIVATE_TEXT);
	}

	@PostMapping("/probe/input")
	void read(@RequestBody Input input) {
	}

	@Override
	public Health health() {
		return (down.get() ? Health.down() : Health.up()).withDetail("text", PRIVATE_TEXT).build();
	}

}
