package com.nemaz.school.assignments.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.assignments.AssignmentDeadlineChanged;
import com.nemaz.school.assignments.AssignmentDueSoon;
import com.nemaz.school.assignments.AssignmentExtensionDueSoon;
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
 * their guardians, once per assignment (an extended deadline is reminded of to its own student or group, once per extension);</li>
 * <li>{@code ASSIGNMENT_DEADLINE_CHANGED} to the one student or group whose deadline changed and their guardians, once per change
 * (M17c): no date, no reason, nobody else.</li>
 * </ul>
 */
@Component
class AssignmentNotifications {

	static final String NEW_ASSIGNMENT = "NEW_ASSIGNMENT";

	static final String RETURNED = "ASSIGNMENT_RETURNED";

	static final String DUE_SOON = "ASSIGNMENT_DUE_SOON";

	static final String DEADLINE_CHANGED = "ASSIGNMENT_DEADLINE_CHANGED";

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
		// the student, or the members of the group whose shared work it is
		List<UUID> students = this.jdbc.sql("""
				select s.student_id from assignment_submissions s where s.id = :id and s.student_id is not null
				  and s.status in ('RETURNED', 'RESUBMIT_REQUESTED')
				union
				select gm.student_id from assignment_submissions s join assignment_group_members gm on gm.group_id = s.group_id
				join class_students cs on cs.student_id = gm.student_id and cs.status = 'ACTIVE'
				join assignments a on a.id = s.assignment_id and a.class_id = cs.class_id
				where s.id = :id and s.status in ('RETURNED', 'RESUBMIT_REQUESTED')""")
			.param("id", event.submissionId())
			.query(UUID.class)
			.list();
		if (students.isEmpty() || !live(event.assignmentId(), "('PUBLISHED', 'CLOSED')")) {
			return;
		}
		sendToStudentsAndGuardians(students, RETURNED, "assignment_submission", event.submissionId(), event.assignmentId(), event.schoolId());
	}

	/**
	 * A deadline changed for one student or one group: the student (the members of the group) and their guardians are told, once per
	 * change, with the school's name only. Nobody else: a classmate never learns of it. Before the assignment is published there is
	 * nothing to tell (the announcement of the assignment carries what is then true).
	 */
	@ApplicationModuleListener
	void on(AssignmentDeadlineChanged event) {
		if (!live(event.assignmentId(), "('PUBLISHED', 'CLOSED')")) {
			return;
		}
		List<UUID> students = this.jdbc.sql("""
				select h.student_id from assignment_extension_history h join assignments a on a.id = h.assignment_id
				join class_students cs on cs.student_id = h.student_id and cs.class_id = a.class_id and cs.status = 'ACTIVE'
				where h.id = :id
				union
				select gm.student_id from assignment_extension_history h join assignment_group_members gm on gm.group_id = h.group_id
				join assignments a on a.id = h.assignment_id
				join class_students cs on cs.student_id = gm.student_id and cs.class_id = a.class_id and cs.status = 'ACTIVE'
				where h.id = :id and h.group_id is not null""")
			.param("id", event.changeId())
			.query(UUID.class)
			.list();
		sendToStudentsAndGuardians(students, DEADLINE_CHANGED, "assignment_deadline_change", event.changeId(), event.assignmentId(),
				event.schoolId());
	}

	/** An extended deadline is within a day: the student or the group's members who still owe work, and their guardians, are reminded once. */
	@ApplicationModuleListener
	void on(AssignmentExtensionDueSoon event) {
		if (!live(event.assignmentId(), "('PUBLISHED')")) {
			return;
		}
		List<UUID> students = this.jdbc.sql("""
				select o.student_id from assignment_extensions x join assignments a on a.id = x.assignment_id
				cross join lateral (
				  select x.student_id as student_id where x.student_id is not null
				  union
				  select gm.student_id from assignment_group_members gm where gm.group_id = x.group_id) o
				join class_students cs on cs.student_id = o.student_id and cs.class_id = a.class_id and cs.status = 'ACTIVE'
				where x.id = :id and not exists (select 1 from assignment_submissions s where s.assignment_id = a.id
				  and (s.student_id = o.student_id or s.group_id = assignment_group_of(a.id, o.student_id))
				  and s.status in ('SUBMITTED', 'RETURNED', 'EXCUSED', 'MISSING'))""")
			.param("id", event.extensionId())
			.query(UUID.class)
			.list();
		sendToStudentsAndGuardians(students, DUE_SOON, "assignment_extension_due_soon", event.extensionId(), event.assignmentId(),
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
				  and (not :owing or (
				       (not a.group_work or assignment_group_of(a.id, cs.student_id) is not null)
				       and assignment_effective_due(a.id, cs.student_id) <= a.due_at
				       and not exists (select 1 from assignment_submissions s where s.assignment_id = a.id
				         and (s.student_id = cs.student_id or s.group_id = assignment_group_of(a.id, cs.student_id))
				         and s.status in ('SUBMITTED', 'RETURNED', 'EXCUSED', 'MISSING'))))""")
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
