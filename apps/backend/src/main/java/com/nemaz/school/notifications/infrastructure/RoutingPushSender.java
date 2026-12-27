package com.nemaz.school.notifications.infrastructure;

import java.util.ArrayList;
import java.util.List;

import com.nemaz.school.notifications.domain.PushSender;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hands each message to the sender that serves its provider: the phone sender (Expo, or the log sender locally) or the
 * browser sender (WEBPUSH, present only while VAPID keys are configured). A provider nobody serves is not sendable
 * ({@link #supports} is false: the dispatcher records it as failed); one sender's failure never affects the other's results.
 */
public class RoutingPushSender implements PushSender {

	private static final Logger log = LoggerFactory.getLogger(RoutingPushSender.class);

	private final List<PushSender> senders;

	public RoutingPushSender(List<PushSender> senders) {
		this.senders = List.copyOf(senders);
	}

	@Override
	public boolean supports(String provider) {
		return this.senders.stream().anyMatch((s) -> s.supports(provider));
	}

	@Override
	public List<PushResult> send(List<PushMessage> messages) {
		PushResult[] results = new PushResult[messages.size()];
		for (PushSender sender : this.senders) {
			List<Integer> positions = new ArrayList<>();
			List<PushMessage> mine = new ArrayList<>();
			for (int i = 0; i < messages.size(); i++) {
				if (results[i] == null && sender.supports(messages.get(i).provider())) {
					positions.add(i);
					mine.add(messages.get(i));
				}
			}
			if (mine.isEmpty()) {
				continue;
			}
			List<PushResult> sent;
			try {
				sent = sender.send(mine);
				if (sent.size() != mine.size()) {
					throw new IllegalStateException("push sender returned " + sent.size() + " results for " + mine.size());
				}
			}
			catch (RuntimeException ex) {
				log.warn("Push send failed: {}", ex.getClass().getSimpleName());
				String error = "send_error: " + ex.getClass().getSimpleName();
				sent = mine.stream().map((m) -> PushResult.failed(error)).toList();
			}
			for (int i = 0; i < positions.size(); i++) {
				results[positions.get(i)] = sent.get(i);
			}
		}
		List<PushResult> out = new ArrayList<>(results.length);
		for (PushResult result : results) {
			out.add((result != null) ? result : PushResult.failed("provider_unsupported"));
		}
		return out;
	}

}
