package com.example.starter.auth.adapter;

import com.example.starter.auth.application.PrivacyNotice;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public, because people read the notice before they sign in. It never uses the database. */
@RestController
class PrivacyNoticeController {

	static final String PATH = "/api/v1/privacy-notice";

	private final CurrentNotice current;

	PrivacyNoticeController(PrivacyNotice notice) {
		this.current = new CurrentNotice(notice.version(), notice.content());
	}

	record CurrentNotice(String version, String content) {
	}

	@GetMapping(PATH)
	CurrentNotice current() {
		return current;
	}

}
