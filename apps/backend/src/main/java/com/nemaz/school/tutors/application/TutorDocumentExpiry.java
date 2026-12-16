package com.nemaz.school.tutors.application;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tutors.TutorListingChanged.Reason;
import com.nemaz.school.tutors.application.TutorAccess.Profile;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Police clearance expiry and renewal (U-62, D58): the daily, idempotent pass over the accepted documents of VERIFIED tutors that carry an
 * expiry date (their requirement has a validity period, see {@link DocumentDates}).
 *
 * <ol>
 * <li><b>Reminders</b> before expiry, at the offsets of the setting {@code tutor_requirements.reminder_days} (30 and 7 days by default):
 * the nearest offset reached is sent once per document and expiry date, to the tutor only, as a generic notice
 * ({@code TUTOR_DOCUMENT_EXPIRING}: never which document or the date). Only for a requirement that matters: mandatory, or required for
 * minors.</li>
 * <li><b>Expiry</b>, the first day the document no longer counts:
 * <ul>
 * <li>A requirement <b>required for minors</b>: the tutor stops being offered for teaching children at once. That is not this job's doing:
 * {@link DefaultTutorSafeguardingChecks} compares the expiry date with the clock on every call, so the rule holds the moment the day
 * comes whether or not this job has run. The job publishes {@code TutorListingChanged(VERIFICATION_CHANGED)} so that what is already
 * arranged for children ends (the weekly group times and home requests are cancelled with the families refunded and told; an online
 * lesson cannot be joined and is settled as the tutor's absence), exactly as when a document the minors rule needs is withdrawn.
 * Nothing is delisted for adults.</li>
 * <li>A requirement that is <b>mandatory</b> (whether or not it is also required for minors): the tutor is no longer verified. The job opens a
 * request of origin EXPIRY in NEEDS_INFO with the expired document rejected (reason EXPIRED) and the profile leaves VERIFIED, so the tutor is
 * not found and teaches nobody until they upload a new document, submit, and a reviewer accepts it (the ordinary review queue).</li>
 * <li>A requirement that is <b>neither</b>: nothing depends on it, so nothing happens (no notice either); the document shows as expired.</li>
 * </ul>
 * The tutor is told once ({@code TUTOR_DOCUMENT_EXPIRED}, generic).</li>
 * </ol>
 * Renewal is the ordinary route: the tutor replaces the document from their verification (web and phone), a reviewer accepts it with the
 * new issue date. Each tutor is handled in its own transaction with their profile locked first; one failing tutor never stops the others.
 * The locked method returns {@code Integer}. Nothing here puts a document, a date or a reason in a notification, an event or a log
 * (audit rows carry ids and codes).
 */
@Component
public class TutorDocumentExpiry {

	private static final Logger log = LoggerFactory.getLogger(TutorDocumentExpiry.class);

	private static final String EXPIRING = "TUTOR_DOCUMENT_EXPIRING";

	private static final String EXPIRED = "TUTOR_DOCUMENT_EXPIRED";

	private static final String PATH = "/tutors/me/verification";

	/** How far ahead documents are looked at (the setting's ceiling for an offset). */
	private static final int HORIZON_DAYS = 90;

	private static final int BATCH = 200;

	public static final String REMINDER_DAYS_KEY = "tutor_requirements.reminder_days";

	private final JdbcClient jdbc;

	private final TutorAccess access;

	private final TutorVerificationService verification;

	private final ListingEvents events;

	private final NotificationService notifications;

	private final SettingsService settings;

	private final DocumentDates dates;

	private final AuditLog audit;

	private final TransactionTemplate tx;

	private final Clock clock;

	TutorDocumentExpiry(JdbcClient jdbc, TutorAccess access, TutorVerificationService verification, ListingEvents events, NotificationService notifications,
			SettingsService settings, DocumentDates dates, AuditLog audit, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.verification = verification;
		this.events = events;
		this.notifications = notifications;
		this.settings = settings;
		this.dates = dates;
		this.audit = audit;
		this.tx = tx;
		this.clock = clock;
	}

	@Scheduled(cron = "0 40 2 * * *", zone = "UTC")
	@SchedulerLock(name = "tutors.document-expiry", lockAtMostFor = "PT50M")
	public Integer dailyJob() {
		return run();
	}

	/** One pass (also what tests call): how many notices were sent plus how many tutors were sent back to renew. */
	public Integer run() {
		int done = 0;
		UUID after = new UUID(0L, 0L);
		while (true) {
			List<UUID> tutors = tutorsWithDocumentsDue(after);
			for (UUID tutorId : tutors) {
				try {
					Integer n = this.tx.execute((status) -> handle(tutorId));
					done += (n != null) ? n : 0;
				}
				catch (RuntimeException ex) {
					// one failing tutor must not stop the others; the next pass tries again (ids and the exception class only)
					log.error("Document expiry of tutor {} could not be handled ({})", tutorId, ex.getClass().getSimpleName());
				}
			}
			if (tutors.size() < BATCH) {
				return done;
			}
			after = tutors.getLast();
		}
	}

	/** The next batch of VERIFIED tutors (by id) with an accepted, dated document of an active requirement that is due or about to be. */
	private List<UUID> tutorsWithDocumentsDue(UUID after) {
		return this.jdbc.sql("""
				select p.user_id
				  from tutor_profiles p join countries c on c.code = p.country_code
				 where p.verification_status = 'VERIFIED' and p.user_id > :after
				   and exists (select 1 from tutor_verification_documents d join verification_requirements q on q.id = d.requirement_id
				                where d.request_id = (select r.id from tutor_verification_requests r where r.tutor_id = p.user_id order by r.created_at desc, r.id desc limit 1)
				                  and d.status = 'ACCEPTED' and d.expires_on is not null and q.active and (q.is_mandatory or q.required_for_minors)
				                  and d.expires_on <= (cast(:now as timestamptz) at time zone c.default_timezone)::date + :horizon)
				 order by p.user_id limit :limit""")
			.param("after", after)
			.param("now", java.sql.Timestamp.from(this.clock.instant()))
			.param("horizon", HORIZON_DAYS)
			.param("limit", BATCH)
			.query(UUID.class)
			.list();
	}

	private record Due(UUID requirementId, boolean mandatory, boolean forMinors, LocalDate expiresOn) {
	}

	private int handle(UUID tutorId) {
		Profile p;
		try {
			p = this.access.require(tutorId, true);
		}
		catch (ApiException ex) {
			return 0;
		}
		if (p.verification() != TutorModels.VerificationStatus.VERIFIED || !this.access.enabled(p.countryCode())) {
			return 0;
		}
		LocalDate today = this.dates.today(p.countryCode());
		List<Due> due = this.jdbc.sql("""
				select q.id, q.is_mandatory, q.required_for_minors, d.expires_on
				  from tutor_verification_documents d join verification_requirements q on q.id = d.requirement_id
				 where d.request_id = (select r.id from tutor_verification_requests r where r.tutor_id = :t order by r.created_at desc, r.id desc limit 1)
				   and d.status = 'ACCEPTED' and d.expires_on is not null and q.active and (q.is_mandatory or q.required_for_minors)
				 order by q.sort_order, q.code""")
			.param("t", tutorId)
			.query((rs, row) -> new Due(Rows.uuid(rs, "id"), rs.getBoolean("is_mandatory"), rs.getBoolean("required_for_minors"), Rows.date(rs, "expires_on")))
			.list();
		int sent = 0;
		boolean renewal = false;
		boolean childrenAffected = false;
		for (Due d : due) {
			if (DocumentDates.expired(today, d.expiresOn())) {
				boolean first = once(EXPIRED, tutorId, sourceOf(tutorId, d.requirementId(), d.expiresOn(), "EXPIRED", 0));
				sent += first ? 1 : 0;
				renewal |= d.mandatory();
				if (first) {
					childrenAffected |= d.forMinors();
					this.audit.record(AuditEntry.of("tutor.document.expired", AuditOutcome.SUCCESS)
						.target("verification_requirement", d.requirementId())
						.metadata("tutor", tutorId.toString())
						.metadata("mandatory", d.mandatory())
						.metadata("requiredForMinors", d.forMinors()));
				}
			}
			else {
				sent += remind(p.countryCode(), tutorId, d, today) ? 1 : 0;
			}
		}
		// a mandatory document: the tutor is VERIFIED no more (this publishes VERIFICATION_CHANGED)
		boolean asked = renewal && this.verification.askForRenewal(p, today);
		if (asked) {
			sent++;
		}
		else if (childrenAffected) {
			// still verified for adults; what is arranged for children ends through the listeners of this event (idempotent, re-read the checks)
			this.events.changed(tutorId, Reason.VERIFICATION_CHANGED);
		}
		return sent;
	}

	/** The nearest reached offset, once per document and expiry date. */
	private boolean remind(String country, UUID tutorId, Due d, LocalDate today) {
		long left = DocumentDates.daysLeft(today, d.expiresOn());
		for (int days : reminderDays(country)) {
			if (left <= days) {
				return once(EXPIRING, tutorId, sourceOf(tutorId, d.requirementId(), d.expiresOn(), "REMIND", days));
			}
		}
		return false;
	}

	/** Offsets ascending, so the first one reached is the nearest. */
	private List<Integer> reminderDays(String country) {
		int[] values = this.settings.getObject(REMINDER_DAYS_KEY, SettingScope.country(country), int[].class).orElse(new int[0]);
		List<Integer> days = new ArrayList<>();
		for (int v : values) {
			days.add(v);
		}
		return days.stream().distinct().sorted().toList();
	}

	private boolean once(String type, UUID tutorId, UUID source) {
		if (this.notifications.alreadyNotified(tutorId, type, "TUTOR_DOCUMENT", source)) {
			return false;
		}
		this.notifications.notify(NotificationRequest.to(type, tutorId).path(PATH).source("TUTOR_DOCUMENT", source).build());
		return true;
	}

	/** The same for the same tutor, requirement, expiry date, kind and offset: a renewal (a new date) is told anew, a repeated pass is not. */
	static UUID sourceOf(UUID tutorId, UUID requirementId, LocalDate expiresOn, String kind, int days) {
		Map<String, Object> parts = new LinkedHashMap<>();
		parts.put("t", tutorId);
		parts.put("q", requirementId);
		parts.put("e", expiresOn);
		parts.put("k", kind);
		parts.put("d", days);
		return UUID.nameUUIDFromBytes(parts.toString().getBytes(StandardCharsets.UTF_8));
	}

}
