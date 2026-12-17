package com.nemaz.school.governance.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.IdentityVerification;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.governance.application.RequestModels.ActingAs;
import com.nemaz.school.governance.application.RequestModels.Approval;
import com.nemaz.school.governance.application.RequestModels.Archive;
import com.nemaz.school.governance.application.RequestModels.CreateRequest;
import com.nemaz.school.governance.application.RequestModels.Decision;
import com.nemaz.school.governance.application.RequestModels.DecisionAction;
import com.nemaz.school.governance.application.RequestModels.DecisionRequest;
import com.nemaz.school.governance.application.RequestModels.ModuleOutcome;
import com.nemaz.school.governance.application.RequestModels.MyRequest;
import com.nemaz.school.governance.application.RequestModels.Outcome;
import com.nemaz.school.governance.application.RequestModels.PlatformRequest;
import com.nemaz.school.governance.application.RequestModels.ReasonCode;
import com.nemaz.school.governance.application.RequestModels.RequestType;
import com.nemaz.school.governance.application.RequestModels.SchoolRequest;
import com.nemaz.school.governance.application.RequestModels.Status;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Data-subject requests (M21a, spec section 131; the rules are in the module README):
 * <ul>
 * <li><b>Who files:</b> a signed-in person for themself (not a school-managed child account), or a guardian for their child
 * ({@code SubjectRepresentatives}: an ACTIVE, not custody-restricted link that allows consent decisions). Anybody else gets the
 * same 404 as for an unknown person. <b>Identity:</b> the caller's sign-in must be at most
 * {@code governance.requests.reauth_minutes} old.</li>
 * <li><b>Export:</b> ready at once (no approval: it is the person's own data, which they or their guardian can already see), held
 * when a legal hold applies; downloadable for {@code governance.export.available_days}, at most
 * {@code governance.export.max_downloads} times, assembled from the modules' hooks at each download and never stored.</li>
 * <li><b>Erasure:</b> every school that holds a record of the person approves (or the platform when none does); one refusal
 * refuses the request; then {@link DataSubjectRequestProcessor} runs the hooks.</li>
 * <li><b>Legal holds:</b> a hold on the person or on one of their schools makes the request HELD (shown to the requester and
 * the schools only as "in review"); only the platform resumes it, once no hold applies.</li>
 * <li><b>Off by default:</b> while {@code governance.requests.enabled} is off nothing can be filed or downloaded.</li>
 * </ul>
 * Audit rows carry ids, the type and codes only, never content.
 */
@Service
public class DataSubjectRequestService {

	static final String REQUESTS_ENABLED = "governance.requests.enabled";

	private final JdbcClient jdbc;

	private final SchoolRecords records;

	private final GovernanceLegalHolds holds;

	private final IdentityVerification identity;

	private final ObjectProvider<PersonalDataHook> hooks;

	private final SettingsService settings;

	private final AuditLog audit;

	private final Clock clock;

	DataSubjectRequestService(JdbcClient jdbc, SchoolRecords records, GovernanceLegalHolds holds, IdentityVerification identity,
			ObjectProvider<PersonalDataHook> hooks, SettingsService settings, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.records = records;
		this.holds = holds;
		this.identity = identity;
		this.hooks = hooks;
		this.settings = settings;
		this.audit = audit;
		this.clock = clock;
	}

	boolean enabled() {
		return this.settings.getBoolean(REQUESTS_ENABLED, SettingScope.platform());
	}

	private void requireEnabled() {
		if (!enabled()) {
			throw ApiException.conflict("governance.requests_disabled");
		}
	}

	private int platformInt(String key, int fallback) {
		return this.settings.getInt(key, SettingScope.platform()).orElse(fallback);
	}

	// --- the person's side ---------------------------------------------------------------------------------------------------

	@Transactional
	public MyRequest create(CurrentUser user, CreateRequest request) {
		if (request == null || request.type() == null) {
			throw ApiException.badRequest("governance.request_invalid");
		}
		requireEnabled();
		UUID subject = (request.subjectUserId() != null) ? request.subjectUserId() : user.userId();
		ActingAs actingAs = subject.equals(user.userId()) ? ActingAs.SELF : ActingAs.GUARDIAN;
		if (actingAs == ActingAs.SELF) {
			if (this.identity.isManagedAccount(subject)) {
				// a child's school-managed account: a guardian or the school files for the child
				throw ApiException.forbidden("governance.managed_account");
			}
		}
		else if (!this.records.mayActFor(user.userId(), subject) || !this.identity.isLiveAccount(subject)) {
			throw ApiException.notFound("governance.subject_not_found");
		}
		Instant now = this.clock.instant();
		Instant signedIn = this.identity.signedInAt(user.userId(), user.sessionId()).orElse(null);
		Duration window = Duration.ofMinutes(platformInt("governance.requests.reauth_minutes", 15));
		if (signedIn == null || signedIn.isBefore(now.minus(window)) || signedIn.isAfter(now.plus(Duration.ofMinutes(1)))) {
			throw ApiException.forbidden("governance.reauthentication_required");
		}
		Set<UUID> schools = this.records.of(subject);
		boolean held = this.holds.isUserHeld(subject) || this.holds.anySchoolHeld(schools);
		Status status;
		Instant expiresAt = null;
		if (request.type() == RequestType.EXPORT) {
			status = held ? Status.HELD : Status.READY;
			expiresAt = held ? null : now.plus(Duration.ofDays(platformInt("governance.export.available_days", 7)));
		}
		else {
			status = held ? Status.HELD : Status.AWAITING_APPROVAL;
		}
		UUID id;
		try {
			id = this.jdbc.sql("""
					insert into data_subject_requests (subject_user_id, requested_by, acting_as, request_type, status, verification_method,
					                                   verified_at, expires_at, created_at, updated_at)
					values (:subject, :by, :acting, :type, :status, 'RECENT_SIGN_IN', :verified, :expires, :now, :now) returning id""")
				.param("subject", subject)
				.param("by", user.userId())
				.param("acting", actingAs.name())
				.param("type", request.type().name())
				.param("status", status.name())
				.param("verified", Timestamp.from(signedIn))
				.param("expires", (expiresAt != null) ? Timestamp.from(expiresAt) : null)
				.param("now", Timestamp.from(now))
				.query(UUID.class)
				.single();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.conflict("governance.request_already_open");
		}
		if (request.type() == RequestType.ERASURE) {
			List<UUID> approvers = schools.isEmpty() ? java.util.Collections.singletonList(null) : List.copyOf(schools);
			for (UUID school : approvers) {
				this.jdbc.sql("insert into data_subject_request_approvals (request_id, school_id) values (:id, :school)")
					.param("id", id)
					.param("school", school)
					.update();
			}
		}
		this.audit.record(AuditEntry.of("governance.request.create", AuditOutcome.SUCCESS)
			.target("data_subject_request", id)
			.metadata("type", request.type().name())
			.metadata("actingAs", actingAs.name())
			.metadata("subjectId", subject.toString())
			.metadata("status", status.name())
			.metadata("schools", schools.size()));
		return mine(user, id);
	}

	@Transactional(readOnly = true)
	public CursorPage<MyRequest> listMine(CurrentUser user, String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		UUID after = (cursor != null) ? cursorId(cursor) : null;
		List<UUID> ids = this.jdbc.sql("""
				select id from data_subject_requests where requested_by = :me and (cast(:after as uuid) is null or id < :after)
				order by id desc limit :n""")
			.param("me", user.userId())
			.param("after", after)
			.param("n", n + 1)
			.query(UUID.class)
			.list();
		List<MyRequest> rows = ids.stream().map((id) -> mine(user, id)).toList();
		return CursorPage.fromOverfetch(rows, n, (r) -> Cursors.encode(r.id().toString()));
	}

	@Transactional(readOnly = true)
	public MyRequest mine(CurrentUser user, UUID id) {
		Row row = row(id).filter((r) -> r.requestedBy().equals(user.userId()))
			.orElseThrow(() -> ApiException.notFound("governance.request_not_found"));
		Integer left = (row.type() == RequestType.EXPORT)
				? Math.max(0, platformInt("governance.export.max_downloads", 5) - row.downloadCount()) : null;
		List<String> unsupported = (row.status() == Status.COMPLETED || row.status() == Status.PARTIALLY_COMPLETED
				|| row.type() == RequestType.EXPORT) ? List.copyOf(PendingModules.PENDING.keySet()) : List.of();
		return new MyRequest(row.id(), row.type(), row.subject(), row.actingAs(), row.status().toPublic(), row.refusalCode(),
				row.expiresAt(), left, unsupported, row.createdAt(), row.completedAt());
	}

	@Transactional
	public MyRequest cancel(CurrentUser user, UUID id) {
		Row row = lock(id).filter((r) -> r.requestedBy().equals(user.userId()))
			.orElseThrow(() -> ApiException.notFound("governance.request_not_found"));
		if (row.status() != Status.AWAITING_APPROVAL && row.status() != Status.HELD && row.status() != Status.READY) {
			throw ApiException.conflict("governance.request_not_cancellable");
		}
		setStatus(id, Status.CANCELLED, null, true);
		this.audit.record(AuditEntry.of("governance.request.cancel", AuditOutcome.SUCCESS)
			.target("data_subject_request", id)
			.metadata("type", row.type().name()));
		return mine(user, id);
	}

	/**
	 * The export archive: the requester only, while READY and not expired, within the download limit; the right to act for the
	 * person and the holds are checked again (a hold placed since turns the request HELD: 409).
	 */
	@Transactional(noRollbackFor = ApiException.class)
	public Archive export(CurrentUser user, UUID id) {
		requireEnabled();
		Row row = lock(id).filter((r) -> r.requestedBy().equals(user.userId()) && r.type() == RequestType.EXPORT)
			.orElseThrow(() -> ApiException.notFound("governance.request_not_found"));
		if (row.actingAs() == ActingAs.GUARDIAN && !this.records.mayActFor(user.userId(), row.subject())) {
			throw ApiException.notFound("governance.request_not_found");
		}
		Instant now = this.clock.instant();
		if (row.status() == Status.READY && row.expiresAt() != null && !row.expiresAt().isAfter(now)) {
			setStatus(id, Status.EXPIRED, null, true);
			throw ApiException.conflict("governance.export_expired");
		}
		if (row.status() != Status.READY) {
			throw ApiException.conflict("governance.export_not_ready");
		}
		if (row.downloadCount() >= platformInt("governance.export.max_downloads", 5)) {
			throw ApiException.conflict("governance.export_download_limit");
		}
		if (this.holds.isUserHeld(row.subject()) || this.holds.anySchoolHeld(this.records.of(row.subject()))) {
			this.jdbc.sql("update data_subject_requests set status = 'HELD', expires_at = null, updated_at = :now, version = version + 1 where id = :id")
				.param("now", Timestamp.from(now))
				.param("id", id)
				.update();
			throw ApiException.conflict("governance.request_in_review");
		}
		List<ExportSection> sections = new ArrayList<>();
		DataSubject subject = new DataSubject(row.subject());
		this.hooks.orderedStream()
			.sorted(Comparator.comparing(PersonalDataHook::module))
			.map((hook) -> hook.export(subject))
			.filter((section) -> section != null && !section.isEmpty())
			.forEach(sections::add);
		this.jdbc.sql("update data_subject_requests set download_count = download_count + 1, updated_at = :now where id = :id")
			.param("now", Timestamp.from(now))
			.param("id", id)
			.update();
		this.audit.record(AuditEntry.of("governance.export.download", AuditOutcome.SUCCESS)
			.target("data_subject_request", id)
			.metadata("subjectId", row.subject().toString())
			.metadata("sections", sections.size())
			.metadata("download", row.downloadCount() + 1));
		return new Archive(id, row.subject(), now, sections, List.copyOf(PendingModules.PENDING.keySet()));
	}

	// --- the school's side ---------------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<SchoolRequest> listForSchool(UUID schoolId, boolean pendingOnly, String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		UUID after = (cursor != null) ? cursorId(cursor) : null;
		List<SchoolRequest> rows = schoolRows(schoolId, null, pendingOnly, after, n + 1);
		return CursorPage.fromOverfetch(rows, n, (r) -> Cursors.encode(r.id().toString()));
	}

	private List<SchoolRequest> schoolRows(UUID schoolId, UUID only, boolean pendingOnly, UUID after, int n) {
		return this.jdbc.sql("""
				select r.id, r.request_type, r.subject_user_id, r.requested_by, r.acting_as, r.status, r.created_at,
				       a.decision, a.reason_code, a.decided_at,
				       (select u.display_name from users u where u.id = r.subject_user_id
				          and (exists (select 1 from school_students ss where ss.school_id = a.school_id and ss.student_id = r.subject_user_id)
				            or exists (select 1 from school_staff st where st.school_id = a.school_id and st.user_id = r.subject_user_id))) as subject_name
				from data_subject_request_approvals a join data_subject_requests r on r.id = a.request_id
				where a.school_id = :school and (cast(:only as uuid) is null or r.id = :only)
				  and (not :pending or (a.decision = 'PENDING' and r.status in ('AWAITING_APPROVAL', 'HELD')))
				  and (cast(:after as uuid) is null or r.id < :after)
				order by r.id desc limit :n""")
			.param("school", schoolId)
			.param("only", only)
			.param("pending", pendingOnly)
			.param("after", after)
			.param("n", n)
			.query((rs, i) -> new SchoolRequest(rs.getObject("id", UUID.class), RequestType.valueOf(rs.getString("request_type")),
					rs.getObject("subject_user_id", UUID.class), rs.getString("subject_name"), rs.getObject("requested_by", UUID.class),
					ActingAs.valueOf(rs.getString("acting_as")), Status.valueOf(rs.getString("status")).toPublic(),
					Decision.valueOf(rs.getString("decision")), reason(rs.getString("reason_code")),
					instant(rs.getTimestamp("decided_at")), rs.getTimestamp("created_at").toInstant()))
			.list();
	}

	/** A school's decision on an erasure that touches its records. */
	@Transactional
	public SchoolRequest decideForSchool(CurrentUser user, UUID schoolId, UUID id, DecisionRequest decision) {
		if (decision == null || decision.decision() == null || decision.decision() == DecisionAction.RESUME) {
			throw ApiException.badRequest("governance.decision_invalid");
		}
		Row row = lock(id).orElseThrow(() -> ApiException.notFound("governance.request_not_found"));
		decide(user, row, schoolId, decision);
		return schoolRows(schoolId, id, false, null, 1).getFirst();
	}

	private void decide(CurrentUser user, Row row, UUID schoolId, DecisionRequest decision) {
		Decision current = this.jdbc.sql("""
				select decision from data_subject_request_approvals where request_id = :id and school_id is not distinct from :school
				for update""")
			.param("id", row.id())
			.param("school", schoolId)
			.query((rs, i) -> Decision.valueOf(rs.getString(1)))
			.optional()
			.orElseThrow(() -> ApiException.notFound("governance.request_not_found"));
		if (current != Decision.PENDING || (row.status() != Status.AWAITING_APPROVAL && row.status() != Status.HELD)) {
			throw ApiException.conflict("governance.request_already_decided");
		}
		boolean refuse = decision.decision() == DecisionAction.REFUSE;
		if (refuse && decision.reasonCode() == null) {
			throw ApiException.badRequest("governance.reason_required");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update data_subject_request_approvals set decision = :decision, reason_code = :reason, decided_by = :actor, decided_at = :now
				where request_id = :id and school_id is not distinct from :school""")
			.param("decision", refuse ? "REFUSED" : "APPROVED")
			.param("reason", refuse ? decision.reasonCode().name() : null)
			.param("actor", user.userId())
			.param("now", Timestamp.from(now))
			.param("id", row.id())
			.param("school", schoolId)
			.update();
		if (refuse) {
			setStatus(row.id(), Status.REFUSED, decision.reasonCode(), true);
		}
		else if (row.status() == Status.AWAITING_APPROVAL && allApproved(row.id())) {
			setStatus(row.id(), Status.APPROVED, null, false);
		}
		this.audit.record(AuditEntry.of("governance.request.decide", AuditOutcome.SUCCESS)
			.target("data_subject_request", row.id())
			.school(schoolId)
			.metadata("decision", refuse ? "REFUSED" : "APPROVED")
			.metadata("reasonCode", refuse ? decision.reasonCode().name() : null)
			.metadata("scope", (schoolId != null) ? "SCHOOL" : "PLATFORM"));
	}

	private boolean allApproved(UUID id) {
		return this.jdbc.sql("select bool_and(decision = 'APPROVED') from data_subject_request_approvals where request_id = :id")
			.param("id", id)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

	// --- the platform's side -------------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<PlatformRequest> listAll(Status status, String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		UUID after = (cursor != null) ? cursorId(cursor) : null;
		List<UUID> ids = this.jdbc.sql("""
				select id from data_subject_requests where (cast(:status as text) is null or status = :status)
				  and (cast(:after as uuid) is null or id < :after) order by id desc limit :n""")
			.param("status", (status != null) ? status.name() : null)
			.param("after", after)
			.param("n", n + 1)
			.query(UUID.class)
			.list();
		List<PlatformRequest> rows = ids.stream().map(this::platformView).toList();
		return CursorPage.fromOverfetch(rows, n, (r) -> Cursors.encode(r.id().toString()));
	}

	@Transactional(readOnly = true)
	public PlatformRequest platformView(UUID id) {
		Row row = row(id).orElseThrow(() -> ApiException.notFound("governance.request_not_found"));
		List<Approval> approvals = this.jdbc.sql("""
				select school_id, decision, reason_code, decided_by, decided_at from data_subject_request_approvals
				where request_id = :id order by school_id nulls first""")
			.param("id", id)
			.query((rs, i) -> new Approval(rs.getObject("school_id", UUID.class), Decision.valueOf(rs.getString("decision")),
					reason(rs.getString("reason_code")), rs.getObject("decided_by", UUID.class), instant(rs.getTimestamp("decided_at"))))
			.list();
		List<Outcome> outcomes = this.jdbc.sql("""
				select module, outcome, retained_reasons from data_subject_request_outcomes where request_id = :id order by module""")
			.param("id", id)
			.query((rs, i) -> new Outcome(rs.getString("module"), ModuleOutcome.valueOf(rs.getString("outcome")),
					reasons((String[]) rs.getArray("retained_reasons").getArray())))
			.list();
		return new PlatformRequest(row.id(), row.type(), row.subject(), row.requestedBy(), row.actingAs(), row.status(),
				row.refusalCode(), approvals, outcomes, row.attempts(), row.downloadCount(), row.expiresAt(), row.createdAt(),
				row.completedAt());
	}

	/**
	 * The platform's decision: APPROVE or REFUSE its own approval (a person no school holds a record of), REFUSE any open
	 * request, or RESUME a HELD one once no hold applies.
	 */
	@Transactional
	public PlatformRequest decideForPlatform(CurrentUser user, UUID id, DecisionRequest decision) {
		if (decision == null || decision.decision() == null) {
			throw ApiException.badRequest("governance.decision_invalid");
		}
		Row row = lock(id).orElseThrow(() -> ApiException.notFound("governance.request_not_found"));
		switch (decision.decision()) {
			case APPROVE -> decide(user, row, null, decision);
			case REFUSE -> {
				if (decision.reasonCode() == null) {
					throw ApiException.badRequest("governance.reason_required");
				}
				if (!row.status().open()) {
					throw ApiException.conflict("governance.request_already_decided");
				}
				setStatus(id, Status.REFUSED, decision.reasonCode(), true);
				this.audit.record(AuditEntry.of("governance.request.decide", AuditOutcome.SUCCESS)
					.target("data_subject_request", id)
					.metadata("decision", "REFUSED")
					.metadata("reasonCode", decision.reasonCode().name())
					.metadata("scope", "PLATFORM"));
			}
			case RESUME -> resume(row);
		}
		return platformView(id);
	}

	private void resume(Row row) {
		if (row.status() != Status.HELD) {
			throw ApiException.conflict("governance.request_not_held");
		}
		if (this.holds.isUserHeld(row.subject()) || this.holds.anySchoolHeld(this.records.of(row.subject()))) {
			throw ApiException.conflict("governance.still_held");
		}
		Instant now = this.clock.instant();
		if (row.type() == RequestType.EXPORT) {
			this.jdbc.sql("update data_subject_requests set status = 'READY', expires_at = :expires, updated_at = :now, version = version + 1 where id = :id")
				.param("expires", Timestamp.from(now.plus(Duration.ofDays(platformInt("governance.export.available_days", 7)))))
				.param("now", Timestamp.from(now))
				.param("id", row.id())
				.update();
		}
		else {
			setStatus(row.id(), allApproved(row.id()) ? Status.APPROVED : Status.AWAITING_APPROVAL, null, false);
		}
		this.audit.record(AuditEntry.of("governance.request.resume", AuditOutcome.SUCCESS)
			.target("data_subject_request", row.id())
			.metadata("type", row.type().name()));
	}

	// --- rows ----------------------------------------------------------------------------------------------------------------

	record Row(UUID id, UUID subject, UUID requestedBy, ActingAs actingAs, RequestType type, Status status, ReasonCode refusalCode,
			Instant expiresAt, int downloadCount, int attempts, Instant createdAt, Instant completedAt) {
	}

	private static final String SELECT = """
			select id, subject_user_id, requested_by, acting_as, request_type, status, refusal_code, expires_at, download_count, attempts,
			       created_at, completed_at
			from data_subject_requests where id = :id""";

	java.util.Optional<Row> row(UUID id) {
		return this.jdbc.sql(SELECT).param("id", id).query((rs, i) -> row(rs)).optional();
	}

	java.util.Optional<Row> lock(UUID id) {
		return this.jdbc.sql(SELECT + " for update").param("id", id).query((rs, i) -> row(rs)).optional();
	}

	private static Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new Row(rs.getObject("id", UUID.class), rs.getObject("subject_user_id", UUID.class),
				rs.getObject("requested_by", UUID.class), ActingAs.valueOf(rs.getString("acting_as")),
				RequestType.valueOf(rs.getString("request_type")), Status.valueOf(rs.getString("status")),
				reason(rs.getString("refusal_code")), instant(rs.getTimestamp("expires_at")), rs.getInt("download_count"),
				rs.getInt("attempts"), rs.getTimestamp("created_at").toInstant(), instant(rs.getTimestamp("completed_at")));
	}

	void setStatus(UUID id, Status status, ReasonCode refusal, boolean finished) {
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update data_subject_requests set status = :status, refusal_code = :refusal,
				  completed_at = case when :finished then :now else completed_at end,
				  expires_at = case when :status = 'READY' then expires_at else null end,
				  updated_at = :now, version = version + 1 where id = :id""")
			.param("status", status.name())
			.param("refusal", (refusal != null) ? refusal.name() : null)
			.param("finished", finished)
			.param("now", Timestamp.from(now))
			.param("id", id)
			.update();
	}

	private static ReasonCode reason(String code) {
		return (code != null) ? ReasonCode.valueOf(code) : null;
	}

	private static Instant instant(Timestamp ts) {
		return (ts != null) ? ts.toInstant() : null;
	}

	private static List<RetainedReason> reasons(String[] codes) {
		List<RetainedReason> list = new ArrayList<>();
		for (String code : codes) {
			list.add(RetainedReason.valueOf(code));
		}
		return list;
	}

	private static UUID cursorId(String cursor) {
		try {
			return UUID.fromString(Cursors.decode(cursor, 1).getFirst());
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

}
