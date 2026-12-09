package com.nemaz.school.idcards.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.academic.ClassMemberships;
import com.nemaz.school.academic.ClassMemberships.StudentClass;
import com.nemaz.school.attendance.AttendanceCredentials;
import com.nemaz.school.attendance.AttendanceCredentials.IssuedCardCredential;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.idcards.application.IdCardModels.CardReason;
import com.nemaz.school.idcards.application.IdCardModels.IdCardSheet;
import com.nemaz.school.idcards.application.IdCardModels.IdCardSheetItem;
import com.nemaz.school.idcards.application.IdCardModels.IdCardSheetRequest;
import com.nemaz.school.idcards.application.IdCardModels.IdCardSheetSkip;
import com.nemaz.school.idcards.application.IdCardModels.IdCardView;
import com.nemaz.school.idcards.application.IdCardModels.IssueIdCardRequest;
import com.nemaz.school.idcards.application.IdCardModels.IssuedIdCard;
import com.nemaz.school.idcards.application.IdCardModels.IdCardPrintedRequest;
import com.nemaz.school.idcards.application.IdCardModels.IdCardPrintedResult;
import com.nemaz.school.idcards.application.IdCardModels.ReissueIdCardRequest;
import com.nemaz.school.idcards.application.IdCardModels.RevokeIdCardRequest;
import com.nemaz.school.idcards.application.IdCardModels.SetIdCardPhotoRequest;
import com.nemaz.school.idcards.application.IdCardModels.SubjectType;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The ID cards of students and staff (M35 step 3). Rules:
 * <ul>
 * <li><b>The QR is the M7e attendance credential</b> ({@link AttendanceCredentials}): a random 128-bit token, <i>never the student
 * number</i>, in the answer of the issue only (the call is deliberately not {@code @Idempotent}: the idempotency store would keep
 * the token for 24 hours), never logged, audited, put in an event or an error.</li>
 * <li><b>One live card</b> per student and per staff member (partial unique indexes). Issuing while one is live is 409
 * {@code idcard.card_exists} unless it expired (it is then closed as EXPIRED); <i>reissue</i> ends it as REPLACED (with the reason)
 * and its credential with it, then issues the new card, in one transaction. A revoked card fails at the scanner (REJECTED_REVOKED).</li>
 * <li><b>Who</b>: {@code school.idcards.manage} and the feature {@code idcards} (403 otherwise). The student reads their own cards
 * and an ACTIVE, not custody-restricted guardian their child's, through {@code /me}; nobody else (404). A card never shows a QR
 * after the issue, and nothing here is addressed by student number.</li>
 * <li><b>The photo</b> is media purpose ID_PHOTO ({@link IdCardPhotoPolicy}): a school record read through the card only, never
 * attachable to a post or any other object. The media-publication consent rule applies only if a photo were shown outside the
 * card, which it is not.</li>
 * <li><b>Printing</b>: the batch endpoint returns the cards with their tokens once and the web prints them; a server-made PDF
 * ({@code report_jobs}, U-34) is not built.</li>
 * </ul>
 */
@Service
@Transactional
public class IdCardService {

	static final String SCOPE_CARD = "CARD";

	static final int SHEET_MAX = 500;

	private static final String SELECT = """
			select c.id, c.school_id, c.subject_type, c.student_id, c.staff_id, c.template_id, c.card_no, c.photo_media_id,
			       c.credential_id, c.status, c.issued_at, c.valid_until, c.printed_at, c.revoked_at, c.revoked_reason,
			       coalesce(us.display_name, ust.display_name) as display_name, st.job_title, s.name as school_name,
			       (select ss.student_number from school_students ss where ss.school_id = c.school_id and ss.student_id = c.student_id
			        order by (ss.status in ('PENDING', 'ACTIVE')) desc, ss.created_at desc, ss.id desc limit 1) as student_number
			from id_cards c
			join schools s on s.id = c.school_id
			left join users us on us.id = c.student_id
			left join school_staff st on st.id = c.staff_id
			left join users ust on ust.id = st.user_id""";

	private final JdbcClient jdbc;

	private final IdCardAccess access;

	private final AttendanceCredentials credentials;

	private final MediaService media;

	private final ClassMemberships memberships;

	private final ClassAccess classAccess;

	private final GuardianAccess guardians;

	private final AuditLog audit;

	private final Clock clock;

	IdCardService(JdbcClient jdbc, IdCardAccess access, AttendanceCredentials credentials, MediaService media,
			ClassMemberships memberships, ClassAccess classAccess, GuardianAccess guardians, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.credentials = credentials;
		this.media = media;
		this.memberships = memberships;
		this.classAccess = classAccess;
		this.guardians = guardians;
		this.audit = audit;
		this.clock = clock;
	}

	/** The person a card is for: a student (user id) or a staff member (school_staff id). */
	private record Subject(SubjectType type, UUID id) {

		UUID studentId() {
			return (this.type == SubjectType.STUDENT) ? this.id : null;
		}

		UUID staffId() {
			return (this.type == SubjectType.STAFF) ? this.id : null;
		}

		String column() {
			return (this.type == SubjectType.STUDENT) ? "student_id" : "staff_id";
		}

	}

	// --- issue, reissue, revoke -----------------------------------------------------------------

	public IssuedIdCard issueForStudent(CurrentUser user, UUID schoolId, UUID studentId, IssueIdCardRequest r) {
		this.access.requireManage(user, schoolId);
		Subject subject = student(schoolId, studentId);
		IssueIdCardRequest request = (r != null) ? r : new IssueIdCardRequest(null, null);
		return issue(user, schoolId, subject, request.templateId(), request.photoMediaId(), false, null);
	}

	public IssuedIdCard reissueForStudent(CurrentUser user, UUID schoolId, UUID studentId, ReissueIdCardRequest r) {
		this.access.requireManage(user, schoolId);
		Subject subject = student(schoolId, studentId);
		ReissueIdCardRequest request = (r != null) ? r : new ReissueIdCardRequest(null, null, null);
		return issue(user, schoolId, subject, request.templateId(), request.photoMediaId(), true, reissueReason(request.reason()));
	}

	public IdCardView revokeForStudent(CurrentUser user, UUID schoolId, UUID studentId, RevokeIdCardRequest r) {
		this.access.requireManage(user, schoolId);
		Subject subject = knownStudent(schoolId, studentId);
		return revoke(user, schoolId, subject, r.reason());
	}

	@Transactional(readOnly = true)
	public List<IdCardView> ofStudent(CurrentUser user, UUID schoolId, UUID studentId) {
		this.access.requireManage(user, schoolId);
		knownStudent(schoolId, studentId);
		return views(SELECT + " where c.school_id = :s and c.student_id = :p order by c.issued_at desc, c.id desc limit 20", schoolId, studentId);
	}

	public IssuedIdCard issueForStaff(CurrentUser user, UUID schoolId, UUID staffId, IssueIdCardRequest r) {
		this.access.requireManage(user, schoolId);
		Subject subject = staff(schoolId, staffId);
		IssueIdCardRequest request = (r != null) ? r : new IssueIdCardRequest(null, null);
		return issue(user, schoolId, subject, request.templateId(), request.photoMediaId(), false, null);
	}

	public IssuedIdCard reissueForStaff(CurrentUser user, UUID schoolId, UUID staffId, ReissueIdCardRequest r) {
		this.access.requireManage(user, schoolId);
		Subject subject = staff(schoolId, staffId);
		ReissueIdCardRequest request = (r != null) ? r : new ReissueIdCardRequest(null, null, null);
		return issue(user, schoolId, subject, request.templateId(), request.photoMediaId(), true, reissueReason(request.reason()));
	}

	public IdCardView revokeForStaff(CurrentUser user, UUID schoolId, UUID staffId, RevokeIdCardRequest r) {
		this.access.requireManage(user, schoolId);
		Subject subject = knownStaff(schoolId, staffId);
		return revoke(user, schoolId, subject, r.reason());
	}

	@Transactional(readOnly = true)
	public List<IdCardView> ofStaff(CurrentUser user, UUID schoolId, UUID staffId) {
		this.access.requireManage(user, schoolId);
		knownStaff(schoolId, staffId);
		return views(SELECT + " where c.school_id = :s and c.staff_id = :p order by c.issued_at desc, c.id desc limit 20", schoolId, staffId);
	}

	private IdCardView revoke(CurrentUser user, UUID schoolId, Subject subject, CardReason reason) {
		AdvisoryLocks.acquire(this.jdbc, "id-card:" + subject.id());
		Live live = live(schoolId, subject);
		if (live == null) {
			throw ApiException.notFound("idcard.card_not_found");
		}
		close(schoolId, live, "REVOKED", reason, user.userId());
		return view(live.id());
	}

	// --- the batch ------------------------------------------------------------------------------

	/**
	 * Cards for a batch of students (the printing is the web's job): every ACTIVE student of {@code classId} (and/or of
	 * {@code studentIds}) without a live card gets one; with {@code replaceExisting} the others get a new one and the old ends as
	 * REPLACED. Every {@code qrPayload} is in this answer only. At most {@value #SHEET_MAX} students per call.
	 */
	public IdCardSheet sheet(CurrentUser user, UUID schoolId, IdCardSheetRequest r) {
		this.access.requireManage(user, schoolId);
		Set<UUID> ids = new LinkedHashSet<>();
		if (r.classId() == null && (r.studentIds() == null || r.studentIds().isEmpty())) {
			throw ApiException.badRequest("validation.required");
		}
		Set<UUID> classMembers = Set.of();
		if (r.classId() != null) {
			ClassRef ref = this.classAccess.find(r.classId()).filter((c) -> c.schoolId().equals(schoolId)).orElseThrow(() -> ApiException.notFound("class.not_found"));
			if (ref.archived()) {
				throw ApiException.conflict("class.archived");
			}
			classMembers = this.memberships.activeStudentIds(r.classId());
		}
		if (r.studentIds() == null || r.studentIds().isEmpty()) {
			ids.addAll(classMembers);
		}
		else {
			if (r.classId() != null && !classMembers.containsAll(r.studentIds())) {
				throw ApiException.conflict("idcard.student_not_in_class");
			}
			ids.addAll(r.studentIds());
		}
		if (ids.size() > SHEET_MAX) {
			throw ApiException.badRequest("idcard.sheet_too_large", SHEET_MAX);
		}
		boolean replace = Boolean.TRUE.equals(r.replaceExisting());
		Map<UUID, String> names = names(ids);
		List<UUID> ordered = new ArrayList<>(ids);
		ordered.sort(Comparator.comparing((UUID id) -> names.getOrDefault(id, "").toLowerCase()).thenComparing(Comparator.naturalOrder()));
		List<IdCardSheetItem> items = new ArrayList<>();
		List<IdCardSheetSkip> skipped = new ArrayList<>();
		for (UUID studentId : ordered) {
			Subject subject = student(schoolId, studentId);
			AdvisoryLocks.acquire(this.jdbc, "id-card:" + studentId);
			Live live = live(schoolId, subject);
			if (live != null && !live.expired(this.access.today(schoolId)) && !replace) {
				skipped.add(new IdCardSheetSkip(studentId, "ALREADY_ISSUED"));
				continue;
			}
			IssuedIdCard issued = issue(user, schoolId, subject, r.templateId(), null, replace, CardReason.REPLACED);
			items.add(new IdCardSheetItem(studentId, issued.card(), issued.qrPayload()));
		}
		this.audit.record(AuditEntry.of("idcard.sheet", AuditOutcome.SUCCESS)
			.target("school", schoolId)
			.school(schoolId)
			.metadata("classId", (r.classId() != null) ? r.classId().toString() : null)
			.metadata("issued", items.size())
			.metadata("skipped", skipped.size()));
		return new IdCardSheet(items, skipped);
	}

	/** Notes that the cards were printed (an ACTIVE card only, once): {@code printed_at}. */
	public IdCardPrintedResult markPrinted(CurrentUser user, UUID schoolId, IdCardPrintedRequest r) {
		this.access.requireManage(user, schoolId);
		int marked = this.jdbc.sql("""
				update id_cards set printed_at = :now, updated_at = now(), version = version + 1
				where school_id = :s and id in (:ids) and status = 'ACTIVE' and printed_at is null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("s", schoolId)
			.param("ids", r.cardIds())
			.update();
		this.audit.record(AuditEntry.of("idcard.printed", AuditOutcome.SUCCESS).target("school", schoolId).school(schoolId).metadata("cards", marked));
		return new IdCardPrintedResult(marked);
	}

	// --- the school's list, one card, the photo -------------------------------------------------

	/** The school's cards, newest first, keyset paged; {@code state}: ACTIVE, EXPIRED, REPLACED or REVOKED. */
	@Transactional(readOnly = true)
	public CursorPage<IdCardView> list(CurrentUser user, UUID schoolId, SubjectType type, String state, String cursor, Integer limit) {
		this.access.requireManage(user, schoolId);
		StringBuilder where = new StringBuilder(" where c.school_id = :s");
		if (type != null) {
			where.append(" and c.subject_type = '").append(type.name()).append('\'');
		}
		if (state != null) {
			switch (state) {
				case "ACTIVE" -> where.append(" and c.status = 'ACTIVE' and (c.valid_until is null or c.valid_until >= :today)");
				case "EXPIRED" -> where.append(" and (c.status = 'EXPIRED' or (c.status = 'ACTIVE' and c.valid_until < :today))");
				case "REPLACED", "REVOKED" -> where.append(" and c.status = '").append(state).append('\'');
				default -> throw ApiException.badRequest("validation.invalid");
			}
		}
		int pageSize = Cursors.clampLimit(limit);
		Instant afterAt = null;
		UUID afterId = null;
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				afterAt = Instant.parse(parts.get(0));
				afterId = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<IdCardView> rows = this.jdbc.sql(SELECT + where + """

				  and (cast(:at as timestamptz) is null or (c.issued_at, c.id) < (cast(:at as timestamptz), cast(:id as uuid)))
				order by c.issued_at desc, c.id desc limit :n""")
			.param("s", schoolId)
			.param("today", this.access.today(schoolId))
			.param("at", (afterAt != null) ? Timestamp.from(afterAt) : null)
			.param("id", afterId)
			.param("n", pageSize + 1)
			.query((rs, i) -> raw(rs))
			.list()
			.stream()
			.map((raw) -> raw.view(this.access.today(schoolId)))
			.toList();
		return CursorPage.fromOverfetch(withClasses(rows), pageSize, (v) -> Cursors.encode(v.issuedAt().toString(), v.id().toString()));
	}

	@Transactional(readOnly = true)
	public IdCardView get(CurrentUser user, UUID schoolId, UUID cardId) {
		this.access.requireManage(user, schoolId);
		List<IdCardView> found = views(SELECT + " where c.school_id = :s and c.id = :p", schoolId, cardId);
		if (found.isEmpty()) {
			throw ApiException.notFound("idcard.card_not_found");
		}
		return found.getFirst();
	}

	/** Sets or removes the photo of a live card (the QR and the card stay). 409 {@code idcard.card_not_active} for a card that ended. */
	public IdCardView setPhoto(CurrentUser user, UUID schoolId, UUID cardId, SetIdCardPhotoRequest r) {
		this.access.requireManage(user, schoolId);
		Live card = this.jdbc.sql("select id, credential_id, photo_media_id, valid_until, status from id_cards where id = :id and school_id = :s for update")
			.param("id", cardId)
			.param("s", schoolId)
			.query((rs, i) -> new Live(Rows.uuid(rs, "id"), Rows.uuid(rs, "credential_id"), Rows.uuid(rs, "photo_media_id"),
					Rows.date(rs, "valid_until"), rs.getString("status")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("idcard.card_not_found"));
		if (!"ACTIVE".equals(card.status())) {
			throw ApiException.conflict("idcard.card_not_active");
		}
		if (r.mediaId() != null) {
			this.media.requireAttachable(r.mediaId(), MediaPurpose.ID_PHOTO, MediaContext.school(schoolId), user);
		}
		this.jdbc.sql("update id_cards set photo_media_id = :m, updated_at = now(), version = version + 1 where id = :id")
			.param("m", r.mediaId())
			.param("id", cardId)
			.update();
		discardIfUnused(card.photoMediaId());
		this.audit.record(AuditEntry.of("idcard.photo", AuditOutcome.SUCCESS)
			.target("id_card", cardId)
			.school(schoolId)
			.metadata("removed", r.mediaId() == null));
		return view(cardId);
	}

	// --- reading one's own cards ----------------------------------------------------------------

	/** The caller's own cards (as a student, as a staff member), newest first, of the schools that have the feature. */
	@Transactional(readOnly = true)
	public List<IdCardView> mine(CurrentUser user) {
		return views(SELECT + " where (c.student_id = :p or st.user_id = :p) order by c.issued_at desc, c.id desc limit 20", null, user.userId())
			.stream()
			.filter((v) -> this.access.enabled(v.schoolId()))
			.toList();
	}

	/** A guardian's child's cards (ACTIVE, not custody-restricted link): 404 {@code student.not_found} for everybody else. */
	@Transactional(readOnly = true)
	public List<IdCardView> ofChild(CurrentUser user, UUID studentId) {
		if (!this.guardians.isActiveGuardian(user.userId(), studentId)) {
			throw ApiException.notFound("student.not_found");
		}
		return views(SELECT + " where c.student_id = :p order by c.issued_at desc, c.id desc limit 20", null, studentId).stream()
			.filter((v) -> this.access.enabled(v.schoolId()))
			.toList();
	}

	// --- departures (called by IdCardDeparture) -------------------------------------------------

	/** Revokes every live card of a student who left (and its credential); idempotent. Returns how many. */
	int revokeStudentCards(UUID schoolId, UUID studentId, CardReason reason, UUID actorId) {
		return revokeAll(schoolId, new Subject(SubjectType.STUDENT, studentId), reason, actorId);
	}

	int revokeStaffCards(UUID schoolId, UUID staffId, CardReason reason, UUID actorId) {
		return revokeAll(schoolId, new Subject(SubjectType.STAFF, staffId), reason, actorId);
	}

	private int revokeAll(UUID schoolId, Subject subject, CardReason reason, UUID actorId) {
		AdvisoryLocks.acquire(this.jdbc, "id-card:" + subject.id());
		Live live = live(schoolId, subject);
		if (live == null) {
			return 0;
		}
		close(schoolId, live, "REVOKED", reason, actorId);
		return 1;
	}

	// --- internals ------------------------------------------------------------------------------

	private IssuedIdCard issue(CurrentUser user, UUID schoolId, Subject subject, UUID templateId, UUID photoMediaId, boolean replaceLive,
			CardReason replaceReason) {
		AdvisoryLocks.acquire(this.jdbc, "id-card:" + subject.id());
		LocalDate today = this.access.today(schoolId);
		Live live = live(schoolId, subject);
		if (live != null) {
			if (replaceLive) {
				close(schoolId, live, "REPLACED", (replaceReason != null) ? replaceReason : CardReason.REPLACED, user.userId());
			}
			else if (live.expired(today)) {
				this.jdbc.sql("update id_cards set status = 'EXPIRED', updated_at = now(), version = version + 1 where id = :id")
					.param("id", live.id())
					.update();
			}
			else {
				throw ApiException.conflict("idcard.card_exists");
			}
		}
		Template template = template(schoolId, templateId, subject.type());
		UUID photo = photoMediaId;
		if (photo != null) {
			this.media.requireAttachable(photo, MediaPurpose.ID_PHOTO, MediaContext.school(schoolId), user);
		}
		else if (template.showsPhoto()) {
			photo = this.jdbc.sql("""
					select photo_media_id from id_cards where school_id = :s and %s = :p and photo_media_id is not null
					order by issued_at desc, id desc limit 1""".formatted(subject.column()))
				.param("s", schoolId)
				.param("p", subject.id())
				.query(UUID.class)
				.optional()
				.orElse(null);
		}
		UUID cardId = Ids.newId();
		LocalDate validUntil = today.plusMonths(template.validityMonths());
		Instant issuedAt = this.clock.instant();
		this.jdbc.sql("""
				insert into id_cards (id, school_id, subject_type, student_id, staff_id, template_id, card_no, photo_media_id, status, issued_by,
				                      issued_at, valid_until)
				values (:id, :s, :type, :student, :staff, :template, :no, :photo, 'ACTIVE', :by, :at, :until)""")
			.param("id", cardId)
			.param("s", schoolId)
			.param("type", subject.type().name())
			.param("student", subject.studentId())
			.param("staff", subject.staffId())
			.param("template", template.id())
			.param("no", nextCardNo(schoolId))
			.param("photo", photo)
			.param("by", user.userId())
			.param("at", Timestamp.from(issuedAt))
			.param("until", validUntil)
			.update();
		String token = null;
		if (template.showsQr()) {
			Instant expires = validUntil.plusDays(1).atStartOfDay(this.access.zoneOf(schoolId)).toInstant();
			IssuedCardCredential issued = this.credentials.issueForCard(schoolId, cardId, subject.studentId(), subject.staffId(), expires,
					user.userId());
			token = issued.token();
			this.jdbc.sql("update id_cards set credential_id = :c where id = :id").param("c", issued.credentialId()).param("id", cardId).update();
		}
		this.audit.record(AuditEntry.of("idcard.issue", AuditOutcome.SUCCESS)
			.target("id_card", cardId)
			.school(schoolId)
			.metadata("subjectType", subject.type().name())
			.metadata("studentId", (subject.studentId() != null) ? subject.studentId().toString() : null)
			.metadata("staffId", (subject.staffId() != null) ? subject.staffId().toString() : null)
			.metadata("templateId", template.id().toString())
			.metadata("replaced", live != null && replaceLive)
			.metadata("validUntil", validUntil.toString()));
		return new IssuedIdCard(view(cardId), token);
	}

	/** Ends a live card ({@code status} REPLACED or REVOKED) and its credential, with the reason. */
	private void close(UUID schoolId, Live live, String status, CardReason reason, UUID actorId) {
		this.jdbc.sql("""
				update id_cards set status = :status, revoked_at = :now, revoked_by = :by, revoked_reason = :reason, updated_at = now(),
				       version = version + 1 where id = :id""")
			.param("status", status)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("by", actorId)
			.param("reason", reason.name())
			.param("id", live.id())
			.update();
		if (live.credentialId() != null) {
			this.credentials.revoke(schoolId, live.credentialId(), credentialReason(reason), actorId);
		}
		this.audit.record(AuditEntry.of("idcard." + (status.equals("REPLACED") ? "replace" : "revoke"), AuditOutcome.SUCCESS)
			.actor(actorId)
			.target("id_card", live.id())
			.school(schoolId)
			.metadata("reason", reason.name()));
	}

	static AttendanceCredentials.Reason credentialReason(CardReason reason) {
		return switch (reason) {
			case LOST -> AttendanceCredentials.Reason.LOST;
			case DAMAGED, REPLACED -> AttendanceCredentials.Reason.REPLACED;
			case LEFT_SCHOOL, TRANSFERRED -> AttendanceCredentials.Reason.LEFT_SCHOOL;
			case SUSPECTED_COPY -> AttendanceCredentials.Reason.SUSPECTED_COPY;
			case OTHER -> AttendanceCredentials.Reason.OTHER;
		};
	}

	private static CardReason reissueReason(CardReason reason) {
		CardReason why = (reason != null) ? reason : CardReason.REPLACED;
		if (why == CardReason.LEFT_SCHOOL || why == CardReason.TRANSFERRED) {
			throw ApiException.badRequest("idcard.invalid_reason");
		}
		return why;
	}

	private record Live(UUID id, UUID credentialId, UUID photoMediaId, LocalDate validUntil, String status) {

		boolean expired(LocalDate today) {
			return this.validUntil != null && this.validUntil.isBefore(today);
		}

	}

	private Live live(UUID schoolId, Subject subject) {
		return this.jdbc.sql("select id, credential_id, photo_media_id, valid_until, status from id_cards where school_id = :s and "
				+ subject.column() + " = :p and status = 'ACTIVE' for update")
			.param("s", schoolId)
			.param("p", subject.id())
			.query((rs, i) -> new Live(Rows.uuid(rs, "id"), Rows.uuid(rs, "credential_id"), Rows.uuid(rs, "photo_media_id"),
					Rows.date(rs, "valid_until"), rs.getString("status")))
			.optional()
			.orElse(null);
	}

	private record Template(UUID id, boolean showsPhoto, boolean showsQr, int validityMonths) {
	}

	/** The template named, or the school's newest active one of the subject's type. */
	private Template template(UUID schoolId, UUID templateId, SubjectType type) {
		if (templateId != null) {
			Map<String, Object> row = this.jdbc.sql("select id, subject_type, shows_photo, shows_qr, validity_months, is_active from id_card_templates where id = :id and school_id = :s")
				.param("id", templateId)
				.param("s", schoolId)
				.query((rs, i) -> {
					Map<String, Object> m = new HashMap<>();
					m.put("id", Rows.uuid(rs, "id"));
					m.put("type", rs.getString("subject_type"));
					m.put("photo", rs.getBoolean("shows_photo"));
					m.put("qr", rs.getBoolean("shows_qr"));
					m.put("months", rs.getInt("validity_months"));
					m.put("active", rs.getBoolean("is_active"));
					return m;
				})
				.optional()
				.orElseThrow(() -> ApiException.notFound("idcard.template_not_found"));
			if (!type.name().equals(row.get("type"))) {
				throw ApiException.conflict("idcard.template_mismatch");
			}
			if (!(Boolean) row.get("active")) {
				throw ApiException.conflict("idcard.template_inactive");
			}
			return new Template((UUID) row.get("id"), (Boolean) row.get("photo"), (Boolean) row.get("qr"), (Integer) row.get("months"));
		}
		return this.jdbc.sql("""
				select id, shows_photo, shows_qr, validity_months from id_card_templates
				where school_id = :s and subject_type = :t and is_active order by created_at desc, id desc limit 1""")
			.param("s", schoolId)
			.param("t", type.name())
			.query((rs, i) -> new Template(Rows.uuid(rs, "id"), rs.getBoolean("shows_photo"), rs.getBoolean("shows_qr"),
					rs.getInt("validity_months")))
			.optional()
			.orElseThrow(() -> ApiException.conflict("idcard.template_required"));
	}

	/** The next card number of the school ({@code ID-000042}), from a locked counter row; never reused. */
	private String nextCardNo(UUID schoolId) {
		this.jdbc.sql("insert into student_number_counters (school_id, scope_key) values (:s, :k) on conflict do nothing")
			.param("s", schoolId)
			.param("k", SCOPE_CARD)
			.update();
		long next = this.jdbc.sql("select next_value from student_number_counters where school_id = :s and scope_key = :k for update")
			.param("s", schoolId)
			.param("k", SCOPE_CARD)
			.query(Long.class)
			.single();
		this.jdbc.sql("update student_number_counters set next_value = :n where school_id = :s and scope_key = :k")
			.param("n", next + 1)
			.param("s", schoolId)
			.param("k", SCOPE_CARD)
			.update();
		return String.format("ID-%06d", next);
	}

	private Subject student(UUID schoolId, UUID studentId) {
		Subject subject = knownStudent(schoolId, studentId);
		boolean active = this.jdbc.sql("select exists (select 1 from school_students where school_id = :s and student_id = :st and status = 'ACTIVE')")
			.param("s", schoolId)
			.param("st", studentId)
			.query(Boolean.class)
			.single();
		if (!active) {
			throw ApiException.conflict("idcard.person_not_active");
		}
		return subject;
	}

	private Subject knownStudent(UUID schoolId, UUID studentId) {
		boolean known = this.jdbc.sql("select exists (select 1 from school_students where school_id = :s and student_id = :st)")
			.param("s", schoolId)
			.param("st", studentId)
			.query(Boolean.class)
			.single();
		if (!known) {
			throw ApiException.notFound("student.not_found");
		}
		return new Subject(SubjectType.STUDENT, studentId);
	}

	private Subject staff(UUID schoolId, UUID staffId) {
		Subject subject = knownStaff(schoolId, staffId);
		boolean active = this.jdbc.sql("select exists (select 1 from school_staff where id = :id and school_id = :s and status = 'ACTIVE')")
			.param("id", staffId)
			.param("s", schoolId)
			.query(Boolean.class)
			.single();
		if (!active) {
			throw ApiException.conflict("idcard.person_not_active");
		}
		return subject;
	}

	private Subject knownStaff(UUID schoolId, UUID staffId) {
		boolean known = this.jdbc.sql("select exists (select 1 from school_staff where id = :id and school_id = :s)")
			.param("id", staffId)
			.param("s", schoolId)
			.query(Boolean.class)
			.single();
		if (!known) {
			throw ApiException.notFound("idcard.staff_not_found");
		}
		return new Subject(SubjectType.STAFF, staffId);
	}

	/** Discards a photo no card refers to any more (media of purpose ID_PHOTO has no other owner). */
	void discardIfUnused(UUID mediaId) {
		if (mediaId == null) {
			return;
		}
		boolean used = this.jdbc.sql("select exists (select 1 from id_cards where photo_media_id = :m)")
			.param("m", mediaId)
			.query(Boolean.class)
			.single();
		if (!used) {
			this.media.discard(mediaId);
		}
	}

	private Map<UUID, String> names(Set<UUID> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		Map<UUID, String> names = new HashMap<>();
		this.jdbc.sql("select id, display_name from users where id in (:ids)")
			.param("ids", ids)
			.query((rs, i) -> {
				names.put(Rows.uuid(rs, "id"), rs.getString("display_name"));
				return 0;
			})
			.list();
		return names;
	}

	// --- views ----------------------------------------------------------------------------------

	private IdCardView view(UUID cardId) {
		return views(SELECT + " where c.id = :p", null, cardId).getFirst();
	}

	/** Cards by a query with {@code :p} (the person or card) and, when a school is given, {@code :s}. */
	private List<IdCardView> views(String sql, UUID schoolId, UUID param) {
		var spec = this.jdbc.sql(sql).param("p", param);
		if (schoolId != null) {
			spec = spec.param("s", schoolId);
		}
		Map<UUID, LocalDate> todays = new HashMap<>();
		List<IdCardView> views = spec.query((rs, i) -> raw(rs))
			.list()
			.stream()
			.map((raw) -> raw.view(todays.computeIfAbsent(raw.schoolId(), this.access::today)))
			.toList();
		return withClasses(views);
	}

	private List<IdCardView> withClasses(List<IdCardView> views) {
		List<UUID> students = views.stream().map(IdCardView::studentId).filter(java.util.Objects::nonNull).distinct().toList();
		if (students.isEmpty()) {
			return views;
		}
		// the classes shown on a card are those of the school that issued it
		Map<UUID, Map<UUID, List<StudentClass>>> classesBySchool = new java.util.HashMap<>();
		for (UUID schoolId : views.stream().filter((v) -> v.studentId() != null).map(IdCardView::schoolId).distinct().toList()) {
			List<UUID> ofSchool = views.stream()
				.filter((v) -> v.studentId() != null && schoolId.equals(v.schoolId()))
				.map(IdCardView::studentId)
				.distinct()
				.toList();
			classesBySchool.put(schoolId, this.memberships.activeClassesOf(schoolId, ofSchool));
		}
		return views.stream()
			.map((v) -> (v.studentId() == null) ? v : new IdCardView(v.id(), v.subjectType(), v.studentId(), v.staffId(), v.schoolId(),
					v.schoolName(), v.templateId(), v.cardNo(), v.displayName(), v.studentNumber(),
					classesBySchool.getOrDefault(v.schoolId(), Map.of()).getOrDefault(v.studentId(), List.of()).stream().map(StudentClass::name).sorted().toList(), v.jobTitle(),
					v.photoMediaId(), v.state(), v.hasQr(), v.issuedAt(), v.validUntil(), v.printedAt(), v.revokedAt(), v.revokedReason()))
			.toList();
	}

	private record Raw(UUID id, UUID schoolId, String subjectType, UUID studentId, UUID staffId, UUID templateId, String cardNo,
			UUID photoMediaId, UUID credentialId, String status, Instant issuedAt, LocalDate validUntil, Instant printedAt,
			Instant revokedAt, String revokedReason, String displayName, String jobTitle, String schoolName, String studentNumber) {

		IdCardView view(LocalDate today) {
			String state = ("ACTIVE".equals(this.status) && this.validUntil != null && this.validUntil.isBefore(today)) ? "EXPIRED"
					: this.status;
			return new IdCardView(this.id, SubjectType.valueOf(this.subjectType), this.studentId, this.staffId, this.schoolId,
					this.schoolName, this.templateId, this.cardNo, (this.displayName != null) ? this.displayName : "", this.studentNumber,
					List.of(), this.jobTitle, this.photoMediaId, state, this.credentialId != null, this.issuedAt, this.validUntil,
					this.printedAt, this.revokedAt, this.revokedReason);
		}

	}

	private static Raw raw(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new Raw(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), rs.getString("subject_type"), Rows.uuid(rs, "student_id"),
				Rows.uuid(rs, "staff_id"), Rows.uuid(rs, "template_id"), rs.getString("card_no"), Rows.uuid(rs, "photo_media_id"),
				Rows.uuid(rs, "credential_id"), rs.getString("status"), Rows.instant(rs, "issued_at"), Rows.date(rs, "valid_until"),
				Rows.instant(rs, "printed_at"), Rows.instant(rs, "revoked_at"), rs.getString("revoked_reason"),
				rs.getString("display_name"), rs.getString("job_title"), rs.getString("school_name"), rs.getString("student_number"));
	}

}
