package com.example.starter.auth.adapter;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DurationUnit;

/**
 * The numbers of the attempt limits, from application.yml (docs/adr/0007-limites-en-memoria.md).
 * A missing or wrong one stops the start, because the application would otherwise run without that limit.
 */
@ConfigurationProperties(prefix = "auth.limits", ignoreUnknownFields = false)
record AttemptLimitSettings(Map<PublicRoute, RouteLimit> routes, SessionLimits sessions) {

	AttemptLimitSettings {
		for (PublicRoute route : PublicRoute.values()) {
			require(routes != null && routes.get(route) != null, "routes needs " + route);
		}
		require(sessions != null, "sessions is missing");
		routes = Map.copyOf(routes);
	}

	/** Attempts during a period on a route that needs no access token. */
	record RouteLimit(int perAddress, int global, @DurationUnit(ChronoUnit.MINUTES) Duration period) {

		RouteLimit {
			requirePeriod(period);
			require(perAddress >= 1, "per-address must be at least 1");
			require(global >= perAddress, "global cannot be lower than per-address");
		}

	}

	/** Attempts of one session: renewing it, asking to reauthenticate, and any request with its token. */
	record SessionLimits(SessionLimit refresh, SessionLimit reauthentication, SessionLimit requests) {

		SessionLimits {
			require(refresh != null && reauthentication != null && requests != null,
					"sessions needs refresh, reauthentication and requests");
		}

	}

	record SessionLimit(int attempts, @DurationUnit(ChronoUnit.MINUTES) Duration period) {

		SessionLimit {
			requirePeriod(period);
			require(attempts >= 1, "attempts must be at least 1");
		}

	}

	/**
	 * Without a unit Spring would read milliseconds, which leaves almost no limit, so here it reads
	 * minutes. The maximum catches the seconds that someone wrote without their unit.
	 */
	private static void requirePeriod(Duration period) {
		require(period != null && period.compareTo(Duration.ofMinutes(1)) >= 0 && period.compareTo(Duration.ofDays(1)) <= 0,
				"every period must be between one minute and one day, such as 10m");
	}

	private static void require(boolean valid, String reason) {
		if (!valid) {
			throw new IllegalStateException("auth.limits is invalid: " + reason);
		}
	}

}
