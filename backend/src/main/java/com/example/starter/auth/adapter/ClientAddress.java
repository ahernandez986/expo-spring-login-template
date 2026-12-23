package com.example.starter.auth.adapter;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Who sends a request, only to count attempts. It is never stored nor logged, so its value is a
 * buffer, which does not print the address.
 */
class ClientAddress {

	/**
	 * Measured on Render: Cloudflare writes this header and rejects the requests that already have it.
	 * X-Forwarded-For keeps what the client sent at the beginning (docs/adr/0007).
	 */
	static final String HEADER = "CF-Connecting-IP";

	/** One IPv6 connection usually controls a whole /64. */
	private static final int IPV6_NETWORK_BYTES = 8;

	private final boolean behindRender;

	ClientAddress(boolean behindRender) {
		this.behindRender = behindRender;
	}

	/** Without a valid header everyone shares the address of the proxy, which is stricter. */
	ByteBuffer of(HttpServletRequest request) {
		return Optional.ofNullable(behindRender ? request.getHeader(HEADER) : null)
			.flatMap(ClientAddress::parse)
			.or(() -> parse(request.getRemoteAddr()))
			.orElseGet(() -> ByteBuffer.allocate(0));
	}

	/** Never asks the DNS, even if the value is a name. */
	private static Optional<ByteBuffer> parse(String value) {
		try {
			InetAddress address = InetAddress.ofLiteral(value.strip());
			byte[] bytes = address.getAddress();
			return Optional
				.of(ByteBuffer.wrap(bytes, 0, address instanceof Inet6Address ? IPV6_NETWORK_BYTES : bytes.length));
		}
		catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

}
