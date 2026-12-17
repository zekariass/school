package com.nemaz.school.payments.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.payments.Payable;
import com.nemaz.school.payments.PayableSource;
import com.nemaz.school.payments.application.PaymentModels.InitiatePaymentRequest;
import com.nemaz.school.payments.application.PaymentModels.PaymentView;
import com.nemaz.school.payments.application.PaymentStore.PaymentRow;
import com.nemaz.school.payments.application.PaymentVerifier.Trigger;
import com.nemaz.school.payments.domain.PaymentProvider;
import com.nemaz.school.payments.domain.PaymentProvider.CheckoutRequest;
import com.nemaz.school.payments.domain.PaymentProvider.CheckoutSession;
import com.nemaz.school.payments.domain.PaymentStatus;
import com.nemaz.school.payments.domain.ProviderUnavailableException;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.FeatureService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Starting, reading and confirming a payment, for its payer.
 * <ul>
 * <li><b>Initiate</b>: the payable's owner ({@link PayableSource}) says what is due and whether this payer may pay it (404
 * {@code payment.payable_not_found} for "no" and "does not exist" alike); a school payable also needs the feature
 * {@code payments} on for the school (off by default, also 404). The provider is one the payable's country enables and that
 * supports the currency (422 {@code payment.no_provider}). One live attempt per payable: the same payer resumes it, anybody
 * else gets 409 {@code payment.in_progress}; an attempt past its checkout time is asked about first and ended when unpaid; an
 * attempt that succeeds while the owner is being asked makes the new one 409 {@code payment.already_paid} (the owner's amount is
 * out of date), decided after the insert in its transaction.
 * Rate limited per payer, failing closed (each attempt opens a checkout at the provider).</li>
 * <li><b>Read</b> and <b>confirm</b>: the payer only (anybody else: 404 {@code payment.not_found}). Confirm is what the client
 * calls when the payer comes back from the provider: the server asks the provider itself ({@link PaymentVerifier}); the
 * redirect's parameters are never read.</li>
 * </ul>
 */
@Service
public class PaymentService {

	/** The feature flag of payments (default off, Database_Design §4.2 feature_definitions). */
	public static final String FEATURE = "payments";

	static final String RATE_CODE = "payment.rate_limited";

	private static final Pattern PROVIDER_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,39}$");

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

	private final PayableSources sources;

	private final PaymentProviders providers;

	private final PaymentStore store;

	private final PaymentVerifier verifier;

	private final FeatureService features;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final TransactionTemplate tx;

	private final Clock clock;

	private final PaymentProperties props;

	private final CountryResolver countries;

	PaymentService(PayableSources sources, PaymentProviders providers, PaymentStore store, PaymentVerifier verifier,
			FeatureService features, RateLimiter limiter, AuditLog audit, TransactionTemplate tx, Clock clock,
			PaymentProperties props, CountryResolver countries) {
		this.countries = countries;
		this.sources = sources;
		this.providers = providers;
		this.store = store;
		this.verifier = verifier;
		this.features = features;
		this.limiter = limiter;
		this.audit = audit;
		this.tx = tx;
		this.clock = clock;
		this.props = props;
	}

	/** The payment and whether this call created it (false: an existing attempt was resumed). */
	public record Initiated(PaymentView payment, boolean created) {
	}

	public Initiated initiate(CurrentUser payer, InitiatePaymentRequest request, String clientKey) {
		String type = request.payableType();
		if (type == null || !Payable.TYPE.matcher(type).matches()) {
			throw ApiException.badRequest("payment.payable_type_invalid");
		}
		if (request.providerCode() != null && !PROVIDER_CODE.matcher(request.providerCode()).matches()) {
			throw ApiException.badRequest("payment.provider_invalid");
		}
		UUID payerId = payer.userId();
		this.limiter.consume("payment-initiate-user", payerId.toString(), this.props.initiatePerHour(), Duration.ofHours(1),
				RATE_CODE, RateLimiter.FailureMode.CLOSED);
		PayableSource source = this.sources.forType(type)
			.orElseThrow(() -> ApiException.notFound("payment.payable_not_found"));
		// the payable's live attempt before its owner is asked: should it succeed before a new attempt is stored, the owner's answer
		// (what is due) is out of date, and a new checkout would collect the same money again (checked again after the insert)
		UUID liveBefore = (request.payableId() != null)
				? this.store.findLive(type, request.payableId()).map(PaymentRow::id).orElse(null) : null;
		Payable payable = source.resolveForPayer(payerId, type, request.payableId())
			.orElseThrow(() -> ApiException.notFound("payment.payable_not_found"));
		if (!payable.type().equals(type) || !payable.id().equals(request.payableId())) {
			throw new IllegalStateException("A payable source answered for another payable");
		}
		if (payable.schoolId() != null && !this.features.isEnabled(FEATURE, payable.schoolId())) {
			throw ApiException.notFound("payment.payable_not_found");
		}
		// t3 payments (M22b): the providers of a school's payable are those of the school's own country (CountryResolver); an
		// owner that names another country is a programming error, never a way to pick another country's provider
		if (payable.schoolId() != null && !this.countries.forSchool(payable.schoolId()).code().equals(payable.countryCode())) {
			throw new IllegalStateException("A payable source answered with a country other than its school's");
		}
		String key = idempotencyKey(payerId, payable, clientKey);
		Optional<PaymentRow> earlier = this.store.findByIdempotencyKey(key);
		if (earlier.isPresent()) {
			return resume(earlier.get(), false);
		}
		for (int attempt = 0; attempt < 2; attempt++) {
			Optional<PaymentRow> live = this.store.findLive(type, payable.id());
			if (live.isPresent()) {
				PaymentRow current = settleIfExpired(live.get());
				if (current.status().live()) {
					if (!current.payerId().equals(payerId)) {
						throw ApiException.conflict("payment.in_progress");
					}
					return resume(current, false);
				}
				if (current.status().settled()) {
					throw ApiException.conflict("payment.already_paid");
				}
			}
			PaymentProvider provider = this.providers
				.choose(payable.countryCode(), payable.currencyCode(), request.providerCode())
				.orElseThrow(() -> ApiException.unprocessable("payment.no_provider"));
			Instant now = this.clock.instant();
			PaymentRow row = new PaymentRow(Ids.newId(), type, payable.id(), payable.schoolId(), payable.countryCode(), payerId,
					provider.code(), payable.amountMinor(), payable.currencyCode(), PaymentStatus.INITIATED, "PENDING",
					merchantReference(), null, null, null, now, now.plus(this.props.checkoutTtl()), null, 0);
			Boolean inserted = this.tx.execute((status) -> {
				if (!this.store.insert(row, key, now.plus(Duration.ofMinutes(2)))) {
					return false;
				}
				// read after the insert, which waits for a transaction still changing that attempt: refused (and rolled back) when it
				// succeeded after the owner answered
				if (liveBefore != null && this.store.find(liveBefore).map((p) -> p.status().settled()).orElse(false)) {
					throw ApiException.conflict("payment.already_paid");
				}
				this.audit.record(PaymentVerifier.entry("payment.initiated", AuditOutcome.SUCCESS, row, Trigger.INITIATE));
				return true;
			});
			if (Boolean.TRUE.equals(inserted)) {
				return resume(row, true);
			}
			// a parallel attempt won a unique rule (the same key, or the payable's one live attempt): look again
			earlier = this.store.findByIdempotencyKey(key);
			if (earlier.isPresent()) {
				return resume(earlier.get(), false);
			}
		}
		throw ApiException.conflict("payment.in_progress");
	}

	/** The payer's own payment; anybody else: 404. */
	public PaymentView get(CurrentUser user, UUID paymentId) {
		return view(owned(user, paymentId));
	}

	/**
	 * The payer is back from checkout (or asks again): the server asks the provider now. Rate limited per payer, failing closed;
	 * 503 {@code payment.provider_unavailable} when the provider cannot be asked (the poller keeps trying).
	 */
	public PaymentView confirm(CurrentUser user, UUID paymentId) {
		PaymentRow row = owned(user, paymentId);
		this.limiter.consume("payment-confirm-user", user.userId().toString(), this.props.confirmPerMinute(),
				Duration.ofMinutes(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		try {
			this.verifier.verify(row.id(), Trigger.CONFIRM);
		}
		catch (ProviderUnavailableException ex) {
			throw ApiException.serviceUnavailable("payment.provider_unavailable", 30);
		}
		return view(this.store.find(row.id()).orElseThrow());
	}

	private PaymentRow owned(CurrentUser user, UUID paymentId) {
		return this.store.find(paymentId)
			.filter((row) -> row.payerId().equals(user.userId()))
			.orElseThrow(() -> ApiException.notFound("payment.not_found"));
	}

	/** A live attempt whose checkout time is over is asked about once; unpaid, it ends (CANCELLED, EXPIRED). */
	private PaymentRow settleIfExpired(PaymentRow live) {
		if (!this.clock.instant().isAfter(live.expiresAt()) || live.mismatch()) {
			return live;
		}
		try {
			return this.verifier.verify(live.id(), Trigger.INITIATE).payment();
		}
		catch (ProviderUnavailableException ex) {
			throw ApiException.serviceUnavailable("payment.provider_unavailable", 30);
		}
	}

	/** Opens the checkout of an INITIATED attempt (again, after a provider outage), then answers the payment. */
	private Initiated resume(PaymentRow row, boolean created) {
		if (row.status() == PaymentStatus.INITIATED && this.clock.instant().isBefore(row.expiresAt())) {
			openCheckout(row);
		}
		return new Initiated(view(this.store.find(row.id()).orElseThrow()), created);
	}

	private void openCheckout(PaymentRow row) {
		PaymentProvider adapter = this.providers.adapter(row.providerCode())
			.orElseThrow(() -> ApiException.serviceUnavailable("payment.provider_unavailable", 30));
		CheckoutSession session;
		try {
			session = adapter.createCheckout(new CheckoutRequest(row.merchantReference(), row.amountMinor(), row.currencyCode(),
					row.countryCode(), this.props.returnUrl(), row.expiresAt()));
		}
		catch (ProviderUnavailableException ex) {
			log.warn("Payment {}: the provider could not open a checkout ({})", row.id(), ex.getMessage());
			throw ApiException.serviceUnavailable("payment.provider_unavailable", 30);
		}
		Instant now = this.clock.instant();
		this.tx.executeWithoutResult((status) -> {
			if (this.store.markCheckoutOpened(row.id(), PaymentStore.truncate(session.providerReference(), 200),
					session.checkoutUrl(), now) == 1) {
				this.store.addTransaction(row.id(), "CHARGE", Trigger.INITIATE.name(), null, "CREATED", row.amountMinor(),
						row.currencyCode(), "CHECKOUT_OPENED");
			}
		});
	}

	PaymentView view(PaymentRow row) {
		boolean open = row.status().live() && !row.mismatch() && this.clock.instant().isBefore(row.expiresAt());
		return new PaymentView(row.id(), row.payableType(), row.payableId(), row.providerCode(), row.status().name(),
				row.mismatch(), row.amountMinor(), row.currencyCode(), open ? row.checkoutUrl() : null, row.initiatedAt(),
				row.expiresAt(), row.completedAt());
	}

	/** 128 random bits, URL-safe: what the provider is given and names in its webhooks. Never derived from a person or an id. */
	static String merchantReference() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return "p" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/**
	 * The stored key of an attempt: a hash of the payer, the payable and the client's {@code Idempotency-Key} (never the key
	 * itself), or a random one when the client sent none.
	 */
	private static String idempotencyKey(UUID payerId, Payable payable, String clientKey) {
		if (clientKey == null || clientKey.isBlank()) {
			return "auto:" + Ids.newId();
		}
		try {
			MessageDigest sha = MessageDigest.getInstance("SHA-256");
			byte[] digest = sha.digest((payerId + "|" + payable.type() + "|" + payable.id() + "|" + clientKey.trim())
				.getBytes(StandardCharsets.UTF_8));
			return "key:" + HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
