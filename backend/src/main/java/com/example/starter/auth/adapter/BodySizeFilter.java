package com.example.starter.auth.adapter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Rejects large bodies on the routes that anyone can reach, where they could fill the memory, and on
 * those that only need a small one. It counts the bytes that arrive, because Content-Length can be
 * missing or false.
 */
class BodySizeFilter extends OncePerRequestFilter {

	static final int MAX_BYTES = 4096;

	private final RequestMatcher routes;

	BodySizeFilter(RequestMatcher routes) {
		this.routes = routes;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !routes.matches(request);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		// Already too large by its own account, so there is nothing to wait for.
		if (request.getContentLengthLong() > MAX_BYTES) {
			response.sendError(HttpStatus.CONTENT_TOO_LARGE.value());
			return;
		}
		byte[] body;
		try {
			body = request.getInputStream().readNBytes(MAX_BYTES + 1);
		}
		catch (IOException ex) {
			// Cut or badly formed: a mistake of the client. Tomcat may have already answered it.
			if (!response.isCommitted()) {
				response.sendError(HttpStatus.BAD_REQUEST.value());
			}
			return;
		}
		if (body.length > MAX_BYTES) {
			response.sendError(HttpStatus.CONTENT_TOO_LARGE.value());
			return;
		}
		chain.doFilter(new ReadRequest(request, body), response);
	}

	/** The same request, whose body was already read. */
	private static class ReadRequest extends HttpServletRequestWrapper {

		private final ServletInputStream body;

		ReadRequest(HttpServletRequest request, byte[] body) {
			super(request);
			this.body = new ReadBody(body);
		}

		@Override
		public ServletInputStream getInputStream() {
			return body;
		}

		@Override
		public BufferedReader getReader() {
			String encoding = getCharacterEncoding();
			return new BufferedReader(new InputStreamReader(body,
					encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding)));
		}

	}

	private static class ReadBody extends ServletInputStream {

		private final ByteArrayInputStream bytes;

		ReadBody(byte[] body) {
			this.bytes = new ByteArrayInputStream(body);
		}

		@Override
		public int read() {
			return bytes.read();
		}

		@Override
		public int read(byte[] target, int offset, int length) {
			return bytes.read(target, offset, length);
		}

		@Override
		public boolean isFinished() {
			return bytes.available() == 0;
		}

		@Override
		public boolean isReady() {
			return true;
		}

		@Override
		public void setReadListener(ReadListener listener) {
			throw new UnsupportedOperationException();
		}

	}

}
