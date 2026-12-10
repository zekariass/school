package com.nemaz.school.moderation.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.moderation.AutomatedFlags;
import com.nemaz.school.moderation.CaseBoundReads;
import com.nemaz.school.moderation.ReasonCodes;
import com.nemaz.school.moderation.TargetRef;
import com.nemaz.school.moderation.application.CaseRows.CaseRow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link AutomatedFlags} and {@link CaseBoundReads} (M27a). An automated flag opens a case of source AUTOMATED at HIGH priority in
 * the queue of its target (PLATFORM without a school, or when the subject oversees the school), holds the target as evidence and
 * alerts the leads once, exactly as a HIGH report would; an open case of the target is raised to HIGH instead. The flag's reason
 * code is in the audit row ({@code moderation.case.flag}); nothing else, never text.
 */
@Service
class AutomatedFlagService implements AutomatedFlags, CaseBoundReads {

	private final JdbcClient jdbc;

	private final TargetRegistry registry;

	private final PeopleLookup people;

	private final CaseAccess access;

	private final ModerationNotifier notifier;

	private final AuditLog audit;

	private final Clock clock;

	AutomatedFlagService(JdbcClient jdbc, TargetRegistry registry, PeopleLookup people, CaseAccess access, ModerationNotifier notifier,
			AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.registry = registry;
		this.people = people;
		this.access = access;
		this.notifier = notifier;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	@Transactional
	public boolean flag(String targetType, UUID targetId, String reasonCode) {
		String reason = ReasonCodes.ALL.contains(reasonCode) ? reasonCode : ReasonCodes.OTHER;
		TargetRef ref = this.registry.describe(targetType, targetId).orElse(null);
		if (ref == null) {
			return false;
		}
		AdvisoryLocks.acquire(this.jdbc, "moderation.case:" + ref.type() + ":" + ref.id() + ":"
				+ ((ref.schoolId() == null) ? "platform" : ref.schoolId()));
		Timestamp now = Timestamp.from(this.clock.instant().truncatedTo(ChronoUnit.MICROS));
		CaseRow existing = this.jdbc.sql("select " + CaseRows.COLUMNS + " from moderation_cases c where c.target_type = :t"
				+ " and c.target_id = :id and c.status in ('OPEN', 'ASSIGNED')")
			.param("t", ref.type())
			.param("id", ref.id())
			.query(CaseRows::caseRow)
			.optional()
			.orElse(null);
		UUID caseId;
		boolean created;
		if (existing != null) {
			caseId = existing.id();
			created = false;
			if (CaseRows.rank(existing.priority()) < CaseRows.rank("HIGH")) {
				this.jdbc.sql("update moderation_cases set priority = 'HIGH', updated_at = :now where id = :id")
					.param("now", now)
					.param("id", caseId)
					.update();
			}
		}
		else {
			caseId = Ids.newId();
			created = true;
			boolean platform = ref.schoolId() == null
					|| (ref.subjectUserId() != null && this.people.isOversight(ref.subjectUserId(), ref.schoolId()));
			this.jdbc.sql("""
					insert into moderation_cases (id, school_id, queue, target_type, target_id, subject_user_id, source, priority,
					       created_at, updated_at)
					values (:id, :school, :queue, :type, :target, :subject, 'AUTOMATED', 'HIGH', :now, :now)""")
				.param("id", caseId)
				.param("school", ref.schoolId())
				.param("queue", platform ? "PLATFORM" : "SCHOOL")
				.param("type", ref.type())
				.param("target", ref.id())
				.param("subject", ref.subjectUserId())
				.param("now", now)
				.update();
			this.registry.moderationTarget(ref.type()).ifPresent((t) -> t.hold(ref.type(), ref.id(), caseId));
		}
		boolean alerted = this.jdbc.sql("select lead_alerted_at is not null from moderation_cases where id = :id")
			.param("id", caseId)
			.query(Boolean.class)
			.single();
		if (!alerted) {
			this.jdbc.sql("update moderation_cases set lead_alerted_at = :now where id = :id").param("now", now).param("id", caseId).update();
			this.notifier.alertLeads(caseId, ref.schoolId(), (ref.subjectUserId() != null) ? Set.of(ref.subjectUserId()) : Set.of());
		}
		this.audit.record(AuditEntry.of("moderation.case.flag", AuditOutcome.SUCCESS)
			.target("moderation_case", caseId)
			.school(ref.schoolId())
			.metadata("targetType", ref.type())
			.metadata("reason", reason)
			.metadata("created", created));
		return created;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<OpenCase> workableOpenCase(CurrentUser user, UUID caseId) {
		if (caseId == null) {
			return Optional.empty();
		}
		// never through the throwing CaseAccess.workable: an exception crossing a transactional bean would mark the caller's
		// transaction rollback-only even when it is handled
		CaseRow row = this.access.find(caseId);
		if (row == null || !this.access.canWorkQueue(user, row) || this.access.conflicted(user.userId(), row)
				|| !this.access.featureEnabled(row.schoolId())) {
			return Optional.empty();
		}
		// an escalated case stays readable for the safeguarding leads who now hold its incident
		boolean escalatedForLead = "ESCALATED".equals(row.status()) && this.access.isLead(user, row);
		if (!row.open() && !escalatedForLead) {
			return Optional.empty();
		}
		return Optional.of(new OpenCase(row.id(), row.targetType(), row.targetId(), row.schoolId(), row.queue()));
	}

}
