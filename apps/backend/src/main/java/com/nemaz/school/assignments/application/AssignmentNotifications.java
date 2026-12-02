package com.nemaz.school.assignments.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.assignments.AssignmentDueSoon;
import com.nemaz.school.assignments.AssignmentPublished;
import com.nemaz.school.assignments.AssignmentReturned;
import com.nemaz.school.media.MediaDeleted;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The events assignments reacts to: notifications with <b>generic</b> text (the school's name only: never the title, the
 * instructions, the feedback, a subject, a class or a child's name; {@code data.path} is {@code /assignments/{id}}), and the tidying
 * after a deleted file. Delivery is at least once, so every handler is idempotent ({@code alreadyNotified}); what is true is re-read
 * when the handler runs: an assignment that was closed, archived or deleted meanwhile notifies nobody.
 * <ul>
 * <li>{@code NEW_ASSIGNMENT} to the addressed ACTIVE students and their guardians (ACTIVE link, not custody-restricted, allows
 * notifications and academics), once per assignment;</li>
 * <li>{@code ASSIGNMENT_RETURNED} to the student and their guardians, once per returned attempt (a return and a request for a
 * resubmission read the same);</li>
 * <li>{@code ASSIGNMENT_DUE_SOON} to the addressed students who have not handed anything in (or been excused or marked missing) and
 * their guardians, once per assignment.</li>
 * </ul>
 */
@Component
class AssignmentNotifications {

	static final String NEW_ASSIGNMENT = "NEW_ASSIGNMENT";

	static final String RETURNED = "ASSIGNMENT_RETURNED";

	static final String DUE_SOON = "ASSIGNMENT_DUE_SOON";

	private final NotificationService notifications;

	private final JdbcClient jdbc;

	AssignmentNotifications(NotificationService notifications, JdbcClient jdbc) {
		this.notifications = notifications;
		this.jdbc = jdbc;
	}

	@ApplicationModuleListener
	void on(AssignmentPublished event) {
		if (!live(event.assignmentId(), "('PUBLISHED')")) {
			return;
		}
		sendToStudentsAndGuardians(addressed(event.assignmentId(), false), NEW_ASSIGNMENT, "assignment", event.assignmentId(),
				event.assignmentId(), event.schoolId());
	}

	@ApplicationModuleListener
	void on(AssignmentDueSoon event) {
		if (!live(event.assignmentId(), "('PUBLISHED')")) {
			return;
		}
		sendToStudentsAndGuardians(addressed(event.assignmentId(), true), DUE_SOON, "assignment_due_soon", event.assignmentId(),
				event.assignmentId(), event.schoolId());
	}

	@ApplicationModuleListener
	void on(AssignmentReturned event) {
		UUID student = this.jdbc.sql("""
				select s.student_id from assignment_submissions s where s.id = :id and s.status in ('RETURNED', 'RESUBMIT_REQUESTED')""")
			.param("id", event.submissionId())
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (student == null || !live(event.assignmentId(), "('PUBLISHED', 'CLOSED')")) {
			return;
		}
		sendToStudentsAndGuardians(List.of(student), RETURNED, "assignment_submission", event.submissionId(), event.assignmentId(),
				event.schoolId());
	}

	/** A deleted file is no longer attached to anything. */
	@ApplicationModuleListener
	void on(MediaDeleted event) {
		this.jdbc.sql("delete from assignment_attachments where media_id = :m").param("m", event.mediaId()).update();
		this.jdbc.sql("delete from submission_attachments where media_id = :m").param("m", event.mediaId()).update();
	}

	private boolean live(UUID assignmentId, String statuses) {
		return this.jdbc.sql("select exists (select 1 from assignments a join schools s on s.id = a.school_id and s.status = 'ACTIVE'"
				+ " where a.id = :id and a.status in " + statuses + ")")
			.param("id", assignmentId)
			.query(Boolean.class)
			.single();
	}

	/** The addressed ACTIVE students of the assignment; with {@code owing}, only those who have handed nothing in. */
	private List<UUID> addressed(UUID assignmentId, boolean owing) {
		return this.jdbc.sql("""
				select cs.student_id from assignments a
				join class_students cs on cs.class_id = a.class_id and cs.status = 'ACTIVE'
				join school_students ss on ss.student_id = cs.student_id and ss.school_id = a.school_id and ss.status = 'ACTIVE'
				where a.id = :id
				  and (a.assigned_to_all or exists (select 1 from assignment_targets t where t.assignment_id = a.id and t.student_id = cs.student_id))
				  and (not :owing or not exists (select 1 from assignment_submissions s where s.assignment_id = a.id and s.student_id = cs.student_id
				       and s.status in ('SUBMITTED', 'RETURNED', 'EXCUSED', 'MISSING')))""")
			.param("id", assignmentId)
			.param("owing", owing)
			.query(UUID.class)
			.list();
	}

	private List<UUID> guardiansOf(List<UUID> students) {
		if (students.isEmpty()) {
			return List.of();
		}
		return this.jdbc.sql("""
				select distinct sg.guardian_id from student_guardians sg
				where sg.student_id in (:students) and sg.status = 'ACTIVE' and not sg.custody_restricted
				  and sg.can_receive_notifications and sg.can_view_academics""")
			.param("students", students)
			.query(UUID.class)
			.list();
	}

	/** One notification per person once per source; the text carries the school's name only. */
	private void sendToStudentsAndGuardians(List<UUID> students, String type, String sourceType, UUID sourceId, UUID assignmentId,
			UUID schoolId) {
		List<UUID> people = new ArrayList<>(students);
		people.addAll(guardiansOf(students));
		Set<UUID> fresh = new LinkedHashSet<>();
		for (UUID person : people) {
			if (!this.notifications.alreadyNotified(person, type, sourceType, sourceId)) {
				fresh.add(person);
			}
		}
		if (fresh.isEmpty()) {
			return;
		}
		String school = this.jdbc.sql("select name from schools where id = :id").param("id", schoolId).query(String.class).single();
		this.notifications.notify(NotificationRequest.to(type, fresh)
			.args(school)
			.path("/assignments/" + assignmentId)
			.school(schoolId)
			.source(sourceType, sourceId)
			.build());
	}

}
