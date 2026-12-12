package com.nemaz.school.tutoring.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutoring.application.GroupModels.AgeGroup;
import com.nemaz.school.tutoring.application.GroupModels.ClassStatus;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupModels.SessionStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The rows of group classes (M47): classes, sections, sessions, enrolments, the tutor's and the learner's time blocks and the refunds of
 * enrolments. Every status change goes through {@link #move(Section, SectionStatus, Instant, String, Object...)} or
 * {@link #move(Enrolment, EnrolmentStatus, Instant, String, Object...)}, which check {@link GroupMoney#mayMove} (409
 * {@code tutoring.invalid_state} otherwise) on a row the caller locked; the database triggers refuse the same moves. Nothing here decides
 * who may act.
 */
@Component
class GroupStore {

	/** The source type of a group session's block of the tutor's time (and of an enrolment's block of a learner's). */
	static final String TUTOR_BLOCK_SOURCE = "GROUP_SESSION";

	static final String LEARNER_BLOCK_SOURCE = "GROUP_ENROLMENT";

	/** The source type of the learner blocks of an accepted place of a HOME time (M47d). */
	static final String PLACE_BLOCK_SOURCE = "GROUP_PLACE";

	/** The learner's no-overlap rule over individual lessons and group sessions. */
	static final String LEARNER_BLOCK_OVERLAP = "ex_tutoring_learner_blocks_overlap";

	private final JdbcClient jdbc;

	GroupStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	// --- rows ----------------------------------------------------------------------------------------

	record GroupClass(UUID id, UUID tutorId, String title, String description, UUID subjectId, List<AgeGroup> ageGroups, String mediaFormat, Long priceMinor,
			String currencyCode, String countryCode, int sessionMinutes, int minLearners, int maxLearners, UUID imageMediaId, ClassStatus status,
			Instant submittedAt, Instant publishedAt, Instant erasedAt, Instant createdAt, String deliveryMode, UUID areaId, int contentRev,
			Integer approvedRev, String reasonCode, Instant reviewedAt, UUID approvedImageMediaId) {

		/** A HOME class (M47d): no classroom, no money; its families request places. */
		boolean home() {
			return "HOME".equals(this.deliveryMode);
		}

		@Override
		public String toString() {
			return "GroupClass[id=" + this.id + ", status=" + this.status + ", title=redacted]";
		}

	}

	record Section(UUID id, UUID classId, UUID tutorId, int dayOfWeek, LocalTime startTime, String timeZone, LocalDate firstSessionOn, int sessionCount,
			Instant enrolmentDeadline, Instant deadlineMovedAt, Long priceMinor, String currencyCode, String countryCode, String mediaFormat,
			Integer sessionMinutes, Integer minLearners, Integer maxLearners, List<AgeGroup> ageGroups, SectionStatus status, Instant publishedAt,
			Instant completedAt, Instant cancelledAt, UUID cancelledBy, String cancelledByRole, String cancelReason, Instant belowMinimumNoticedAt,
			Instant createdAt, String deliveryMode, boolean venueGiven) {

		/** A HOME weekly time (M47d): families request places, nothing is paid through the platform, the venue is sealed. */
		boolean home() {
			return "HOME".equals(this.deliveryMode);
		}

		/** D64: a published time is either for children (no ADULT group) or for adults (exactly ADULT), copied from its class when published. */
		boolean openToChildren() {
			return this.ageGroups != null && !this.ageGroups.contains(AgeGroup.ADULT);
		}

		boolean openToAdults() {
			return this.ageGroups != null && this.ageGroups.contains(AgeGroup.ADULT);
		}

	}

	record Session(UUID id, UUID sectionId, int seq, Instant startsAt, Instant endsAt, SessionStatus status, Instant settledAt) {
	}

	record Enrolment(UUID id, UUID sectionId, UUID learnerId, UUID bookedBy, UUID tutorId, long amountMinor, String currencyCode, String countryCode,
			int sessionsPaid, Integer commissionBps, EnrolmentStatus status, Instant holdExpiresAt, UUID paymentId, Instant confirmedAt, Instant completedAt,
			Instant cancelledAt, UUID cancelledBy, String cancelledByRole, String cancelReason, Integer keptSessions, Instant createdAt) {

		/** Whether this enrolment paid for session {@code seq} and still does (a cancellation keeps the first {@code keptSessions}). */
		boolean pays(int seq) {
			return switch (this.status) {
				case CONFIRMED, COMPLETED -> seq <= this.sessionsPaid;
				case CANCELLED -> this.keptSessions != null && seq <= this.keptSessions;
				default -> false;
			};
		}

	}

	private static final String CLASS_COLUMNS = """
			c.id, c.tutor_id, c.title, c.description, c.tutor_subject_id, c.age_groups, c.media_format, c.price_per_session_minor, c.currency_code,
			c.country_code, c.session_minutes, c.min_learners, c.max_learners, c.image_media_id, c.status, c.submitted_at, c.published_at, c.erased_at,
			c.created_at, c.delivery_mode, c.area_id, c.content_rev, c.approved_rev, c.reason_code, c.reviewed_at, c.approved_image_media_id""";

	static GroupClass classRow(ResultSet rs, int i) throws SQLException {
		java.sql.Array groups = rs.getArray("age_groups");
		List<AgeGroup> ages = (groups == null) ? null : Arrays.stream((String[]) groups.getArray()).map(AgeGroup::valueOf).toList();
		return new GroupClass(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), rs.getString("title"), rs.getString("description"),
				Rows.uuid(rs, "tutor_subject_id"), ages, rs.getString("media_format"), (Long) rs.getObject("price_per_session_minor", Long.class),
				rs.getString("currency_code").trim(), rs.getString("country_code").trim(), rs.getInt("session_minutes"), rs.getInt("min_learners"),
				rs.getInt("max_learners"), Rows.uuid(rs, "image_media_id"), ClassStatus.valueOf(rs.getString("status")), Rows.instant(rs, "submitted_at"),
				Rows.instant(rs, "published_at"), Rows.instant(rs, "erased_at"), Rows.instant(rs, "created_at"), rs.getString("delivery_mode"),
				Rows.uuid(rs, "area_id"), rs.getInt("content_rev"), Rows.integer(rs, "approved_rev"), rs.getString("reason_code"), Rows.instant(rs, "reviewed_at"),
				Rows.uuid(rs, "approved_image_media_id"));
	}

	static final String SECTION_COLUMNS = """
			s.id, s.class_id, s.tutor_id, s.day_of_week, s.start_time, s.time_zone, s.first_session_on, s.session_count, s.enrolment_deadline,
			s.deadline_moved_at, s.price_per_session_minor, s.currency_code, s.country_code, s.media_format, s.session_minutes, s.min_learners,
			s.max_learners, s.age_groups, s.status, s.published_at, s.completed_at, s.cancelled_at, s.cancelled_by, s.cancelled_by_role, s.cancel_reason,
			s.below_minimum_noticed_at, s.created_at, s.delivery_mode, s.venue_envelope is not null as venue_given""";

	static Section sectionRow(ResultSet rs, int i) throws SQLException {
		String currency = rs.getString("currency_code");
		String country = rs.getString("country_code");
		Long price = (Long) rs.getObject("price_per_session_minor", Long.class);
		java.sql.Array groups = rs.getArray("age_groups");
		List<AgeGroup> ages = (groups == null) ? null : Arrays.stream((String[]) groups.getArray()).map(AgeGroup::valueOf).toList();
		return new Section(Rows.uuid(rs, "id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "tutor_id"), rs.getInt("day_of_week"),
				rs.getObject("start_time", LocalTime.class), rs.getString("time_zone"), rs.getObject("first_session_on", LocalDate.class),
				rs.getInt("session_count"), Rows.instant(rs, "enrolment_deadline"), Rows.instant(rs, "deadline_moved_at"), price,
				(currency == null) ? null : currency.trim(), (country == null) ? null : country.trim(), rs.getString("media_format"),
				Rows.integer(rs, "session_minutes"), Rows.integer(rs, "min_learners"), Rows.integer(rs, "max_learners"), ages,
				SectionStatus.valueOf(rs.getString("status")), Rows.instant(rs, "published_at"), Rows.instant(rs, "completed_at"),
				Rows.instant(rs, "cancelled_at"), Rows.uuid(rs, "cancelled_by"), rs.getString("cancelled_by_role"), rs.getString("cancel_reason"),
				Rows.instant(rs, "below_minimum_noticed_at"), Rows.instant(rs, "created_at"), rs.getString("delivery_mode"), rs.getBoolean("venue_given"));
	}

	static Session sessionRow(ResultSet rs, int i) throws SQLException {
		return new Session(Rows.uuid(rs, "id"), Rows.uuid(rs, "section_id"), rs.getInt("seq"), Rows.instant(rs, "starts_at"), Rows.instant(rs, "ends_at"),
				SessionStatus.valueOf(rs.getString("status")), Rows.instant(rs, "settled_at"));
	}

	static final String ENROLMENT_COLUMNS = """
			e.id, e.section_id, e.learner_id, e.booked_by, e.tutor_id, e.amount_minor, e.currency_code, e.country_code, e.sessions_paid, e.commission_bps,
			e.status, e.hold_expires_at, e.payment_id, e.confirmed_at, e.completed_at, e.cancelled_at, e.cancelled_by, e.cancelled_by_role, e.cancel_reason,
			e.kept_sessions, e.created_at""";

	static Enrolment enrolmentRow(ResultSet rs, int i) throws SQLException {
		return new Enrolment(Rows.uuid(rs, "id"), Rows.uuid(rs, "section_id"), Rows.uuid(rs, "learner_id"), Rows.uuid(rs, "booked_by"),
				Rows.uuid(rs, "tutor_id"), rs.getLong("amount_minor"), rs.getString("currency_code").trim(), rs.getString("country_code").trim(),
				rs.getInt("sessions_paid"), Rows.integer(rs, "commission_bps"), EnrolmentStatus.valueOf(rs.getString("status")),
				Rows.instant(rs, "hold_expires_at"), Rows.uuid(rs, "payment_id"), Rows.instant(rs, "confirmed_at"), Rows.instant(rs, "completed_at"),
				Rows.instant(rs, "cancelled_at"), Rows.uuid(rs, "cancelled_by"), rs.getString("cancelled_by_role"), rs.getString("cancel_reason"),
				Rows.integer(rs, "kept_sessions"), Rows.instant(rs, "created_at"));
	}

	// --- reading ---------------------------------------------------------------------------------------

	Optional<GroupClass> findClass(UUID id, boolean lock) {
		if (id == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("select " + CLASS_COLUMNS + " from tutoring_group_classes c where c.id = :id" + (lock ? " for update" : ""))
			.param("id", id)
			.query(GroupStore::classRow)
			.optional();
	}

	List<GroupClass> classes(String where, Map<String, Object> params) {
		var statement = this.jdbc.sql("select " + CLASS_COLUMNS + " from tutoring_group_classes c " + where);
		for (var e : params.entrySet()) {
			statement = statement.param(e.getKey(), e.getValue());
		}
		return statement.query(GroupStore::classRow).list();
	}

	Optional<Section> findSection(UUID id, boolean lock) {
		if (id == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("select " + SECTION_COLUMNS + " from tutoring_group_sections s where s.id = :id" + (lock ? " for update" : ""))
			.param("id", id)
			.query(GroupStore::sectionRow)
			.optional();
	}

	List<Section> sections(String where, Map<String, Object> params) {
		var statement = this.jdbc.sql("select " + SECTION_COLUMNS + " from tutoring_group_sections s " + where);
		for (var e : params.entrySet()) {
			statement = statement.param(e.getKey(), e.getValue());
		}
		return statement.query(GroupStore::sectionRow).list();
	}

	List<Session> sessions(UUID sectionId) {
		return this.jdbc.sql("select id, section_id, seq, starts_at, ends_at, status, settled_at from tutoring_group_sessions where section_id = :s order by seq")
			.param("s", sectionId)
			.query(GroupStore::sessionRow)
			.list();
	}

	Optional<Session> findSession(UUID id, boolean lock) {
		if (id == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("select id, section_id, seq, starts_at, ends_at, status, settled_at from tutoring_group_sessions where id = :id"
				+ (lock ? " for update" : ""))
			.param("id", id)
			.query(GroupStore::sessionRow)
			.optional();
	}

	Optional<Enrolment> findEnrolment(UUID id, boolean lock) {
		if (id == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("select " + ENROLMENT_COLUMNS + " from tutoring_group_enrolments e where e.id = :id" + (lock ? " for update" : ""))
			.param("id", id)
			.query(GroupStore::enrolmentRow)
			.optional();
	}

	List<Enrolment> enrolments(String where, Map<String, Object> params) {
		var statement = this.jdbc.sql("select " + ENROLMENT_COLUMNS + " from tutoring_group_enrolments e " + where);
		for (var e : params.entrySet()) {
			statement = statement.param(e.getKey(), e.getValue());
		}
		return statement.query(GroupStore::enrolmentRow).list();
	}

	/** The enrolments of a section in any of the given statuses, oldest first. */
	List<Enrolment> enrolmentsOf(UUID sectionId, EnrolmentStatus... statuses) {
		return enrolments("where e.section_id = :s and e.status in (:st) order by e.created_at, e.id",
				Map.of("s", sectionId, "st", Arrays.stream(statuses).map(Enum::name).toList()));
	}

	/** Places taken now: holds that have not run out and paid enrolments. */
	int seatsTaken(UUID sectionId, Instant now) {
		// M47d: an accepted place of a HOME time is a seat too (a request is not: it counts nothing until the tutor accepts)
		Integer n = this.jdbc.sql("""
				select (select count(*) from tutoring_group_enrolments
				         where section_id = :s and (status = 'CONFIRMED' or (status = 'HELD' and hold_expires_at > :now)))
				     + (select count(*) from tutoring_group_places where section_id = :s and status = 'ACCEPTED')""")
			.param("s", sectionId)
			.param("now", BookingStore.ts(now))
			.query(Integer.class)
			.single();
		return (n != null) ? n : 0;
	}

	int confirmed(UUID sectionId) {
		Integer n = this.jdbc.sql("""
				select (select count(*) from tutoring_group_enrolments where section_id = :s and status in ('CONFIRMED', 'COMPLETED'))
				     + (select count(*) from tutoring_group_places where section_id = :s and status in ('ACCEPTED', 'COMPLETED'))""")
			.param("s", sectionId)
			.query(Integer.class)
			.single();
		return (n != null) ? n : 0;
	}

	// --- moving --------------------------------------------------------------------------------------

	void move(Section s, SectionStatus to, Instant now, String extraSet, Object... params) {
		if (!GroupMoney.mayMove(s.status(), to)) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		update("tutoring_group_sections", s.id(), s.status().name(), to.name(), now, extraSet, params);
	}

	void move(Enrolment e, EnrolmentStatus to, Instant now, String extraSet, Object... params) {
		if (!GroupMoney.mayMove(e.status(), to)) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		update("tutoring_group_enrolments", e.id(), e.status().name(), to.name(), now, extraSet, params);
	}

	private void update(String table, UUID id, String from, String to, Instant now, String extraSet, Object... params) {
		var statement = this.jdbc.sql("update " + table + " set status = :to, updated_at = :now, version = version + 1"
				+ ((extraSet == null || extraSet.isBlank()) ? "" : ", " + extraSet) + " where id = :id and status = :from")
			.param("to", to)
			.param("from", from)
			.param("now", BookingStore.ts(now))
			.param("id", id);
		for (int i = 0; i < params.length; i += 2) {
			Object value = params[i + 1];
			statement = statement.param((String) params[i], (value instanceof Instant instant) ? BookingStore.ts(instant) : value);
		}
		if (statement.update() != 1) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
	}

	void settleSession(UUID sessionId, SessionStatus to, Instant now) {
		this.jdbc.sql("update tutoring_group_sessions set status = :to, settled_at = :now where id = :id and status = 'SCHEDULED'")
			.param("to", to.name())
			.param("now", BookingStore.ts(now))
			.param("id", sessionId)
			.update();
	}

	// --- time blocks ---------------------------------------------------------------------------------

	/** The tutor's time of one session; throws the database's exclusion violation when it overlaps another active block of the tutor. */
	void insertTutorBlock(UUID sessionId, UUID tutorId, Instant from, Instant to) {
		this.jdbc.sql("""
				insert into tutor_time_blocks (tutor_id, period, source_type, source_id) values (:t, tstzrange(:from, :to, '[)'), :type, :id)""")
			.param("t", tutorId)
			.param("from", BookingStore.ts(from))
			.param("to", BookingStore.ts(to))
			.param("type", TUTOR_BLOCK_SOURCE)
			.param("id", sessionId)
			.update();
	}

	/** The sessions' blocks of the tutor's time stop counting (a cancelled section). */
	void releaseTutorBlocks(List<UUID> sessionIds, Instant now) {
		if (sessionIds.isEmpty()) {
			return;
		}
		this.jdbc.sql("""
				update tutor_time_blocks set active = false, released_at = :now where source_type = :type and source_id in (:ids) and active""")
			.param("now", BookingStore.ts(now))
			.param("type", TUTOR_BLOCK_SOURCE)
			.param("ids", sessionIds)
			.update();
	}

	/** The learner's time for every session of the enrolment's section; throws the exclusion violation when the learner is busy then. */
	void insertLearnerBlocks(UUID enrolmentId, UUID learnerId, List<Session> sessions) {
		insertLearnerBlocks(LEARNER_BLOCK_SOURCE, enrolmentId, learnerId, sessions);
	}

	/** The learner's time for every session of an accepted place of a HOME time (M47d); the exclusion violation when the learner is busy then. */
	void insertPlaceBlocks(UUID placeId, UUID learnerId, List<Session> sessions) {
		insertLearnerBlocks(PLACE_BLOCK_SOURCE, placeId, learnerId, sessions);
	}

	/** The place's learner blocks stop counting (the place ended). */
	void releasePlaceBlocks(UUID placeId) {
		this.jdbc.sql("update tutoring_learner_blocks set active = false where source_type = :type and source_id = :p and active")
			.param("type", PLACE_BLOCK_SOURCE)
			.param("p", placeId)
			.update();
	}

	private void insertLearnerBlocks(String sourceType, UUID enrolmentId, UUID learnerId, List<Session> sessions) {
		for (Session s : sessions) {
			this.jdbc.sql("""
					insert into tutoring_learner_blocks (learner_id, period, source_type, source_id, session_id)
					values (:l, tstzrange(:from, :to, '[)'), :type, :e, :s)""")
				.param("l", learnerId)
				.param("from", BookingStore.ts(s.startsAt()))
				.param("to", BookingStore.ts(s.endsAt()))
				.param("type", sourceType)
				.param("e", enrolmentId)
				.param("s", s.id())
				.update();
		}
	}

	/** The enrolment's learner blocks of sessions after the first {@code keptSessions} stop (or, with {@code active}, start again) counting. */
	void setLearnerBlocks(UUID enrolmentId, boolean active, int afterSeq) {
		this.jdbc.sql("""
				update tutoring_learner_blocks b set active = :a
				  from tutoring_group_sessions s
				 where b.source_type = :type and b.source_id = :e and s.id = b.session_id and s.seq > :after and b.active <> :a""")
			.param("a", active)
			.param("type", LEARNER_BLOCK_SOURCE)
			.param("e", enrolmentId)
			.param("after", afterSeq)
			.update();
	}

	/** Which exclusion constraint refused a statement, with the learner blocks' rule mapped to the learner's. */
	static String exclusionViolated(Throwable failure) {
		for (Throwable t = failure; t != null; t = t.getCause()) {
			if (t instanceof SQLException sql && "23P01".equals(sql.getSQLState())) {
				String message = String.valueOf(sql.getMessage());
				if (message.contains(BookingStore.TUTOR_OVERLAP)) {
					return BookingStore.TUTOR_OVERLAP;
				}
				if (message.contains(LEARNER_BLOCK_OVERLAP) || message.contains(BookingStore.LEARNER_OVERLAP)) {
					return BookingStore.LEARNER_OVERLAP;
				}
				return "unknown";
			}
		}
		return null;
	}

	/** Whether a statement broke the unique index of one live enrolment per learner and section. */
	static boolean duplicateSeat(Throwable failure) {
		for (Throwable t = failure; t != null; t = t.getCause()) {
			if (t instanceof SQLException sql && "23505".equals(sql.getSQLState()) && String.valueOf(sql.getMessage()).contains("ux_tutoring_group_enrolments_learner")) {
				return true;
			}
		}
		return false;
	}

	// --- holds ---------------------------------------------------------------------------------------

	/**
	 * Holds that ran out (of one section, or all when null) become EXPIRED and free the learner's time; answers the sections touched. Called
	 * by the job and, under the section's row lock, before places are counted.
	 */
	List<UUID> expireHolds(Instant now, UUID sectionId, int limit) {
		record Expired(UUID id, UUID section) {
		}
		List<Expired> expired = this.jdbc.sql("""
				update tutoring_group_enrolments set status = 'EXPIRED', updated_at = :now, version = version + 1
				 where id in (select id from tutoring_group_enrolments
				               where status = 'HELD' and hold_expires_at <= :now and (cast(:s as uuid) is null or section_id = :s)
				               order by hold_expires_at limit :n for update skip locked)
				returning id, section_id""")
			.param("now", BookingStore.ts(now))
			.param("s", sectionId)
			.param("n", limit)
			.query((rs, i) -> new Expired(Rows.uuid(rs, "id"), Rows.uuid(rs, "section_id")))
			.list();
		for (Expired e : expired) {
			setLearnerBlocks(e.id(), false, 0);
		}
		return expired.stream().map(Expired::section).distinct().toList();
	}

	// --- refunds -------------------------------------------------------------------------------------

	/**
	 * A refund of an enrolment's payment: of one session's share ({@code sessionId}) or of the whole or what is left ({@code sessionId}
	 * null, at most one per payment). False when the payment already has that refund.
	 */
	boolean insertRefund(UUID enrolmentId, UUID sessionId, UUID paymentId, long amount, String currency, String reason, UUID requestedBy, Instant now) {
		if (amount <= 0 || paymentId == null) {
			return false;
		}
		String conflict = (sessionId == null) ? "on conflict (payment_id) where group_session_id is null do nothing"
				: "on conflict (payment_id, group_session_id) where group_session_id is not null do nothing";
		return this.jdbc.sql("""
				insert into tutoring_refunds (group_enrolment_id, group_session_id, payment_id, amount_minor, currency_code, reason_code, requested_by, requested_at)
				values (:e, :s, :p, :a, :c, :r, :by, :now)\s""" + conflict)
			.param("e", enrolmentId)
			.param("s", sessionId)
			.param("p", paymentId)
			.param("a", amount)
			.param("c", currency)
			.param("r", reason)
			.param("by", requestedBy)
			.param("now", BookingStore.ts(now))
			.update() == 1;
	}

	/**
	 * A refund of one taught session's share decided by platform finance (M47c), one row of the batch {@code batchId} (the rows of one
	 * decision share it). False when the payment already has a refund of that session.
	 */
	boolean insertSessionRefund(UUID enrolmentId, UUID sessionId, UUID paymentId, long amount, String currency, String reason, UUID requestedBy,
			UUID batchId, Instant now) {
		if (amount <= 0 || paymentId == null) {
			return false;
		}
		return this.jdbc.sql("""
				insert into tutoring_refunds (group_enrolment_id, group_session_id, payment_id, amount_minor, currency_code, reason_code, requested_by, requested_at,
				                              batch_id)
				values (:e, :s, :p, :a, :c, :r, :by, :now, :batch)
				on conflict (payment_id, group_session_id) where group_session_id is not null do nothing""")
			.param("e", enrolmentId)
			.param("s", sessionId)
			.param("p", paymentId)
			.param("a", amount)
			.param("c", currency)
			.param("r", reason)
			.param("by", requestedBy)
			.param("now", BookingStore.ts(now))
			.param("batch", batchId)
			.update() == 1;
	}

	/** Whether the payment has a refund of that session's share (one is the most there can be). */
	boolean sessionRefunded(UUID paymentId, UUID sessionId) {
		return paymentId != null && this.jdbc.sql("select exists (select 1 from tutoring_refunds where payment_id = :p and group_session_id = :s)")
			.param("p", paymentId)
			.param("s", sessionId)
			.query(Boolean.class)
			.single();
	}

	/** Everything owed back of a payment so far (whole and per session). */
	long refundedOf(UUID paymentId) {
		Long n = this.jdbc.sql("select coalesce(sum(amount_minor), 0) from tutoring_refunds where payment_id = :p")
			.param("p", paymentId)
			.query(Long.class)
			.single();
		return (n != null) ? n : 0;
	}

	/** The number of OPEN disputes of each session of the section that has any (M47c). */
	Map<UUID, Integer> openDisputesBySession(UUID sectionId) {
		Map<UUID, Integer> counts = new java.util.HashMap<>();
		this.jdbc.sql("""
				select d.group_session_id, count(*) as n from tutoring_disputes d join tutoring_group_sessions x on x.id = d.group_session_id
				 where x.section_id = :s and d.status = 'OPEN' group by d.group_session_id""")
			.param("s", sectionId)
			.query((rs, i) -> Map.entry(Rows.uuid(rs, "group_session_id"), rs.getInt("n")))
			.list()
			.forEach((e) -> counts.put(e.getKey(), e.getValue()));
		return counts;
	}

	/** Whether a dispute of this enrolment's share of the session is OPEN (M47c). */
	boolean openDispute(UUID enrolmentId, UUID sessionId) {
		return this.jdbc.sql("""
				select exists (select 1 from tutoring_disputes where group_enrolment_id = :e and group_session_id = :s and status = 'OPEN')""")
			.param("e", enrolmentId)
			.param("s", sessionId)
			.query(Boolean.class)
			.single();
	}

	/** Whether the payment was given back whole (a refund of the whole payment exists). */
	boolean refundedWhole(UUID paymentId) {
		return this.jdbc.sql("select exists (select 1 from tutoring_refunds where payment_id = :p and group_session_id is null)")
			.param("p", paymentId)
			.query(Boolean.class)
			.single();
	}

}
