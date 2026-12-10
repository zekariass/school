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
 * The lessons agreed in home requests are commitments of the tutor (M48): {@link BusyTimes} reports them widened by the service's buffer, the
 * acceptance refuses a time that touches another commitment (a home lesson of another family, an online lesson reported by any other bean),
 * and a cancelled or completed arrangement frees its times.
 */
@IntegrationTest
class HomeRequestsBusyTimesTest extends HomeRequestTestSupport {

	@Autowired
	List<BusyTimes> beans;

	private BusyTimes homeBusy() {
		return this.beans.stream().filter((b) -> b.getClass().getName().contains("HomeRequestBusyTimes")).findFirst().orElseThrow();
	}

	private UUID askAt(World w, Instant start) throws Exception {
		return id(call(HttpMethod.POST, HOME, w.family(), body(w, time(start, 60)), 201), "id");
	}

	@Test
	void anAgreedLessonIsBusyWidenedByTheServicesBufferAndOnlyWhileTheArrangementIsOn() throws Exception {
		World w = world("busy");
		UUID id = askAt(w, day(3));
		// asked but not accepted: not a commitment
		assertThat(homeBusy().busy(w.tutor().userId(), day(2), day(5))).isEmpty();
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
		// the service keeps 30 minutes free on each side of a lesson
		List<BusyTimes.Busy> busy = homeBusy().busy(w.tutor().userId(), day(2), day(5));
		assertThat(busy).hasSize(1);
		assertThat(busy.getFirst().startsAt()).isEqualTo(day(3).minus(Duration.ofMinutes(30)));
		assertThat(busy.getFirst().endsAt()).isEqualTo(day(3).plus(Duration.ofMinutes(90)));
		// only the tutor's own, and only what overlaps the window
		assertThat(homeBusy().busy(w.family().userId(), day(2), day(5))).isEmpty();
		assertThat(homeBusy().busy(w.tutor().userId(), day(5), day(6))).isEmpty();
		// the bookable-slot computation reads every bean: the same interval is in the union
		assertThat(this.beans.stream().flatMap((b) -> b.busy(w.tutor().userId(), day(2), day(5)).stream()).toList()).contains(busy.getFirst());
		call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 200);
		assertThat(homeBusy().busy(w.tutor().userId(), day(2), day(5))).isEmpty();
	}

	@Test
	void aTimeThatTouchesAnotherCommitmentCannotBeAccepted() throws Exception {
		World a = world("clash");
		World b = withAnotherFamily(a, "clash-b");
		UUID first = askAt(a, day(3));
		call(HttpMethod.POST, TUTOR_HOME + "/" + first + "/accept", a.tutor(), null, 200);
		// another family asks for 11:00 the same day: inside the first lesson's buffer (until 11:30, and its own buffer reaches back to 10:30)
		UUID second = askAt(b, day(3).plus(Duration.ofHours(1)));
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + second + "/accept", a.tutor(), null, 409))).isEqualTo("tutoring.home_times_busy");
		assertThat(dbStatus(second)).isEqualTo("REQUESTED");
		// the tutor may propose a free time instead and the family accepts it
		call(HttpMethod.POST, TUTOR_HOME + "/" + second + "/propose", a.tutor(), map("proposedTimes", List.of(time(day(3).plus(Duration.ofHours(4)), 60))), 200);
		call(HttpMethod.POST, HOME + "/" + second + "/accept-proposal", b.family(), null, 200);
		// two hours after the first lesson ends there is room; but not for a family who asks for a time that touches it from the other side
		World c = withAnotherFamily(a, "clash-c");
		UUID third = askAt(c, day(3).minus(Duration.ofHours(1)).minus(Duration.ofMinutes(30)));
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + third + "/accept", a.tutor(), null, 409))).isEqualTo("tutoring.home_times_busy");
	}

	@Test
	void anOnlineLessonOrAnyOtherCommitmentReportedByAnotherBeanBlocksToo() throws Exception {
		World w = world("other-bean");
		UUID id = askAt(w, day(3));
		this.busy.add(w.tutor().userId(), day(3).plus(Duration.ofMinutes(30)), day(3).plus(Duration.ofMinutes(90)));
		assertThat(code(call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 409))).isEqualTo("tutoring.home_times_busy");
		this.busy.reset();
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
	}

	@Test
	void aTimeThatHasPassedByTheTimeTheTutorAcceptsCannotBeAgreedAndAPausedServiceCannotAccept() throws Exception {
		World w = world("passed");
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

}
