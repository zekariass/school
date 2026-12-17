package com.nemaz.school.tutoring.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutoring.application.GroupModels.PlaceStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The rows of the places of HOME group classes (M47d): a family's request for a place in a HOME weekly time and the tutor's answer. Every
 * status change goes through {@link #move}, which checks the same table as the database trigger (409 {@code tutoring.invalid_state}) on a
 * row the caller locked (the section first, then the place: the module's lock order). Nothing here decides who may act, and **nothing here
 * is money**: the table has no amount, currency, hold, payment or commission column.
 */
@Component
class GroupPlaceStore {

	private static final Map<PlaceStatus, Set<PlaceStatus>> MOVES = Map.of(
			PlaceStatus.REQUESTED, EnumSet.of(PlaceStatus.ACCEPTED, PlaceStatus.DECLINED, PlaceStatus.CANCELLED),
			PlaceStatus.ACCEPTED, EnumSet.of(PlaceStatus.CANCELLED, PlaceStatus.COMPLETED),
			PlaceStatus.DECLINED, EnumSet.noneOf(PlaceStatus.class),
			PlaceStatus.CANCELLED, EnumSet.noneOf(PlaceStatus.class),
			PlaceStatus.COMPLETED, EnumSet.noneOf(PlaceStatus.class));

	/** The place moves (the database trigger is the same table). */
	static boolean mayMove(PlaceStatus from, PlaceStatus to) {
		return MOVES.getOrDefault(from, Set.of()).contains(to);
	}

	/** A place as stored: ids, state and when; never a word, a name or a venue. */
	record Place(UUID id, UUID sectionId, UUID learnerId, UUID requestedBy, UUID tutorId, String countryCode, PlaceStatus status, Instant answerBy,
			Instant acceptedAt, Instant closedAt, String closedByRole, String reasonCode, Instant createdAt) {

		/** Whether the place is still a request or a seat. */
		boolean live() {
			return this.status == PlaceStatus.REQUESTED || this.status == PlaceStatus.ACCEPTED;
		}

	}

	static final String COLUMNS = """
			p.id, p.section_id, p.learner_id, p.requested_by, p.tutor_id, p.country_code, p.status, p.answer_by, p.accepted_at, p.closed_at, p.closed_by_role,
			p.reason_code, p.created_at""";

	static Place row(ResultSet rs, int i) throws SQLException {
		return new Place(Rows.uuid(rs, "id"), Rows.uuid(rs, "section_id"), Rows.uuid(rs, "learner_id"), Rows.uuid(rs, "requested_by"), Rows.uuid(rs, "tutor_id"),
				rs.getString("country_code").trim(), PlaceStatus.valueOf(rs.getString("status")), Rows.instant(rs, "answer_by"), Rows.instant(rs, "accepted_at"),
				Rows.instant(rs, "closed_at"), rs.getString("closed_by_role"), rs.getString("reason_code"), Rows.instant(rs, "created_at"));
	}

	private final JdbcClient jdbc;

	GroupPlaceStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<Place> find(UUID id, boolean lock) {
		if (id == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("select " + COLUMNS + " from tutoring_group_places p where p.id = :id" + (lock ? " for update" : ""))
			.param("id", id)
			.query(GroupPlaceStore::row)
			.optional();
	}

	List<Place> list(String where, Map<String, Object> params) {
		var statement = this.jdbc.sql("select " + COLUMNS + " from tutoring_group_places p " + where);
		for (var e : params.entrySet()) {
			statement = statement.param(e.getKey(), e.getValue());
		}
		return statement.query(GroupPlaceStore::row).list();
	}

	/** The places of a section in any of the given statuses, oldest first. */
	List<Place> of(UUID sectionId, PlaceStatus... statuses) {
		return list("where p.section_id = :s and p.status in (:st) order by p.created_at, p.id",
				Map.of("s", sectionId, "st", java.util.Arrays.stream(statuses).map(Enum::name).toList()));
	}

	/** Moves a place (409 {@code tutoring.invalid_state} for a move the table does not allow or a row that changed meanwhile). */
	void move(Place p, PlaceStatus to, Instant now, String extraSet, Object... params) {
		if (!mayMove(p.status(), to)) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		var statement = this.jdbc.sql("update tutoring_group_places set status = :to, updated_at = :now, version = version + 1"
				+ ((extraSet == null || extraSet.isBlank()) ? "" : ", " + extraSet) + " where id = :id and status = :from")
			.param("to", to.name())
			.param("from", p.status().name())
			.param("now", BookingStore.ts(now))
			.param("id", p.id());
		for (int i = 0; i < params.length; i += 2) {
			Object value = params[i + 1];
			statement = statement.param((String) params[i], (value instanceof Instant instant) ? BookingStore.ts(instant) : value);
		}
		if (statement.update() != 1) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
	}

	/** Ends a place: the state, who, why and when, written together. */
	void close(Place p, PlaceStatus to, String role, String reason, Instant now) {
		move(p, to, now, "closed_at = :at, closed_by_role = :role, reason_code = :reason", "at", now, "role", role, "reason", reason);
	}

	/** Whether the learner has an active block (a lesson, a session, a home lesson, a place) that overlaps one of these periods. */
	boolean learnerBusy(UUID learnerId, List<GroupStore.Session> sessions) {
		for (GroupStore.Session s : sessions) {
			boolean busy = this.jdbc.sql("""
					select exists (select 1 from tutoring_learner_blocks where learner_id = :l and active and period && tstzrange(:from, :to, '[)'))""")
				.param("l", learnerId)
				.param("from", BookingStore.ts(s.startsAt()))
				.param("to", BookingStore.ts(s.endsAt()))
				.query(Boolean.class)
				.single();
			if (busy) {
				return true;
			}
		}
		return false;
	}

}
