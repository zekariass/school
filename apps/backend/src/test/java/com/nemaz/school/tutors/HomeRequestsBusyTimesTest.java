package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The lessons agreed in home requests are commitments of the tutor (M48, integrated with M46): each is a block of {@code tutor_time_blocks} (source
 * HOME_LESSON) widened by the service's buffer, the exclusion constraint decides whether it clashes, the blocks are reported through {@link BusyTimes}
 * (so the bookable slots never offer them) and every way an agreement ends takes its blocks with it.
 */
@IntegrationTest
class HomeRequestsBusyTimesTest extends HomeRequestTestSupport {

	@Autowired
	List<BusyTimes> beans;

	private List<BusyTimes.Busy> busy(UUID tutor, Instant from, Instant to) {
		return this.beans.stream().flatMap((b) -> b.busy(tutor, from, to).stream()).toList();
	}

	private int blocks(UUID request) {
		return this.jdbc.queryForObject("""
				select count(*) from tutor_time_blocks where source_type = 'HOME_LESSON' and active
				   and source_id in (select id from tutoring_home_request_times where request_id = ?)""", Integer.class, request);
	}

	private UUID askAt(World w, Instant start) throws Exception {
		return id(call(HttpMethod.POST, HOME, w.family(), body(w, time(start, 60)), 201), "id");
	}

	@Test
	void anAgreedLessonIsABlockWidenedByTheServicesBufferAndOnlyWhileTheArrangementIsOn() throws Exception {
		World w = world("busy");
		UUID id = askAt(w, day(3));
		// asked but not accepted: not a commitment
		assertThat(busy(w.tutor().userId(), day(2), day(5))).isEmpty();
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
		assertThat(blocks(id)).isEqualTo(1);
		// the service keeps 30 minutes free on each side of a lesson
		List<BusyTimes.Busy> busy = busy(w.tutor().userId(), day(2), day(5));
		assertThat(busy).hasSize(1);
		assertThat(busy.getFirst().startsAt()).isEqualTo(day(3).minus(Duration.ofMinutes(30)));
		assertThat(busy.getFirst().endsAt()).isEqualTo(day(3).plus(Duration.ofMinutes(90)));
		assertThat(busy(w.family().userId(), day(2), day(5))).isEmpty();
		assertThat(busy(w.tutor().userId(), day(5), day(6))).isEmpty();
		call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 200);
		assertThat(blocks(id)).isZero();
		assertThat(busy(w.tutor().userId(), day(2), day(5))).isEmpty();
	}

	@Test
	void theExclusionConstraintRefusesATimeThatTouchesAnotherCommitment() throws Exception {
		World a = world("clash");
		World b = withAnotherFamily(a, "clash-b");
		UUID first = askAt(a, day(3));
		call(HttpMethod.POST, TUTOR_HOME + "/" + first + "/accept", a.tutor(), null, 200);
		// another family asks for 11:00 the same day: inside the first lesson's buffer
		UUID second = askAt(b, day(3).plus(Duration.ofHours(1)));
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + second + "/accept", a.tutor(), null, 409))).isEqualTo("tutoring.home_times_busy");
		assertThat(dbStatus(second)).isEqualTo("REQUESTED");
		assertThat(blocks(second)).isZero();
		// the tutor proposes a free time instead and the family accepts it
		call(HttpMethod.POST, TUTOR_HOME + "/" + second + "/propose", a.tutor(), map("proposedTimes", List.of(time(day(3).plus(Duration.ofHours(4)), 60))), 200);
		call(HttpMethod.POST, HOME + "/" + second + "/accept-proposal", b.family(), null, 200);
		assertThat(blocks(second)).isEqualTo(1);
		// from the other side: a request for 08:30 reaches back into the first lesson's buffer
		World c = withAnotherFamily(a, "clash-c");
		UUID third = askAt(c, day(3).minus(Duration.ofHours(1)).minus(Duration.ofMinutes(30)));
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + third + "/accept", a.tutor(), null, 409))).isEqualTo("tutoring.home_times_busy");
	}

	@Test
	void anOnlineLessonOrAnyOtherBlockOfTheTutorBlocksToo() throws Exception {
		World w = world("other-block");
		UUID id = askAt(w, day(3));
		// a commitment of another kind (an online lesson's block): the same table, the same constraint
		UUID other = UUID.randomUUID();
		this.jdbc.update("insert into tutor_time_blocks (tutor_id, period, source_type, source_id) values (?, tstzrange(?, ?, '[)'), 'BOOKING', ?)", w.tutor().userId(),
				java.sql.Timestamp.from(day(3).plus(Duration.ofMinutes(30))), java.sql.Timestamp.from(day(3).plus(Duration.ofMinutes(90))), other);
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.home_times_busy");
		this.jdbc.update("delete from tutor_time_blocks where source_id = ?", other);
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
		// and the other way round: the home lesson refuses an online hold over it (the same constraint)
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.jdbc.update(
				"insert into tutor_time_blocks (tutor_id, period, source_type, source_id) values (?, tstzrange(?, ?, '[)'), 'BOOKING', ?)", w.tutor().userId(),
				java.sql.Timestamp.from(day(3)), java.sql.Timestamp.from(day(3).plus(Duration.ofMinutes(30))), UUID.randomUUID()))
			.isInstanceOf(org.springframework.dao.DataAccessException.class);
	}

	@Test
	void everyWayAnAgreementEndsTakesItsBlocksWithIt() throws Exception {
		World w = world("release");
		// decline of a proposal is not an agreement; cancel by the tutor, complete after the lessons, the retention job and the learner's deletion are
		UUID byTutor = accepted(w);
		assertThat(blocks(byTutor)).isEqualTo(2);
		call(HttpMethod.POST, TUTOR_HOME + "/" + byTutor + "/cancel", w.tutor(), null, 200);
		assertThat(blocks(byTutor)).isZero();

		UUID completed = accepted(w);
		assertThat(blocks(completed)).isEqualTo(2);
		this.clock.moveTo(day(4).plus(Duration.ofHours(3)));
		call(HttpMethod.POST, TUTOR_HOME + "/" + completed + "/complete", w.tutor(), null, 200);
		assertThat(blocks(completed)).isZero();
		this.clock.reset();

		UUID retained = accepted(w);
		assertThat(blocks(retained)).isEqualTo(2);
		this.clock.moveTo(day(4).plus(Duration.ofDays(40)));
		assertThat(this.maintenance.retain()).isGreaterThanOrEqualTo(1);
		assertThat(dbStatus(retained)).isEqualTo("COMPLETED");
		assertThat(blocks(retained)).isZero();
		this.clock.reset();

		// the learner goes: the request, its agreed times and their blocks go by cascade
		World v = world("release-learner");
		UUID cascaded = accepted(v);
		assertThat(blocks(cascaded)).isEqualTo(2);
		this.jdbc.update("delete from tutoring_learners where id = ?", v.learnerId());
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_time_blocks where source_type = 'HOME_LESSON' and tutor_id = ?", Integer.class, v.tutor().userId())).isZero();
		// the tutor's profile goes: the same
		World x = world("release-tutor");
		accepted(x);
		this.jdbc.update("delete from tutoring_home_requests where tutor_id = ?", x.tutor().userId());
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_time_blocks where source_type = 'HOME_LESSON' and tutor_id = ?", Integer.class, x.tutor().userId())).isZero();
	}

	@Test
	void aTimeThatHasPassedByTheTimeTheTutorAcceptsCannotBeAgreedAndAPausedServiceCannotAccept() throws Exception {
		World w = world("passed");
		// the request must still be waiting when its time has passed (the default wait is 72 hours, which can end before the time of day asked for)
		set("tutoring.home_request_expiry_hours", 720);
		UUID id = askAt(w, day(3));
		this.clock.moveTo(day(3).plus(Duration.ofMinutes(5)));
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.home_times_passed");
		this.clock.reset();
		call(HttpMethod.POST, "/api/v1/tutors/me/services/" + w.serviceId() + "/pause", w.tutor(), null, 200);
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.home_service_unavailable");
		// a paused service takes no new request either, with the same answer as an unknown service
		World b = withAnotherFamily(w, "passed-b");
		assertThat(code(call(HttpMethod.POST, HOME, b.family(), valid(b), 404))).isEqualTo("tutoring.home_tutor_not_found");
	}

	@Autowired
	com.nemaz.school.tutoring.application.HomeRequestMaintenance maintenance;

}
