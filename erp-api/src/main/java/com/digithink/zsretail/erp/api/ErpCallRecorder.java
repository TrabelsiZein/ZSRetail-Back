package com.digithink.zsretail.erp.api;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Locale;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.StreamUtils;

/**
 * 3.6.0: the interceptor every connector puts on the RestTemplates it calls its ERP with. Inside an
 * {@link ErpCallTrace} it records each call (method, url, HTTP status, duration, the bodies as text) and gives the
 * caller the answer unchanged (its body read once and kept); outside a trace it only passes the call on. A body longer
 * than {@link #MAX_BODY_CHARS} is cut, the full length noted; a body that is not text (a PDF, an image) is described by
 * its size and type.
 */
public class ErpCallRecorder implements ClientHttpRequestInterceptor {

	/** The longest body kept in the log, in characters. */
	public static final int MAX_BODY_CHARS = 65_536;

	@Override
	public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
			throws IOException {
		if (!ErpCallTrace.active()) {
			return execution.execute(request, body);
		}
		LocalDateTime startedAt = LocalDateTime.now();
		long start = System.nanoTime();
		String method = request.getMethodValue();
		String url = String.valueOf(request.getURI());
		String requestText = body == null || body.length == 0 ? null
				: text(body, request.getHeaders().getContentType());
		try {
			ClientHttpResponse response = execution.execute(request, body);
			int status = response.getRawStatusCode();
			byte[] answer = read(response);
			ErpCallTrace.record(new ErpHttpCall(method, url, status, startedAt, millisSince(start), requestText,
					answer.length == 0 ? null : text(answer, response.getHeaders().getContentType()), null));
			return new KeptResponse(response, answer);
		} catch (IOException | RuntimeException e) {
			ErpCallTrace.record(new ErpHttpCall(method, url, null, startedAt, millisSince(start), requestText, null,
					e.getClass().getSimpleName() + ": " + e.getMessage()));
			throw e;
		}
	}

	/** The body as text, cut at {@link #MAX_BODY_CHARS}; a body that is not text: its size and type. */
	static String text(byte[] bytes, MediaType type) {
		if (type != null && !isText(type)) {
			return "<" + bytes.length + " bytes, " + type + ">";
		}
		Charset charset = type != null && type.getCharset() != null ? type.getCharset() : StandardCharsets.UTF_8;
		String text = new String(bytes, charset);
		if (text.length() <= MAX_BODY_CHARS) {
			return text;
		}
		return text.substring(0, MAX_BODY_CHARS) + "… [cut: " + text.length() + " characters in all]";
	}

	private static boolean isText(MediaType type) {
		String subtype = type.getSubtype().toLowerCase(Locale.ROOT);
		return "text".equalsIgnoreCase(type.getType()) || subtype.contains("json") || subtype.contains("xml")
				|| subtype.contains("x-www-form-urlencoded");
	}

	/** The whole body; none when the answer has none to give (an error stream the client does not open). */
	private static byte[] read(ClientHttpResponse response) {
		try (InputStream in = response.getBody()) {
			return in == null ? new byte[0] : StreamUtils.copyToByteArray(in);
		} catch (IOException e) {
			return new byte[0];
		}
	}

	private static long millisSince(long start) {
		return (System.nanoTime() - start) / 1_000_000;
	}

	/** The answer with its body already read: the caller reads it again from memory. */
	private static final class KeptResponse implements ClientHttpResponse {

		private final ClientHttpResponse response;
		private final byte[] body;

		KeptResponse(ClientHttpResponse response, byte[] body) {
			this.response = response;
			this.body = body;
		}

		@Override
		public HttpStatus getStatusCode() throws IOException {
			return response.getStatusCode();
		}

		@Override
		public int getRawStatusCode() throws IOException {
			return response.getRawStatusCode();
		}

		@Override
		public String getStatusText() throws IOException {
			return response.getStatusText();
		}

		@Override
		public HttpHeaders getHeaders() {
			return response.getHeaders();
		}

		@Override
		public InputStream getBody() {
			return new ByteArrayInputStream(body);
		}

		@Override
		public void close() {
			response.close();
		}
	}
}
