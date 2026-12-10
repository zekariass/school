package com.nemaz.school.classroom.domain;

/**
 * A provider call failed. The message is a short code (for example {@code realtimekit_timeout}, {@code realtimekit_http_4xx}),
 * never the provider's text, a body, a URL with credentials or a token. No stack trace is filled in.
 */
public class VideoProviderException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/** What kind of failure it is. */
	public enum Kind {

		/** The provider could not be reached or failed (timeout, network, 5xx, 429, malformed answer): try again later. */
		UNAVAILABLE,

		/** The provider refused the request (4xx): our configuration or request is wrong; a retry gives the same answer. */
		REJECTED,

		/** The adapter is not configured (missing credentials or presets). */
		NOT_CONFIGURED

	}

	private final Kind kind;

	public VideoProviderException(Kind kind, String code) {
		super(code, null, false, false);
		this.kind = kind;
	}

	public Kind kind() {
		return this.kind;
	}

	public String code() {
		return getMessage();
	}

}
