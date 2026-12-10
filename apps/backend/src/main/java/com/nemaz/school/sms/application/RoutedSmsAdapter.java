package com.nemaz.school.sms.application;

import java.util.Set;

import com.nemaz.school.communications.SmsAdapter;
import com.nemaz.school.system.SmsSender.Purpose;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The announcement channel's adapter for every country without an adapter of its own, in production
 * ({@code school.sms.provider=routed}): it hands the text to {@link SmsDispatcher}, so announcement SMS use the same country
 * configuration, providers, limits, budgets and ledger as sign-in codes. A refusal or a failure is {@code SmsResult.failed(code)}
 * (recorded as FAILED with that code in the announcement report, never resent automatically).
 */
@Component
@ConditionalOnProperty(name = "school.sms.provider", havingValue = "routed")
class RoutedSmsAdapter implements SmsAdapter {

	private final SmsDispatcher dispatcher;

	RoutedSmsAdapter(SmsDispatcher dispatcher) {
		this.dispatcher = dispatcher;
	}

	@Override
	public String id() {
		return "routed";
	}

	@Override
	public Set<String> countries() {
		return Set.of("*");
	}

	@Override
	public SmsResult send(SmsMessage message) {
		SmsDispatcher.Outcome outcome = this.dispatcher.dispatch(message.phoneE164(), message.text(), Purpose.NOTICE,
				message.languageCode(), message.senderId());
		if (outcome.sent()) {
			return SmsResult.accepted(outcome.providerRef());
		}
		if (outcome.countryThrottled()) {
			// held back by the announcement share of the country's rate or budget: the announcement channel offers it (and the rest of
			// its chunk) again later instead of failing it for good
			return SmsResult.transientFailure("throttled");
		}
		if (outcome.recipientThrottled()) {
			// this one number is at its own limit: only this text waits
			return SmsResult.transientFailure("throttled_recipient");
		}
		return SmsResult.failed((outcome.code() != null) ? outcome.code() : "not_sent");
	}

}
