package com.nemaz.school.communications.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.communications.application.AnnouncementAccess.Pred;
import com.nemaz.school.moderation.ModerationTarget;
import com.nemaz.school.moderation.ReportTarget;
import com.nemaz.school.moderation.ReviewContent;
import com.nemaz.school.moderation.ReviewContent.Item;
import com.nemaz.school.moderation.TargetRef;
import com.nemaz.school.moderation.TargetTypes;
import com.nemaz.school.notifications.NotificationService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The announcements' side of the moderation SPIs (docs/Safeguarding_Rules.md S1.1, S2.4, S3, U-27).
 * <ul>
 * <li><b>May this reporter see it?</b> Only a person {@link AnnouncementAccess#readable} lets read now, as an audience member (the
 * recipient snapshot with its live role check, or a late joiner of the last 180 days; school announcement managers only when they
 * are in the audience themselves, never as managers), and only while it is PUBLISHED and not taken down. A custody-restricted or
 * revoked guardian, a person of another school, a student the announcement does not address, a stranger and an anonymous caller
 * all get the same generic 404 as the announcement. The subject of the case is the author (so an author cannot report their own
 * announcement, 409 {@code moderation.cannot_report_own}); a student reporting an adult's announcement starts HIGH.</li>
 * <li><b>Hide and remove never destroy anything.</b> They set {@code moderation_hidden_at} (and {@code moderation_case_id}); the
 * one {@code readable} predicate then lets only the author read it, in the inbox, the school's list, the unread count and the
 * single read alike (also for managers). Delivery stops (nobody new is told), held-back pushes and pending email and SMS are
 * cancelled, and the inbox rows that carry its title are archived; <b>nobody is notified of the take-down</b> (the author hears
 * only through WARN_USER, generically). The text stays in {@code announcements}, its revisions and the recipient snapshot.</li>
 * <li><b>The reviewer path</b> returns the announcement's text (title, body, translations), in any state, hidden included; the
 * moderation module audits the read.</li>
 * </ul>
 * No text reaches an event, a log, an audit row or a notification from here.
 */
@Component
class AnnouncementModeration implements ReportTarget, ModerationTarget {

	private static final Set<String> TYPES = Set.of(TargetTypes.ANNOUNCEMENT);

	private final JdbcClient jdbc;

	private final AnnouncementAccess access;

	private final NotificationService notifications;

	private final Clock clock;

	AnnouncementModeration(JdbcClient jdbc, AnnouncementAccess access, NotificationService notifications, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.notifications = notifications;
		this.clock = clock;
	}

	@Override
	public Set<String> targetTypes() {
		return TYPES;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// ReportTarget

	private record Owner(UUID schoolId, UUID authorId, boolean published, boolean hidden) {
	}

	private Optional<Owner> owner(UUID id) {
		return this.jdbc.sql("""
				select school_id, author_id, status, moderation_hidden_at is not null as hidden from announcements
				where id = :id and deleted_at is null and status in ('PUBLISHED', 'WITHDRAWN')""")
			.param("id", id)
			.query((rs, i) -> new Owner(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "author_id"), "PUBLISHED".equals(rs.getString("status")),
					rs.getBoolean("hidden")))
			.optional();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> resolveFor(CurrentUser reporter, String type, UUID id) {
		if (!TYPES.contains(type)) {
			return Optional.empty();
		}
		Optional<Owner> owner = owner(id).filter((o) -> o.published() && !o.hidden() && this.access.featureEnabled(o.schoolId()));
		if (owner.isEmpty() || !reachedAsAudience(reporter, id)) {
			return Optional.empty();
		}
		return Optional.of(new TargetRef(type, id, owner.get().schoolId(), owner.get().authorId()));
	}

	/** The same SQL as the single read and the inbox, without the manager's right to read everything. */
	private boolean reachedAsAudience(CurrentUser reporter, UUID id) {
		Pred pred = this.access.readable(this.access.profile(reporter), false, false, this.clock.instant());
		return this.jdbc.sql("select exists (select 1 from announcements an where an.id = :ann and an.deleted_at is null and "
				+ "an.status = 'PUBLISHED' and " + pred.sql() + ")")
			.param("ann", id)
			.params(pred.params())
			.query(Boolean.class)
			.single();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> describe(String type, UUID id) {
		return TYPES.contains(type)
				? owner(id).map((o) -> new TargetRef(TargetTypes.ANNOUNCEMENT, id, o.schoolId(), o.authorId()))
				: Optional.empty();
	}

	// ---------------------------------------------------------------------------------------------------------------
	// ModerationTarget

	@Override
	@Transactional
	public void hold(String type, UUID id, UUID caseId) {
		this.jdbc.sql("update announcements set moderation_case_id = :c where id = :id and moderation_case_id is null")
			.param("c", caseId)
			.param("id", id)
			.update();
	}

	@Override
	@Transactional
	public void takeDown(String type, UUID id, UUID caseId, UUID actorId, boolean removal) {
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				update announcements set moderation_case_id = :c, moderation_hidden_at = coalesce(moderation_hidden_at, :now),
				       updated_at = :now, version = version + 1
				where id = :id""")
			.param("c", caseId)
			.param("now", now)
			.param("id", id)
			.update();
		// nobody is told and nothing more is sent: held-back pushes and pending email and SMS stop, and the inbox rows that carry
		// the title (the announcement's own and its notices') leave every inbox
		List<UUID> notices = this.jdbc.sql("select id from announcement_notices where announcement_id = :id")
			.param("id", id)
			.query(UUID.class)
			.list();
		this.notifications.cancelHeldBackPushes("ANNOUNCEMENT", id);
		this.notifications.archiveForSource("ANNOUNCEMENT", id);
		for (UUID notice : notices) {
			this.notifications.cancelHeldBackPushes("ANNOUNCEMENT_NOTICE", notice);
			this.notifications.archiveForSource("ANNOUNCEMENT_NOTICE", notice);
		}
		this.jdbc.sql("""
				update announcement_recipients set
				  email_status = case when email_status = 'PENDING' then 'SKIPPED' else email_status end,
				  email_reason = case when email_status = 'PENDING' then 'MODERATION' else email_reason end,
				  sms_status = case when sms_status = 'PENDING' then 'SKIPPED' else sms_status end,
				  sms_reason = case when sms_status = 'PENDING' then 'MODERATION' else sms_reason end
				where announcement_id = :id and (email_status = 'PENDING' or sms_status = 'PENDING')""")
			.param("id", id)
			.update();
	}

	@Override
	@Transactional
	public void restore(String type, UUID id, UUID caseId, UUID actorId) {
		// Reading comes back through the same predicate; what was cancelled (pushes, email, SMS, inbox rows) does not.
		this.jdbc.sql("""
				update announcements set moderation_hidden_at = null, updated_at = :now, version = version + 1
				where id = :id and moderation_case_id = :c and moderation_hidden_at is not null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("c", caseId)
			.param("id", id)
			.update();
	}

	@Override
	@Transactional(readOnly = true)
	public ReviewContent read(String type, UUID id) {
		List<Item> items = new ArrayList<>();
		this.jdbc.sql("""
				select author_id, authored_as, title, body, translations::text as translations, status, published_at, created_at
				from announcements where id = :id and deleted_at is null""")
			.param("id", id)
			.query((rs, i) -> {
				StringBuilder text = new StringBuilder(rs.getString("title")).append("\n\n").append(rs.getString("body"));
				String translations = rs.getString("translations");
				if (translations != null && !translations.isBlank() && !"{}".equals(translations)) {
					text.append("\n\n").append(translations);
				}
				boolean teacher = "TEACHER".equals(rs.getString("authored_as"));
				java.time.Instant at = (rs.getTimestamp("published_at") != null) ? Rows.instant(rs, "published_at")
						: Rows.instant(rs, "created_at");
				return items.add(new Item("ANNOUNCEMENT", id, Rows.uuid(rs, "author_id"), teacher ? "TEACHER" : "SCHOOL_ADMIN",
						text.toString(), rs.getString("status"), List.of(), at, true));
			})
			.list();
		return ReviewContent.text(items);
	}

}
