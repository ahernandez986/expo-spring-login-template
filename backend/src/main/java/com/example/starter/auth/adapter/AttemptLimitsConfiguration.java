package com.example.starter.auth.adapter;

import java.time.Duration;

import com.example.starter.auth.application.TooManyAttemptsException;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AttemptLimitSettings.class)
class AttemptLimitsConfiguration {

	/** Apart from the clock of the module, because tests move that one backwards. */
	@Bean
	Ticker attemptLimitsTicker() {
		return Ticker.systemTicker();
	}

	@Bean
	AttemptLimits attemptLimits(AttemptLimitSettings settings, @Value("${auth.behind-render}") boolean behindRender,
			Ticker ticker) {
		return new AttemptLimits(settings, new ClientAddress(behindRender), ticker);
	}

	/** Rounded up, because an attempt made earlier would fail again. */
	static String retryAfter(Duration wait) {
		return String.valueOf(Math.max(1, wait.plusSeconds(1).minusNanos(1).toSeconds()));
	}

	@RestControllerAdvice
	static class Rejections {

		@ExceptionHandler
		ErrorResponseException tooManyAttempts(TooManyAttemptsException ex) {
			ErrorResponseException rejection = new ErrorResponseException(HttpStatus.TOO_MANY_REQUESTS);
			rejection.getHeaders().set(HttpHeaders.RETRY_AFTER, retryAfter(ex.retryAfter()));
			return rejection;
		}

	}

}
