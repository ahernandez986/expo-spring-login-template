package com.example.starter.auth.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientAddressTests {

	private static final String PROXY = "127.0.0.1";

	private final ClientAddress render = new ClientAddress(true);

	private final ClientAddress elsewhere = new ClientAddress(false);

	@ParameterizedTest
	@CsvSource({ "192.0.2.1, 192.0.2.1, true", //
			"192.0.2.1, 192.0.2.2, false", //
			"192.0.2.1, ::ffff:192.0.2.1, true", //
			"2001:db8:0:1::1, 2001:db8:0:1:ffff:ffff:ffff:ffff, true", //
			"2001:db8:0:1::1, 2001:db8:0:2::1, false" })
	void anIpv6NetworkCountsAsOneClient(String one, String other, boolean same) {
		assertThat(render.of(request(PROXY, one)).equals(render.of(request(PROXY, other)))).isEqualTo(same);
	}

	/** A name must not be looked up, because the question would leave the server. */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", "invented", "client.example", "192.0.2.1, 192.0.2.2", "192.0.2.1:80", "1.2.3.4.5" })
	void withoutAValidHeaderTheConnectionCounts(String header) {
		assertThat(render.of(request("192.0.2.9", header))).isEqualTo(elsewhere.of(request("192.0.2.9", null)));
	}

	@Test
	void outsideRenderTheHeaderIsIgnored() {
		assertThat(elsewhere.of(request("192.0.2.9", "192.0.2.1"))).isEqualTo(elsewhere.of(request("192.0.2.9", null)))
			.isNotEqualTo(elsewhere.of(request("192.0.2.1", null)));
	}

	@Test
	void anUnknownConnectionStillCounts() {
		assertThat(render.of(request("unknown", null))).isEqualTo(ByteBuffer.allocate(0));
	}

	@Test
	void theValueDoesNotPrintTheAddress() {
		assertThat(render.of(request(PROXY, "192.0.2.123")).toString()).doesNotContain("192", "123");
	}

	private static MockHttpServletRequest request(String connection, String header) {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr(connection);
		if (header != null) {
			request.addHeader(ClientAddress.HEADER, header);
		}
		// Written by the client.
		request.addHeader("X-Forwarded-For", "203.0.113.1");
		request.addHeader("True-Client-IP", "203.0.113.1");
		return request;
	}

}
