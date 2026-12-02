package com.nemaz.school.payments.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.nemaz.school.payments.Payable;
import com.nemaz.school.payments.PayableSource;

import org.springframework.stereotype.Component;

/** The owners of payable types ({@link PayableSource} beans of other modules). One owner per type. */
@Component
class PayableSources {

	private final Map<String, PayableSource> byType = new HashMap<>();

	PayableSources(List<PayableSource> sources) {
		for (PayableSource source : sources) {
			for (String type : source.payableTypes()) {
				if (!Payable.TYPE.matcher(type).matches()) {
					throw new IllegalStateException("Payable type is not an upper-case code: " + type);
				}
				if (this.byType.putIfAbsent(type, source) != null) {
					throw new IllegalStateException("Two payable sources own the type " + type);
				}
			}
		}
	}

	Optional<PayableSource> forType(String type) {
		return Optional.ofNullable(this.byType.get(type));
	}

}
