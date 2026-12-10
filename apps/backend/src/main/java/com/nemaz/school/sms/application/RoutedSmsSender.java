package com.nemaz.school.sms.application;

import com.nemaz.school.system.SmsSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The production {@link SmsSender} ({@code school.sms.provider=routed}): sign-in codes, invitation texts and notices go through
 * {@link SmsDispatcher}. Like every sender it does not throw for a delivery problem (the caller has already answered the person,
 * and the answer must not depend on what happened here): the outcome is in the ledger, in the alerts and as a counted, number-free
 * log line.
 */
@Component
@ConditionalOnProperty(name = "school.sms.provider", havingValue = "routed")
class RoutedSmsSender implements SmsSender {

	private static final Logger log = LoggerFactory.getLogger(RoutedSmsSender.class);

	private final SmsDispatcher dispatcher;

	RoutedSmsSender(SmsDispatcher dispatcher) {
		this.dispatcher = dispatcher;
	}

	@Override
	public void send(String phoneE164, String text) {
		send(phoneE164, text, Purpose.NOTICE);
	}

	@Override
	public void send(String phoneE164, String text, Purpose purpose) {
		SmsDispatcher.Outcome outcome = this.dispatcher.dispatch(phoneE164, text, purpose, null, null);
		if (!outcome.sent()) {
			log.info("SMS ({}) not sent: {} {}", purpose, outcome.status(), outcome.code());
		}
	}

}
