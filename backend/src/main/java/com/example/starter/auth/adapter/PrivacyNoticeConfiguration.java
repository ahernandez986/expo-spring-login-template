package com.example.starter.auth.adapter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.example.starter.auth.application.PrivacyNotice;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

@Configuration(proxyBeanMethods = false)
class PrivacyNoticeConfiguration {

	/** A copy of docs/aviso-de-privacidad.md, because the Docker build only sees backend/. */
	static final String FILE = "privacy-notice.md";

	@Bean
	PrivacyNotice privacyNotice(@Value("${auth.privacy-contact-email}") String contactEmail, GoogleLogin google)
			throws IOException {
		return PrivacyNotice.parse(new ClassPathResource(FILE).getContentAsString(StandardCharsets.UTF_8), contactEmail,
				google.enabled());
	}

}
