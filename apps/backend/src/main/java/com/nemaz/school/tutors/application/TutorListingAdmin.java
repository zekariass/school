package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.billing.PlatformInvoice;
import com.nemaz.school.billing.PlatformInvoices;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.subscriptions.SubscriptionStatus;
import com.nemaz.school.subscriptions.TutorSubscription;
import com.nemaz.school.subscriptions.TutorSubscriptions;
import com.nemaz.school.tutors.TutorListingChanged.Reason;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import com.nemaz.school.tutors.application.TutorListingAdminModels.DirectoryVisibility;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingAction;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingActionRequest;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingActionView;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingExtendRequest;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingHistoryView;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingRunView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Platform operations' side of the tutor listing subscription (M49, docs/Tutor_Marketplace.md 3, 5, 11; {@code platform.tutoring.manage}):
 * the runs by state with the directory visibility each gives, one tutor's history (runs, invoices, what operations did) and three acts,
 * each with a reason code and an optional note (plain text, at most 500 characters, kept only in {@code tutor_listing_actions}: never in
 * an audit row, an event or a log):
 * <ul>
 * <li><b>Extend</b> a live run by 1 to 366 days (its end and its grace move together; a run in its grace whose new end is ahead becomes
 * ACTIVE again). Renewal stays manual: nothing here charges anybody.</li>
 * <li><b>Suspend</b> a live run: SUSPENDED, hidden from the directory at once (the one visibility definition only counts TRIALING, ACTIVE
 * and PAST_DUE), frozen (the lifecycle job does not lapse it) and no trial or invoice can be started beside it. Paid lessons are
 * <b>not</b> cancelled (a listing suspension is about the listing; a safety suspension is the reviewers' {@code SUSPENDED} of the
 * profile, which cancels them). Published as {@code SUBSCRIPTION_EXPIRED} for the inquiry module.</li>
 * <li><b>Reinstate</b> a suspended run: back to what its times say (TRIALING or ACTIVE while the period runs, PAST_DUE in the grace, else
 * EXPIRED); published as {@code SUBSCRIPTION_RENEWED} when it shows again.</li>
 * </ul>
 * The tutor's profile row is locked first, as in every listing mutation. Nobody acts on their own listing (409 {@code tutor.listing_own}).
 */
@Service
@Transactional
public class TutorListingAdmin {

	private static final int NOTE_MAX = 500;

	private final JdbcClient jdbc;

	private final TutorAccess access;

	private final TutorSubscriptions subscriptions;

	private final PlatformInvoices invoices;

	private final ListingEvents events;

	private final TutorDirectoryAccess directory;

	private final AuditLog audit;

	private final Clock clock;

	TutorListingAdmin(JdbcClient jdbc, TutorAccess access, TutorSubscriptions subscriptions, PlatformInvoices invoices, ListingEvents events,
			TutorDirectoryAccess directory, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.subscriptions = subscriptions;
		this.invoices = invoices;
		this.events = events;
		this.directory = directory;
		this.audit = audit;
		this.clock = clock;
	}

	// --- reading -------------------------------------------------------------------------------------

	/** The run, its tutor's profile ({@code tp}) and whether the one visibility definition shows the tutor now. */
	private static String runSelect() {
		return """
				select s.id, s.tutor_id, tp.country_code, pl.code as plan_code, s.status, s.current_period_start, s.current_period_end, s.trial_ends_at,
				       s.grace_ends_at, s.created_at, tp.verification_status, tp.listing_status,
				       exists (select 1 from tutor_profiles p join users u on u.id = p.user_id where p.user_id = s.tutor_id and\s"""
				+ TutorDirectoryAccess.VISIBLE + """
				       ) as visible
				  from subscriptions s join tutor_profiles tp on tp.user_id = s.tutor_id join subscription_plans pl on pl.id = s.plan_id
				""";
	}

	private static ListingRunView runRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		SubscriptionStatus status = SubscriptionStatus.valueOf(rs.getString("status"));
		String verification = rs.getString("verification_status");
		String listing = rs.getString("listing_status");
		boolean visible = rs.getBoolean("visible");
		return new ListingRunView(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), rs.getString("country_code").trim(), rs.getString("plan_code"), status,
				Rows.instant(rs, "current_period_start"), Rows.instant(rs, "current_period_end"), Rows.instant(rs, "trial_ends_at"),
				Rows.instant(rs, "grace_ends_at"), Rows.instant(rs, "created_at"), verification, listing, visibility(status, verification, listing, visible));
	}

	/** The directory visibility of docs section 5, from the profile, the run and the one visibility definition. */
	static DirectoryVisibility visibility(SubscriptionStatus run, String verification, String listing, boolean visible) {
		if ("SUSPENDED".equals(verification) || "SUSPENDED".equals(listing) || run == SubscriptionStatus.SUSPENDED) {
			return DirectoryVisibility.SUSPENDED;
		}
		if ("REJECTED".equals(verification)) {
			return DirectoryVisibility.REJECTED;
		}
		if (visible) {
			return (run == SubscriptionStatus.PAST_DUE) ? DirectoryVisibility.GRACE : DirectoryVisibility.VISIBLE;
		}
		if ("PENDING_REVIEW".equals(listing) || "PENDING_REVIEW".equals(verification)) {
			return DirectoryVisibility.PENDING_REVIEW;
		}
		if (!"LISTED".equals(listing) || !"VERIFIED".equals(verification)) {
			return DirectoryVisibility.DRAFT;
		}
		return DirectoryVisibility.HIDDEN_UNPAID;
	}

	/** Each tutor's latest run (a tutor is one row), by its status and country, newest first, keyset paging. */
	@Transactional(readOnly = true)
	public CursorPage<ListingRunView> list(SubscriptionStatus status, String countryCode, UUID tutorId, String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		Instant at = null;
		UUID after = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				at = Instant.parse(parts.get(0));
				after = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<ListingRunView> rows = this.jdbc.sql(runSelect() + """
				 where s.subscriber_type = 'TUTOR'
				   and s.id = (select s3.id from subscriptions s3 where s3.subscriber_type = 'TUTOR' and s3.tutor_id = s.tutor_id
				               order by (s3.status in ('TRIALING', 'ACTIVE', 'PAST_DUE', 'SUSPENDED')) desc, s3.created_at desc, s3.id desc limit 1)
				   and (cast(:st as text) is null or s.status = :st) and (cast(:c as text) is null or tp.country_code = :c)
				   and (cast(:t as uuid) is null or s.tutor_id = :t)
				   and (cast(:at as timestamptz) is null or (s.created_at, s.id) < (:at, :after))
				 order by s.created_at desc, s.id desc limit :n""")
			.param("listingNow", this.directory.now())
			.param("st", (status == null) ? null : status.name())
			.param("c", countryCode)
			.param("t", tutorId)
			.param("at", (at == null) ? null : java.sql.Timestamp.from(at))
			.param("after", after)
			.param("n", n + 1)
			.query(TutorListingAdmin::runRow)
			.list();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.createdAt().toString(), v.subscriptionId().toString()));
	}

	/** One tutor's runs (newest first), their invoices (the latest 50) and what operations did. */
	@Transactional(readOnly = true)
	public ListingHistoryView history(UUID tutorId) {
		this.access.require(tutorId, false);
		List<ListingRunView> runs = this.jdbc.sql(runSelect() + " where s.subscriber_type = 'TUTOR' and s.tutor_id = :t order by s.created_at desc, s.id desc limit 50")
			.param("listingNow", this.directory.now())
			.param("t", tutorId)
			.query(TutorListingAdmin::runRow)
			.list();
		List<PlatformInvoice> invoices = this.invoices.list(TutorListingSubscriptionService.SUBSCRIBER_TYPE, tutorId, null, 50).items();
		List<ListingActionView> actions = this.jdbc.sql("""
				select id, subscription_id, action, reason_code, note, days, status_before, status_after, period_end_before, period_end_after, acted_by, acted_at
				  from tutor_listing_actions where tutor_id = :t order by acted_at desc, id desc limit 100""")
			.param("t", tutorId)
			.query((rs, i) -> new ListingActionView(Rows.uuid(rs, "id"), Rows.uuid(rs, "subscription_id"), ListingAction.valueOf(rs.getString("action")),
					rs.getString("reason_code"), rs.getString("note"), Rows.integer(rs, "days"), rs.getString("status_before"), rs.getString("status_after"),
					Rows.instant(rs, "period_end_before"), Rows.instant(rs, "period_end_after"), Rows.uuid(rs, "acted_by"), Rows.instant(rs, "acted_at")))
			.list();
		return new ListingHistoryView(tutorId, runs, invoices, actions);
	}

	// --- acting --------------------------------------------------------------------------------------

	private record Locked(Profile profile, TutorSubscription run) {
	}

	/** The tutor's profile row first (the listing's lock order), then the run, which must be the tutor's latest. */
	private Locked lock(CurrentUser user, UUID subscriptionId) {
		UUID tutorId = this.jdbc.sql("select tutor_id from subscriptions where id = :id and subscriber_type = 'TUTOR'")
			.param("id", subscriptionId)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.subscription_not_found"));
		if (user.userId().equals(tutorId)) {
			throw ApiException.conflict("tutor.listing_own");
		}
		Profile p = this.access.require(tutorId, true);
		TutorSubscription run = this.subscriptions.current(tutorId).filter((r) -> r.id().equals(subscriptionId))
			.orElseThrow(() -> ApiException.conflict("tutor.subscription_not_current"));
		return new Locked(p, run);
	}

	private static String note(String raw) {
		if (raw == null) {
			return null;
		}
		String cleaned = PlainText.clean(raw);
		if (cleaned.isEmpty()) {
			return null;
		}
		if (PlainText.length(cleaned) > NOTE_MAX) {
			throw ApiException.badRequest("tutor.listing_note_too_long");
		}
		return cleaned;
	}

	private void recordAction(CurrentUser user, TutorSubscription before, SubscriptionStatus after, Instant endAfter, ListingAction action,
			String reasonCode, String note, Integer days) {
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				insert into tutor_listing_actions (subscription_id, tutor_id, action, reason_code, note, days, status_before, status_after, period_end_before,
				                                   period_end_after, acted_by, acted_at)
				values (:s, :t, :a, :r, :n, :d, :sb, :sa, :eb, :ea, :by, :now)""")
			.param("s", before.id())
			.param("t", before.tutorId())
			.param("a", action.name())
			.param("r", reasonCode)
			.param("n", note)
			.param("d", days)
			.param("sb", before.status().name())
			.param("sa", after.name())
			.param("eb", (before.periodEnd() == null) ? null : java.sql.Timestamp.from(before.periodEnd()))
			.param("ea", (endAfter == null) ? null : java.sql.Timestamp.from(endAfter))
			.param("by", user.userId())
			.param("now", java.sql.Timestamp.from(now))
			.update();
		// ids, codes and the number of days only: the note stays in its own table
		AuditEntry entry = AuditEntry.of("tutor.listing.admin_" + action.name().toLowerCase(java.util.Locale.ROOT), AuditOutcome.SUCCESS)
			.target("subscription", before.id())
			.metadata("tutor", before.tutorId().toString())
			.metadata("reason", reasonCode)
			.metadata("from", before.status().name())
			.metadata("to", after.name());
		if (days != null) {
			entry = entry.metadata("days", days);
		}
		this.audit.record(entry);
	}

	public ListingRunView extend(CurrentUser user, UUID subscriptionId, ListingExtendRequest request) {
		Locked l = lock(user, subscriptionId);
		TutorSubscription run = l.run();
		if (!run.live()) {
			throw ApiException.conflict("tutor.subscription_not_live");
		}
		String note = note(request.note());
		Instant now = this.clock.instant();
		Duration by = Duration.ofDays(request.days());
		Instant end = run.periodEnd().plus(by);
		Instant grace = run.graceEndsAt().plus(by);
		SubscriptionStatus status = run.status();
		if (status == SubscriptionStatus.PAST_DUE && end.isAfter(now)) {
			status = SubscriptionStatus.ACTIVE;
		}
		boolean wasShown = run.graceEndsAt().isAfter(now);
		this.subscriptions.restore(run.id(), status, run.periodStart(), end, grace, now);
		recordAction(user, run, status, end, ListingAction.EXTEND, request.reasonCode().name(), note, request.days());
		if (!wasShown && grace.isAfter(now)) {
			this.events.changed(run.tutorId(), Reason.SUBSCRIPTION_RENEWED);
		}
		return one(run.id());
	}

	public ListingRunView suspend(CurrentUser user, UUID subscriptionId, ListingActionRequest request) {
		Locked l = lock(user, subscriptionId);
		TutorSubscription run = l.run();
		if (!run.live()) {
			throw ApiException.conflict("tutor.subscription_not_live");
		}
		String note = note(request.note());
		Instant now = this.clock.instant();
		this.subscriptions.restore(run.id(), SubscriptionStatus.SUSPENDED, run.periodStart(), run.periodEnd(), run.graceEndsAt(), now);
		recordAction(user, run, SubscriptionStatus.SUSPENDED, run.periodEnd(), ListingAction.SUSPEND, request.reasonCode().name(), note, null);
		this.events.changed(run.tutorId(), Reason.SUBSCRIPTION_EXPIRED);
		return one(run.id());
	}

	public ListingRunView reinstate(CurrentUser user, UUID subscriptionId, ListingActionRequest request) {
		Locked l = lock(user, subscriptionId);
		TutorSubscription run = l.run();
		if (run.status() != SubscriptionStatus.SUSPENDED) {
			throw ApiException.conflict("tutor.subscription_not_suspended");
		}
		String note = note(request.note());
		Instant now = this.clock.instant();
		SubscriptionStatus status = reinstatedStatus(run, now);
		this.subscriptions.restore(run.id(), status, run.periodStart(), run.periodEnd(), run.graceEndsAt(), now);
		recordAction(user, run, status, run.periodEnd(), ListingAction.REINSTATE, request.reasonCode().name(), note, null);
		if (status != SubscriptionStatus.EXPIRED) {
			this.events.changed(run.tutorId(), Reason.SUBSCRIPTION_RENEWED);
		}
		return one(run.id());
	}

	/**
	 * What a suspended run becomes again (M49 review): it was a <b>trial</b> when it was TRIALING before its latest suspension
	 * ({@code tutor_listing_actions.status_before}) and no listing invoice was paid for it since (a payment while suspended turns it into a
	 * paid run, {@code TutorInvoiceSubscriber.settledWhileSuspended}). A trial has no grace: it is TRIALING while its period runs, else
	 * EXPIRED. A paid run is ACTIVE while its period runs, PAST_DUE in its grace, else EXPIRED. ({@link TutorSubscription#trial} only says
	 * that the run began as a trial.)
	 */
	SubscriptionStatus reinstatedStatus(TutorSubscription run, Instant now) {
		record Suspension(String before, Instant at) {
		}
		Suspension last = this.jdbc.sql("""
				select status_before, acted_at from tutor_listing_actions where subscription_id = :s and action = 'SUSPEND'
				 order by acted_at desc, id desc limit 1""")
			.param("s", run.id())
			.query((rs, i) -> new Suspension(rs.getString("status_before"), Rows.instant(rs, "acted_at")))
			.optional()
			.orElse(null);
		boolean paidSince = (last != null) && this.jdbc.sql("""
				select exists (select 1 from platform_invoices where subscription_id = :s and status = 'PAID' and paid_at >= :at)""")
			.param("s", run.id())
			.param("at", java.sql.Timestamp.from(last.at()))
			.query(Boolean.class)
			.single();
		boolean trial = (last != null) ? ("TRIALING".equals(last.before()) && !paidSince) : run.trial();
		if (run.periodEnd().isAfter(now)) {
			return trial ? SubscriptionStatus.TRIALING : SubscriptionStatus.ACTIVE;
		}
		return (!trial && run.graceEndsAt().isAfter(now)) ? SubscriptionStatus.PAST_DUE : SubscriptionStatus.EXPIRED;
	}

	private ListingRunView one(UUID subscriptionId) {
		return this.jdbc.sql(runSelect() + " where s.id = :id")
			.param("listingNow", this.directory.now())
			.param("id", subscriptionId)
			.query(TutorListingAdmin::runRow)
			.single();
	}

}
