package com.nemaz.school.payments.domain;

/**
 * The provider could not be asked (network error, timeout, 5xx, circuit open, adapter not configured). Carries no text of the
 * provider's answer: the message is a fixed code, so a log line or an error report never holds payment data.
 */
public class ProviderUnavailableException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ProviderUnavailableException(String code) {
		super(code, null, false, false);
	}

}
