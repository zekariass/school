package com.nemaz.school.billing.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.nemaz.school.billing.PlatformInvoiceSubscriber;

import org.springframework.stereotype.Component;

/** The owners of subscriptions ({@link PlatformInvoiceSubscriber} beans of other modules), one per subscriber type. */
@Component
class SubscriberRegistry {

	private final Map<String, PlatformInvoiceSubscriber> byType = new HashMap<>();

	SubscriberRegistry(List<PlatformInvoiceSubscriber> subscribers) {
		for (PlatformInvoiceSubscriber subscriber : subscribers) {
			if (this.byType.putIfAbsent(subscriber.subscriberType(), subscriber) != null) {
				throw new IllegalStateException("Two modules own the subscriber type " + subscriber.subscriberType());
			}
		}
	}

	Optional<PlatformInvoiceSubscriber> of(String type) {
		return Optional.ofNullable(this.byType.get(type));
	}

	PlatformInvoiceSubscriber require(String type) {
		return of(type).orElseThrow(() -> new IllegalStateException("No module owns the subscriber type " + type));
	}

}
