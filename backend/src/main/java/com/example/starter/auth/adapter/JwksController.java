package com.example.starter.auth.adapter;

import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Publishes the keys that verify access tokens. */
@RestController
class JwksController {

	private final Map<String, Object> publicKeys;

	JwksController(SigningKeys keys) {
		this.publicKeys = keys.verification().toJSONObject(true);
	}

	@GetMapping(path = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
	Map<String, Object> jwks() {
		return publicKeys;
	}

}
