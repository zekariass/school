package com.nemaz.school.attendance;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * QR check-in when the limiter's backend (Redis) fails: the static scan and the rotating-code check-in answer 503
 * {@code rate_limit.unavailable} before the token or code is looked at, so nothing is marked and nothing enters the
 * check-in ledger; manual marking (no limiter) keeps working.
 */
@IntegrationTest
class CheckinOutageApiTest extends QrTestSupport {

	@Autowired
	ControllableRateLimitStore store;

	@AfterEach
	void redisBack() {
		this.store.restore();
	}

	@Test
	void scansAndCheckInsFailClosedAndRecordNothing() throws Exception {
		Setup s = setup("Outage scan school");
		methods(s, ALL_METHODS.toArray(String[]::new));
		atNoon();
		String token = issue(s, s.s1());
		UUID session = openCode(s);

		this.store.set(State.DOWN);
		JsonNode scan = call(HttpMethod.POST, s.rollUrl() + "/scans", s.lead(), map("token", token), 503);
		assertThat(scan.get("code").asString()).isEqualTo("rate_limit.unavailable");
		JsonNode checkIn = checkIn(s, session, s.student1(), currentCode(session), 503);
		assertThat(checkIn.get("code").asString()).isEqualTo("rate_limit.unavailable");

		assertThat(this.jdbc.queryForObject("select count(*) from attendance_checkins where school_id = ?", Integer.class,
				s.schoolId())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from attendance_records where school_id = ?", Integer.class,
				s.schoolId())).isZero();

		this.store.restore();
		assertThat(scan(s, s.lead(), token, 200).get("result").asString()).isEqualTo("ACCEPTED");
	}

}
