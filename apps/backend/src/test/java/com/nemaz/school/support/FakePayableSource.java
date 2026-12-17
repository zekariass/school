package com.nemaz.school.support;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import com.nemaz.school.payments.Payable;
import com.nemaz.school.payments.PayableSource;

/**
 * A payable of a later milestone (M31b fee invoices, M27 listings, M31 plans do not exist yet) registered through the payments
 * SPI only: proves that the payment core needs nothing from its owner but {@link PayableSource} and the event. A test registers a
 * payable that one payer may pay ({@link #payable}), may let a second payer pay it too ({@link #allow}, two guardians of one
 * child); everybody else is told it does not exist.
 */
public class FakePayableSource implements PayableSource {

	public static final String TYPE = "TEST_CHARGE";

	private record Entry(Set<UUID> payers, Payable payable) {
	}

	private final Map<UUID, Entry> payables = new ConcurrentHashMap<>();

	private final AtomicReference<Runnable> onNextResolve = new AtomicReference<>();

	/** A payable of {@code amountMinor} that only {@code payer} may pay; {@code schoolId} null is a platform charge. */
	public UUID payable(UUID payer, UUID schoolId, String countryCode, long amountMinor, String currencyCode) {
		UUID id = UUID.randomUUID();
		Set<UUID> payers = ConcurrentHashMap.newKeySet();
		payers.add(payer);
		this.payables.put(id, new Entry(payers, new Payable(TYPE, id, schoolId, countryCode, amountMinor, currencyCode)));
		return id;
	}

	/** Lets another person pay the same payable. */
	public void allow(UUID payableId, UUID payer) {
		this.payables.get(payableId).payers().add(payer);
	}

	/** Runs {@code hook} once, while the next payer's attempt is asking this owner (something that happens meanwhile). */
	public void onNextResolve(Runnable hook) {
		this.onNextResolve.set(hook);
	}

	@Override
	public Set<String> payableTypes() {
		return Set.of(TYPE);
	}

	@Override
	public Optional<Payable> resolveForPayer(UUID payerId, String payableType, UUID payableId) {
		Runnable hook = this.onNextResolve.getAndSet(null);
		if (hook != null) {
			hook.run();
		}
		Entry entry = this.payables.get(payableId);
		return (entry != null && entry.payers().contains(payerId)) ? Optional.of(entry.payable()) : Optional.empty();
	}

}
