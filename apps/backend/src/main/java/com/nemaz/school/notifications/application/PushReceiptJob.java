package com.nemaz.school.notifications.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.notifications.domain.PushReceiptSource;
import com.nemaz.school.notifications.domain.PushReceiptSource.Receipt;
import com.nemaz.school.notifications.domain.PushReceiptSource.ReceiptUnavailableException;
import com.nemaz.school.notifications.infrastructure.DeliveryStore;
import com.nemaz.school.notifications.infrastructure.DeliveryStore.PendingReceipt;
import com.nemaz.school.notifications.infrastructure.PushDeviceStore;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Reads Expo's delivery receipts. A push Expo accepted (SENT) has a ticket id; about 15 minutes later Expo knows whether
 * APNs or FCM took it. This job asks for the receipts of tickets between 15 minutes and 24 hours old, at most 1,000 ids
 * per request, and records the outcome per delivery:
 * <ul>
 * <li>{@code ok}: DELIVERED (the push service accepted it; it does not prove the phone showed it);</li>
 * <li>{@code DeviceNotRegistered}: FAILED and the device is revoked;</li>
 * <li>{@code MessageRateExceeded}: FAILED with the retry back-off running, so {@link DeliveryRetryJob} sends it again;</li>
 * <li>{@code MismatchSenderId}, {@code InvalidCredentials}: FAILED for good and logged as an error (a setup problem of
 * the owner's EAS credentials, not of the device); {@code MessageTooBig} and anything else: FAILED for good;</li>
 * <li>no receipt yet: asked again after 15 minutes; none after 24 hours (Expo's receipt lifetime): EXPIRED, the
 * delivery stays SENT.</li>
 * </ul>
 * Finished tickets lose their ticket id after three days. Logs carry counts and error codes, never a token or a ticket.
 * Whole-request failures leave every ticket for the next run.
 */
@Component
public class PushReceiptJob {

	static final Duration MIN_AGE = Duration.ofMinutes(15);

	static final Duration MAX_AGE = Duration.ofHours(24);

	static final Duration RECHECK_AFTER = Duration.ofMinutes(15);

	static final Duration KEEP_TICKET_IDS = Duration.ofDays(3);

	/** At most this many requests of 1,000 tickets per run. */
	static final int MAX_REQUESTS = 5;

	private static final Logger log = LoggerFactory.getLogger(PushReceiptJob.class);

	private final DeliveryStore deliveries;

	private final PushDeviceStore devices;

	private final ObjectProvider<PushReceiptSource> expo;

	private final Clock clock;

	PushReceiptJob(DeliveryStore deliveries, PushDeviceStore devices, ObjectProvider<PushReceiptSource> expo, Clock clock) {
		this.deliveries = deliveries;
		this.devices = devices;
		this.expo = expo;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT2M")
	@SchedulerLock(name = "notifications.push-receipts", lockAtMostFor = "PT10M")
	public Integer pollReceipts() {
		PushReceiptSource source = this.expo.getIfAvailable();
		if (source == null) {
			return 0;
		}
		return poll(source);
	}

	/** One run against {@code source}; returns the number of receipts recorded. */
	public Integer poll(PushReceiptSource source) {
		Instant now = this.clock.instant();
		int recorded = 0;
		int credentialErrors = 0;
		int unavailable = 0;
		for (int round = 0; round < MAX_REQUESTS; round++) {
			List<PendingReceipt> pending = this.deliveries.pendingReceipts(now, MIN_AGE, MAX_AGE, RECHECK_AFTER,
					PushReceiptSource.MAX_IDS);
			if (pending.isEmpty()) {
				break;
			}
			Map<String, List<PendingReceipt>> byTicket = new HashMap<>();
			for (PendingReceipt p : pending) {
				byTicket.computeIfAbsent(p.ticketId(), (id) -> new ArrayList<>()).add(p);
			}
			Map<String, Receipt> receipts;
			try {
				receipts = source.fetch(new ArrayList<>(byTicket.keySet()));
			}
			catch (ReceiptUnavailableException ex) {
				unavailable++;
				log.warn("Expo receipts unavailable ({}); {} tickets wait for the next run", ex.getMessage(), pending.size());
				break;
			}
			List<UUID> notYet = new ArrayList<>();
			for (PendingReceipt p : pending) {
				Receipt receipt = receipts.get(p.ticketId());
				if (receipt == null) {
					notYet.add(p.deliveryId());
					continue;
				}
				recorded++;
				if (record(p, receipt, now)) {
					credentialErrors++;
				}
			}
			this.deliveries.markReceiptChecked(notYet, now);
			if (pending.size() < PushReceiptSource.MAX_IDS) {
				break;
			}
		}
		int expired = this.deliveries.expireReceipts(now, MAX_AGE);
		int purged = this.deliveries.purgeTicketIds(now, KEEP_TICKET_IDS);
		if (credentialErrors > 0) {
			log.error("Expo reported a credentials or sender id problem for {} pushes: check the push credentials "
					+ "uploaded to EAS (APNs key, FCM v1) and google-services.json", credentialErrors);
		}
		if (recorded > 0 || expired > 0 || purged > 0 || unavailable > 0) {
			log.info("Push receipts: {} recorded, {} expired without a receipt, {} ticket ids purged", recorded, expired,
					purged);
		}
		return recorded;
	}

	/** Records one receipt; true when it was a credentials problem. */
	private boolean record(PendingReceipt pending, Receipt receipt, Instant now) {
		if (receipt.ok()) {
			this.deliveries.markDelivered(pending.deliveryId(), now);
			return false;
		}
		String error = receipt.error();
		switch (error) {
			case "DeviceNotRegistered" -> {
				if (pending.deviceId() != null) {
					this.devices.revoke(pending.deviceId(), now);
				}
				this.deliveries.markReceiptFailed(pending.deliveryId(), error, now);
			}
			case "MessageRateExceeded" -> this.deliveries.markReceiptRetry(pending.deliveryId(), error, now);
			case "MismatchSenderId", "InvalidCredentials" -> {
				this.deliveries.markReceiptFailed(pending.deliveryId(), error, now);
				return true;
			}
			default -> this.deliveries.markReceiptFailed(pending.deliveryId(), error, now);
		}
		return false;
	}

}
