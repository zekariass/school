package com.nemaz.school.timetable.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.timetable.application.GeneratorModels.AvailabilityRequest;
import com.nemaz.school.timetable.application.GeneratorModels.AvailabilityView;
import com.nemaz.school.timetable.application.GeneratorModels.SlotRequest;
import com.nemaz.school.timetable.application.GeneratorModels.SlotView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The periods a teacher cannot teach ({@code teacher_unavailability}, M38): a weekday and a bell period number, or the whole day.
 * The generator never places a lesson of the teacher there. Callers authorize ({@code school.timetable.manage}). A teacher's list is
 * replaced as a whole; a whole day absorbs the periods of that day. Only ACTIVE teachers of the school are accepted. Nothing here is
 * personal data beyond the teacher's id: no reason is kept.
 */
@Service
@Transactional
public class AvailabilityService {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final TimetableLookups lookups;

	AvailabilityService(JdbcClient jdbc, AuditLog audit, TimetableLookups lookups) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.lookups = lookups;
	}

	/** The teachers of the school that have unavailable periods (or the one asked for, even when empty). */
	@Transactional(readOnly = true)
	public List<AvailabilityView> list(UUID schoolId, UUID teacherId) {
		Map<UUID, List<SlotView>> slots = new LinkedHashMap<>();
		Map<UUID, String> names = new LinkedHashMap<>();
		this.jdbc.sql("""
				select a.teacher_id, u.display_name, a.weekday, a.period_no
				from teacher_unavailability a join users u on u.id = a.teacher_id
				where a.school_id = :s and (cast(:t as uuid) is null or a.teacher_id = cast(:t as uuid))
				order by u.display_name, a.teacher_id, a.weekday, a.period_no nulls first""")
			.param("s", schoolId)
			.param("t", teacherId)
			.query((rs) -> {
				UUID id = Rows.uuid(rs, "teacher_id");
				names.putIfAbsent(id, rs.getString("display_name"));
				slots.computeIfAbsent(id, (k) -> new ArrayList<>()).add(new SlotView(rs.getInt("weekday"), Rows.integer(rs, "period_no")));
			});
		if (teacherId != null && !slots.containsKey(teacherId)) {
			if (!this.lookups.allActiveTeachers(schoolId, List.of(teacherId))) {
				throw ApiException.notFound("timetable.teacher_not_found");
			}
			String name = this.jdbc.sql("select display_name from users where id = :id").param("id", teacherId).query(String.class).single();
			return List.of(new AvailabilityView(teacherId, name, List.of()));
		}
		List<AvailabilityView> out = new ArrayList<>();
		slots.forEach((id, list) -> out.add(new AvailabilityView(id, names.get(id), list)));
		return out;
	}

	/** Replaces the teacher's unavailable periods. 400 {@code timetable.teacher_invalid} unless they are an ACTIVE teacher of the school. */
	public AvailabilityView replace(CurrentUser user, UUID schoolId, UUID teacherId, AvailabilityRequest r) {
		if (!this.lookups.allActiveTeachers(schoolId, List.of(teacherId))) {
			throw ApiException.badRequest("timetable.teacher_invalid");
		}
		Set<String> seen = new LinkedHashSet<>();
		Set<Integer> wholeDays = new LinkedHashSet<>();
		for (SlotRequest s : r.unavailable()) {
			if (s.periodNo() == null) {
				wholeDays.add(s.weekday());
			}
		}
		List<SlotRequest> slots = new ArrayList<>();
		for (SlotRequest s : r.unavailable()) {
			boolean covered = s.periodNo() != null && wholeDays.contains(s.weekday());
			if (!covered && seen.add(s.weekday() + ":" + s.periodNo())) {
				slots.add(s);
			}
		}
		this.jdbc.sql("delete from teacher_unavailability where school_id = :s and teacher_id = :t").param("s", schoolId).param("t", teacherId).update();
		for (SlotRequest s : slots) {
			this.jdbc.sql("""
					insert into teacher_unavailability (id, school_id, teacher_id, weekday, period_no, created_by)
					values (:id, :s, :t, :w, :p, :by)""")
				.param("id", Ids.newId())
				.param("s", schoolId)
				.param("t", teacherId)
				.param("w", s.weekday())
				.param("p", s.periodNo())
				.param("by", user.userId())
				.update();
		}
		this.audit.record(AuditEntry.of("timetable.availability.set", AuditOutcome.SUCCESS)
			.target("user", teacherId)
			.school(schoolId)
			.metadata("slots", slots.size()));
		return list(schoolId, teacherId).getFirst();
	}

}
