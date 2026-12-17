package com.nemaz.school.billing.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import java.util.UUID;

import com.nemaz.school.billing.PlatformInvoiceSubscriber;

import org.springframework.jdbc.core.simple.JdbcClient;

import org.springframework.stereotype.Component;

/** The owners of subscriptions ({@link PlatformInvoiceSubscriber} beans of other modules), one per subscriber type. */
@Component
class SubscriberRegistry {

	private final Map<String, PlatformInvoiceSubscriber> byType = new HashMap<>();

	private final JdbcClient jdbc;

	SubscriberRegistry(List<PlatformInvoiceSubscriber> subscribers, JdbcClient jdbc) {
		this.jdbc = jdbc;
		for (PlatformInvoiceSubscriber subscriber : subscribers) {
			if (this.byType.putIfAbsent(subscriber.subscriberType(), subscriber) != null) {
				throw new IllegalStateException("Two modules own the subscriber type " + subscriber.subscriberType());
			}
		}
	}

	/**
	 * Locks the subscriber of an invoice before the invoice itself is locked (the one lock order of the module: subscriber, then
	 * invoice). The subscriber is read without a lock; an invoice whose subscriber is gone has nothing to lock.
	 */
	void lockSubscriberOf(UUID invoiceId) {
		record Who(String type, UUID id) {
		}
		this.jdbc.sql("select i.subscriber_type, (case i.subscriber_type when 'TUTOR' then i.tutor_id else i.school_id end) as subscriber from platform_invoices i where i.id = :id")
			.param("id", invoiceId)
			.query((rs, i) -> new Who(rs.getString("subscriber_type"), rs.getObject("subscriber", UUID.class)))
			.optional()
			.filter((who) -> who.id() != null)
			.ifPresent((who) -> of(who.type()).ifPresent((s) -> s.lock(who.id())));
	}

	Optional<PlatformInvoiceSubscriber> of(String type) {
		return Optional.ofNullable(this.byType.get(type));
	}

	PlatformInvoiceSubscriber require(String type) {
		return of(type).orElseThrow(() -> new IllegalStateException("No module owns the subscriber type " + type));
	}

}
