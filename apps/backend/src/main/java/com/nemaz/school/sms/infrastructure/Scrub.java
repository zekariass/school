package com.nemaz.school.sms.infrastructure;

import java.util.List;

import com.nemaz.school.communications.SmsAdapter.SmsResult;
import com.nemaz.school.sms.application.SmsSecrets;

/** Keeps a credential out of what an adapter reports back: the message id of an answer that carries the key is dropped. */
final class Scrub {

	private static final int MIN = 6;

	private Scrub() {
	}

	static SmsResult ref(SmsResult result, List<String> secretNames, SmsSecrets secrets) {
		String ref = result.providerRef();
		if (ref == null) {
			return result;
		}
		for (String name : secretNames) {
			String value = secrets.resolve(name).orElse(null);
			if (value != null && value.length() >= MIN && (ref.contains(value) || (ref.length() >= MIN && value.contains(ref)))) {
				return new SmsResult(result.accepted(), null, result.error(), result.retryable(), result.cost(), result.ambiguous());
			}
		}
		return result;
	}

}
