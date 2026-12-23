package com.example.starter.auth.adapter;

import java.util.List;

import com.example.starter.auth.application.AccessTokenSigner;
import com.example.starter.auth.domain.AccessTokenClaims;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

class JwtAccessTokenSigner implements AccessTokenSigner {

	private final TokenIdentity identity;

	private final JwtEncoder encoder;

	private final JwsHeader header;

	JwtAccessTokenSigner(SigningKeys keys, TokenIdentity identity) {
		this.identity = identity;
		this.encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(keys.active())));
		this.header = JwsHeader.with(SignatureAlgorithm.ES256).keyId(keys.active().getKeyID()).build();
	}

	@Override
	public String sign(AccessTokenClaims claims) {
		JwtClaimsSet.Builder set = JwtClaimsSet.builder()
			.issuer(identity.issuer())
			.audience(List.of(identity.audience()))
			.subject(claims.userId().toString())
			.claim("sid", claims.sessionId().toString())
			.claim("demo", claims.demo())
			.issuedAt(claims.issuedAt())
			.notBefore(claims.issuedAt())
			.expiresAt(claims.expiresAt());
		if (claims.privacyNoticeVersion() != null) {
			set.claim("pv", claims.privacyNoticeVersion());
		}
		return encoder.encode(JwtEncoderParameters.from(header, set.build())).getTokenValue();
	}

}
