package com.nemaz.school.sms.application;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.Masking;
import com.nemaz.school.communications.SmsAdapter;
import com.nemaz.school.communications.SmsAdapter.SmsMessage;
import com.nemaz.school.communications.SmsAdapter.SmsResult;
import com.nemaz.school.identity.Contacts;
import com.nemaz.school.reference.CountryInfo;
import com.nemaz.school.reference.ReferenceData;
import com.nemaz.school.sms.domain.CountrySmsConfig;
import com.nemaz.school.sms.domain.ErrorCodes;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.system.RateLimiter.FailureMode;
import com.nemaz.school.system.SmsSender.Purpose;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * Sends one text: picks the country's configuration from the database, applies the gate (deny list, number type, caps, rates,
 * shares and budgets: all fail closed), then tries the country's providers in order.
 * <ul>
 * <li>After a <b>transient</b> failure that happened before the provider could have taken the message (it was busy, the connection
 * could not be made) the same provider is tried again with a growing pause, up to {@code sms.provider.max_attempts} times, then the
 * next provider.</li>
 * <li>After an <b>ambiguous</b> failure (a timeout or a broken connection after the request was written: the message may have been
 * sent) nothing is retried at that provider and at most ONE other provider is tried, so a person may get the same code twice, never
 * a stream of them.</li>
 * <li>After a <b>clear rejection</b> (a bad number, a refused message) nothing is retried and no other provider is asked.</li>
 * <li>A failure of the <b>account</b> itself (bad credentials, no balance, a refused sender id) moves on to the next provider
 * without a retry.</li>
 * </ul>
 * Every provider call is one ledger row and is charged against the country's budgets (not only the first one of a message); all of
 * the calls of a message carry the same client reference. A provider whose circuit is open is skipped.
 *
 * <p>
 * Nothing here logs, stores or returns the text, a code or a full number: the ledger gets a masked number, its prefix, the
 * country and short codes. A ledger write that fails never changes the outcome of a message the provider already took.
 */
@Component
public class SmsDispatcher {

	private static final Logger log = LoggerFactory.getLogger(SmsDispatcher.class);

	/** What happened to a message. {@code SENT}: a provider accepted it. {@code REFUSED}: the platform did not send it (a limit, a
	 * deny list, a disabled country). {@code FAILED}: providers were tried and none accepted it. */
	public enum Status {

		SENT, REFUSED, FAILED

	}

	public record Outcome(Status status, String code, String providerId, String providerRef, UUID attemptId) {

		public boolean sent() {
			return this.status == Status.SENT;
		}

		/** True when the message was held back by a limit or a budget (it may be offered again later). */
		public boolean throttled() {
			return countryThrottled() || recipientThrottled();
		}

		/** Held back by the country's rate or budgets (or because the limits could not be checked): every other text of the country waits too. */
		public boolean countryThrottled() {
			return this.status == Status.REFUSED && this.code != null && COUNTRY_THROTTLES.contains(this.code);
		}

		/** Held back by this one number's or prefix's limit: only this text waits. */
		public boolean recipientThrottled() {
			return this.status == Status.REFUSED && this.code != null && RECIPIENT_THROTTLES.contains(this.code);
		}

	}

	private static final java.util.Set<String> COUNTRY_THROTTLES = java.util.Set.of("country_rate_limit", "budget_hourly",
			"budget_daily", "limiter_unavailable");

	private static final java.util.Set<String> RECIPIENT_THROTTLES = java.util.Set.of("phone_limit", "phone_code_limit", "prefix_limit");

	private final SmsConfigStore config;

	private final ProviderRegistry providers;

	private final SmsGate gate;

	private final SmsSettings settings;

	private final DeliveryLedger ledger;

	private final SmsAlerts alerts;

	private final CircuitBreaker breaker;

	private final ReferenceData reference;

	private final RateLimiter limiter;

	private final SmsProperties props;

	SmsDispatcher(SmsConfigStore config, ProviderRegistry providers, SmsGate gate, SmsSettings settings, DeliveryLedger ledger,
			SmsAlerts alerts, CircuitBreaker breaker, ReferenceData reference, RateLimiter limiter, SmsProperties props) {
		this.config = config;
		this.providers = providers;
		this.gate = gate;
		this.settings = settings;
		this.ledger = ledger;
		this.alerts = alerts;
		this.breaker = breaker;
		this.reference = reference;
		this.limiter = limiter;
		this.props = props;
	}

	/** {@code senderOverride} wins over the country's sender id (null: use the country's). */
	public Outcome dispatch(String phoneE164, String text, Purpose purpose, String languageCode, String senderOverride) {
		String masked = Masking.phone(phoneE164);
		String region = Contacts.region(phoneE164).orElse(null);
		// a non-geographic range (three digits, e.g. an international premium-rate or satellite number) is no country
		String country = (region != null && region.matches("^[A-Z]{2}$")) ? region : null;
		String prefix = NumberPrefixes.of(phoneE164).orElse(null);
		if (this.gate.denied(phoneE164)) {
			return refuse(country, purpose, masked, prefix, "SKIPPED", "prefix_denied");
		}
		if (country == null || prefix == null) {
			return refuse(null, purpose, masked, prefix, "SKIPPED", "invalid_number");
		}
		if (!NumberPrefixes.textable(phoneE164)) {
			return refuse(country, purpose, masked, prefix, "SKIPPED", "number_type_denied");
		}
		CountryInfo info = this.reference.findCountry(country).orElse(null);
		CountrySmsConfig cfg = this.config.country(country).orElse(null);
		if (info == null || !info.enabled() || cfg == null || !cfg.signinEnabled()) {
			if (info != null && info.enabled() && sampled(country, "unconfigured")) {
				// an enabled country that nobody can text: every code to it is dropped, so say so
				this.alerts.raise(SmsAlerts.Kind.NO_PROVIDER, country, null, null);
			}
			return refuse(country, purpose, masked, prefix, "SKIPPED", "country_not_enabled");
		}
		SmsGate.Decision decision = this.gate.check(country, phoneE164, prefix, purpose);
		if (!decision.allowed()) {
			return refuse(country, purpose, masked, prefix, decision.status(), decision.code());
		}
		String sender = (senderOverride != null && !senderOverride.isBlank()) ? senderOverride : cfg.senderId();
		int maxAttempts = this.settings.limit(SmsLimitKeys.PROVIDER_MAX_ATTEMPTS, null);
		int breakerFailures = this.settings.limit(SmsLimitKeys.BREAKER_FAILURES, null);
		Duration breakerOpen = Duration.ofSeconds(this.settings.limit(SmsLimitKeys.BREAKER_OPEN_SECONDS, null));
		// one reference for every call of this message: a provider that sees the same reference twice can tell
		String messageRef = Ids.newId().toString();
		String lastCode = "no_provider";
		String lastProvider = null;
		boolean anyTried = false;
		int calls = 0;
		int ambiguous = 0;
		for (String providerId : cfg.providerIds()) {
			Optional<SmsAdapter> adapter = this.providers.adapter(providerId);
			if (adapter.isEmpty()) {
				continue;
			}
			if (!this.breaker.tryAcquire(providerId)) {
				lastCode = "circuit_open";
				lastProvider = providerId;
				recordSkipped(country, providerId, purpose, masked, prefix, "circuit_open");
				continue;
			}
			anyTried = true;
			lastProvider = providerId;
			boolean acquired = true;
			for (int attempt = 1; attempt <= maxAttempts; attempt++) {
				if (!acquired && !this.breaker.tryAcquire(providerId)) {
					break;
				}
				acquired = false;
				UUID attemptId = Ids.newId();
				boolean settled = false;
				try {
					if (calls > 0) {
						// a retry or the next provider is another call that can be billed: it counts against the budgets. Inside the try,
						// so that whatever this reads or throws, a half-open probe is given back.
						SmsGate.Decision more = this.gate.chargeCall(country, purpose);
						if (more != null && !more.allowed()) {
							safeRecord(null, new DeliveryLedger.Send(country, providerId, purpose.name(), masked, prefix, more.status(), null,
									more.code(), null, attempt));
							return new Outcome(Status.FAILED, more.code(), providerId, null, null);
						}
					}
					calls++;
					SmsResult result = call(adapter.get(), new SmsMessage(phoneE164, text, languageCode, sender, messageRef));
					if (result.accepted()) {
						this.breaker.success(providerId);
						settled = true;
						safeRecord(attemptId, new DeliveryLedger.Send(country, providerId, purpose.name(), masked, prefix, "ACCEPTED",
								ErrorCodes.safeRef(result.providerRef()), null, ErrorCodes.safeCost(result.cost()), attempt));
						return new Outcome(Status.SENT, null, providerId, ErrorCodes.safeRef(result.providerRef()), attemptId);
					}
					String code = ErrorCodes.fromProvider(result.error());
					lastCode = code;
					if (result.ambiguous()) {
						// the message may be on its way: never again at this provider, and at most one other provider
						this.breaker.failure(providerId, breakerFailures, breakerOpen);
						settled = true;
						safeRecord(attemptId, new DeliveryLedger.Send(country, providerId, purpose.name(), masked, prefix,
								"FAILED_TRANSIENT", null, code, null, attempt));
						ambiguous++;
						if (ambiguous > 1) {
							return new Outcome(Status.FAILED, code, providerId, null, attemptId);
						}
						break;
					}
					if (result.retryable()) {
						// "busy": our own worker pool was full and nothing was sent: not the provider's failure, so the breaker does not count it
						boolean opened = !"busy".equals(code) && this.breaker.failure(providerId, breakerFailures, breakerOpen);
						if ("busy".equals(code)) {
							this.breaker.release(providerId);
						}
						settled = true;
						safeRecord(attemptId, new DeliveryLedger.Send(country, providerId, purpose.name(), masked, prefix,
								"FAILED_TRANSIENT", null, code, null, attempt));
						if (opened) {
							this.alerts.raise(SmsAlerts.Kind.PROVIDER_CIRCUIT_OPEN, null, providerId, null);
							break;
						}
						if (attempt < maxAttempts && !pause(attempt)) {
							return new Outcome(Status.FAILED, code, providerId, null, attemptId);
						}
						continue;
					}
					if (ErrorCodes.providerFault(code)) {
						boolean opened = this.breaker.failure(providerId, breakerFailures, breakerOpen);
						settled = true;
						safeRecord(attemptId, new DeliveryLedger.Send(country, providerId, purpose.name(), masked, prefix,
								"FAILED_PROVIDER", null, code, null, attempt));
						if (opened) {
							this.alerts.raise(SmsAlerts.Kind.PROVIDER_CIRCUIT_OPEN, null, providerId, null);
						}
						break;
					}
					// a clear rejection: the provider answered; nothing is retried and no other provider is asked
					this.breaker.success(providerId);
					settled = true;
					safeRecord(attemptId, new DeliveryLedger.Send(country, providerId, purpose.name(), masked, prefix, "REJECTED", null,
							code, null, attempt));
					return new Outcome(Status.FAILED, code, providerId, null, attemptId);
				}
				finally {
					if (!settled) {
						// whatever went wrong, a half-open probe must not stay claimed forever
						this.breaker.release(providerId);
					}
				}
			}
		}
		if (!anyTried && cfg.providerIds().stream().noneMatch((id) -> this.providers.adapter(id).isPresent())) {
			this.alerts.raise(SmsAlerts.Kind.NO_PROVIDER, country, null, null);
			recordSkipped(country, null, purpose, masked, prefix, "no_provider");
			return new Outcome(Status.FAILED, "no_provider", null, null, null);
		}
		log.warn("An SMS to country {} could not be delivered by any provider ({})", country, lastCode);
		return new Outcome(Status.FAILED, lastCode, lastProvider, null, null);
	}

	private SmsResult call(SmsAdapter adapter, SmsMessage message) {
		try {
			SmsResult result = adapter.send(message);
			return (result != null) ? result : SmsResult.failed("adapter_error");
		}
		catch (RuntimeException ex) {
			// an adapter must not throw; if one does, the message may or may not have gone (the exception text is never kept)
			return SmsResult.ambiguousFailure("adapter_error");
		}
	}

	/** A ledger write that fails (the table is down, a value is refused) must never change what happened to the message. */
	private void safeRecord(UUID id, DeliveryLedger.Send send) {
		try {
			this.ledger.recordSend(id, send);
		}
		catch (RuntimeException ex) {
			log.warn("An SMS ledger row ({}) could not be written: {}", send.status(), ex.getClass().getSimpleName());
		}
	}

	private boolean pause(int attempt) {
		long millis = this.props.retryBackoff().toMillis() << Math.min(attempt - 1, 4);
		try {
			Thread.sleep(millis);
			return true;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private Outcome refuse(String country, Purpose purpose, String masked, String prefix, String status, String code) {
		if (sampled(country, code)) {
			safeRecord(null, new DeliveryLedger.Send(country, null, purpose.name(), masked, prefix, status, null, code, null, null));
		}
		return new Outcome(Status.REFUSED, code, null, null, null);
	}

	private void recordSkipped(String country, String providerId, Purpose purpose, String masked, String prefix, String code) {
		if (sampled(country, code)) {
			safeRecord(null, new DeliveryLedger.Send(country, providerId, purpose.name(), masked, prefix, "SKIPPED", null, code, null,
					null));
		}
	}

	/**
	 * A flood of refusals must not become a flood of ledger rows: at most 30 refusal rows per country and code per minute are
	 * written (the first ones; the counts that matter are in the budgets and alerts). The sampling bucket is an OPEN limit: losing it
	 * only means more rows for a short while, never a send.
	 */
	private boolean sampled(String country, String code) {
		try {
			this.limiter.consume("sms-ledger-refusals", ((country != null) ? country : "-") + ":" + code, 30, Duration.ofMinutes(1),
					SmsGate.CODE, FailureMode.OPEN);
			return true;
		}
		catch (RuntimeException ex) {
			return false;
		}
	}

}
