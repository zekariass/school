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
import org.springframework.transaction.annotation.Transactional;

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

	private final LessonCancellations cancellations;

	private final LearnerService learners;

	LearnerLinkEvents(JdbcClient jdbc, Clock clock, LessonCancellations cancellations, LearnerService learners) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.cancellations = cancellations;
		this.learners = learners;
	}

	/**
	 * M46: the lessons of learners about to go are cancelled first (a full refund; the adult may no longer act for the child, so the
	 * lesson cannot happen), then the rows are deleted (past bookings keep their accounting rows, their learner set to null).
	 */
	private int deleteLearners(String where, java.util.Map<String, Object> params) {
		var select = this.jdbc.sql("select l.id from tutoring_learners l " + where);
		for (var e : params.entrySet()) {
			select = select.param(e.getKey(), e.getValue());
		}
		java.util.List<UUID> ids = select.query(UUID.class).list();
		if (ids.isEmpty()) {
			return 0;
		}
		this.cancellations.forLearners(ids, BookingModels.CancelReason.LEARNER_LINK_ENDED, true);
		return this.jdbc.sql("delete from tutoring_learners where id = any(:ids)").param("ids", ids.toArray(UUID[]::new)).update();
	}

	@ApplicationModuleListener
	void on(GuardianLinkChanged event) {
		if (event.change() == Change.REVOKED || event.change() == Change.REJECTED) {
			deleteLearners("where l.kind = 'LINKED' and l.owner_user_id = :g and l.student_id = :s",
					java.util.Map.of("g", event.guardianId(), "s", event.studentId()));
		}
		else if (event.change() == Change.UPDATED) {
			linkNarrowed(event.guardianId(), event.studentId());
		}
	}

	/**
	 * M46: a link that no longer allows booking (custody-restricted, the booking flag switched off) keeps its learner row (it can be
	 * restored) but the lessons to come are cancelled with a full refund: the adult may no longer take the child's seat. Idempotent.
	 */
	void linkNarrowed(UUID guardianId, UUID studentId) {
		java.util.List<UUID> unusable = this.jdbc.sql("select id from tutoring_learners where kind = 'LINKED' and owner_user_id = :g and student_id = :s")
			.param("g", guardianId)
			.param("s", studentId)
			.query(UUID.class)
			.list()
			.stream()
			.filter((id) -> this.learners.usable(guardianId, id).isEmpty())
			.toList();
		this.cancellations.forLearners(unusable, BookingModels.CancelReason.LEARNER_LINK_ENDED, true);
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
		deleteLearners("""
				where l.kind = 'LINKED' and l.student_id = :s
				  and not exists (select 1 from school_students ss where ss.student_id = :s and ss.status in ('PENDING', 'ACTIVE'))""",
				java.util.Map.of("s", studentId));
	}

	@Scheduled(cron = "0 40 3 * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.learner-link-sweep", lockAtMostFor = "PT30M")
	@Transactional
	public Integer dailySweep() {
		return sweep();
	}

	/** One pass (also what tests call): how many learners were deleted. */
	@Transactional
	public Integer sweep() {
		return deleteLearners("""
				where l.kind = 'LINKED'
				  and not exists (select 1 from student_guardians sg where sg.student_id = l.student_id and sg.guardian_id = l.owner_user_id and sg.status = 'ACTIVE')
				  and coalesce((select max(sg.updated_at) from student_guardians sg where sg.student_id = l.student_id and sg.guardian_id = l.owner_user_id),
				               l.created_at) < :before""",
				java.util.Map.of("before", Timestamp.from(this.clock.instant().minus(GRACE))));
	}

}
