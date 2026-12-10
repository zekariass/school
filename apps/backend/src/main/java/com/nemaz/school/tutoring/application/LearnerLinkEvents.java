package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import com.nemaz.school.guardians.GuardianLinkChanged;
import com.nemaz.school.guardians.GuardianLinkChanged.Change;
import com.nemaz.school.people.StudentGraduated;
import com.nemaz.school.people.StudentTransferred;
import com.nemaz.school.people.StudentWithdrawnFromSchool;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * A LINKED learner (the child's id only) goes when its basis goes, so the marketplace keeps no trace of a child an adult may no longer
 * act for (M44).
 * <ul>
 * <li><b>The link is revoked or rejected</b> ({@link GuardianLinkChanged}): the adult's learner for that child is deleted.</li>
 * <li><b>The child leaves</b> (withdrawn, transferred or graduated) and has no ACTIVE enrolment left anywhere: every learner that points
 * at the child is deleted, whoever holds it.</li>
 * <li><b>A custody restriction or a switched-off booking flag only hides</b> the learner (the read asks the live link every time); the
 * row stays, because the restriction can be lifted.</li>
 * <li><b>The sweep</b> ({@link #sweep}, daily): a LINKED learner with no ACTIVE link whose basis has been gone for 30 days (the last change
 * of the link, or the learner's own age when there never was one) is deleted, for what the events missed.</li>
 * </ul>
 * All of it is idempotent (deleting what is gone changes nothing). Bookings are not asked about here: M46 adds that check before it relies
 * on a learner row.
 */
@Component
public class LearnerLinkEvents {

	/** How long a learner whose link is not active is kept before the sweep deletes it. */
	static final Duration GRACE = Duration.ofDays(30);

	private final JdbcClient jdbc;

	private final Clock clock;

	LearnerLinkEvents(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(GuardianLinkChanged event) {
		if (event.change() == Change.REVOKED || event.change() == Change.REJECTED) {
			this.jdbc.sql("delete from tutoring_learners where kind = 'LINKED' and owner_user_id = :g and student_id = :s")
				.param("g", event.guardianId())
				.param("s", event.studentId())
				.update();
		}
	}

	@ApplicationModuleListener
	void on(StudentWithdrawnFromSchool event) {
		childLeft(event.studentId());
	}

	@ApplicationModuleListener
	void on(StudentTransferred event) {
		childLeft(event.studentId());
	}

	@ApplicationModuleListener
	void on(StudentGraduated event) {
		childLeft(event.studentId());
	}

	private void childLeft(UUID studentId) {
		this.jdbc.sql("""
				delete from tutoring_learners l where l.kind = 'LINKED' and l.student_id = :s
				   and not exists (select 1 from school_students ss where ss.student_id = :s and ss.status in ('PENDING', 'ACTIVE'))""")
			.param("s", studentId)
			.update();
	}

	@Scheduled(cron = "0 40 3 * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.learner-link-sweep", lockAtMostFor = "PT30M")
	public Integer dailySweep() {
		return sweep();
	}

	/** One pass (also what tests call): how many learners were deleted. */
	public Integer sweep() {
		return this.jdbc.sql("""
				delete from tutoring_learners l where l.kind = 'LINKED'
				   and not exists (select 1 from student_guardians sg where sg.student_id = l.student_id and sg.guardian_id = l.owner_user_id and sg.status = 'ACTIVE')
				   and coalesce((select max(sg.updated_at) from student_guardians sg where sg.student_id = l.student_id and sg.guardian_id = l.owner_user_id),
				                l.created_at) < :before""")
			.param("before", Timestamp.from(this.clock.instant().minus(GRACE)))
			.update();
	}

}
