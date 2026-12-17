package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.tutors.application.TutorDocumentExpiry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What arranged for children ends when a tutor's police clearance expires (U-62, D58): the same response as when a document the minors rule
 * needs is withdrawn, because the expiry flows through the one place that decides who may teach children. Nothing arranged for adults is
 * touched and the tutor stays listed for adults.
 */
@IntegrationTest
class TutorClearanceChildrenTest extends HomeRequestTestSupport {

	@Autowired
	TutorDocumentExpiry job;

	@Autowired
	TutorSafeguardingChecks safeguarding;

	@AfterEach
	void restoreTheClearanceRule() {
		this.jdbc.update("update verification_requirements set validity_months = null where code = 'POLICE_CLEARANCE'");
		this.jdbc.update("delete from tutor_verification_documents where media_id in (select id from media where original_filename = 'clearance.pdf')");
	}

	private int notices(UUID user, String type) {
		return this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and type_code = ?", Integer.class, user, type);
	}

	private void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
		for (int i = 0; i < 150 && !condition.getAsBoolean(); i++) {
			Thread.sleep(100);
		}
		assertThat(condition.getAsBoolean()).as("the listener finished").isTrue();
	}

	@Test
	void anExpiredClearanceEndsTheArrangementsForChildrenAndLeavesTheAdultsAlone() throws Exception {
		World w = world("clearance-expiry");
		World adultFamily = withAnotherFamily(w, "clearance-expiry-adult");
		UUID selfLearner = id(call(HttpMethod.POST, LEARNERS, adultFamily.family(), map("kind", "SELF"), 201), "id");
		// the platform requires a police clearance for children, valid twelve months; this tutor has one that expires tomorrow
		this.jdbc.update("update verification_requirements set required_for_minors = true, validity_months = 12 where code = 'POLICE_CLEARANCE'");
		ZoneId zone = ZoneId.of(this.jdbc.queryForObject("select default_timezone from countries where code = 'ET'", String.class));
		LocalDate today = LocalDate.now(this.clock.withZone(zone));
		LocalDate expires = today.plusDays(1);
		UUID document = readyDocument(w.tutor());
		this.jdbc.update("update media set original_filename = 'clearance.pdf' where id = ?", document);
		this.jdbc.update("""
				insert into tutor_verification_documents (request_id, requirement_id, media_id, status, issued_on, expires_on)
				select r.id, q.id, ?, 'ACCEPTED', ?, ? from tutor_verification_requests r, verification_requirements q
				 where r.tutor_id = ? and q.code = 'POLICE_CLEARANCE' and q.country_code = 'ET' order by r.created_at desc limit 1""", document, expires.minusMonths(12), expires,
				w.tutor().userId());
		assertThat(this.safeguarding.mayTeachMinors(w.tutor().userId())).isTrue();

		UUID child = accepted(w);
		var forAdult = new java.util.LinkedHashMap<>(valid(adultFamily));
		forAdult.put("learnerId", selfLearner);
		forAdult.put("preferredTimes", List.of(time(day(12), 60)));
		UUID adult = id(call(HttpMethod.POST, HOME, adultFamily.family(), forAdult, 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + adult + "/accept", w.tutor(), null, 200);

		// the day before: nothing happens
		this.job.run();
		assertThat(dbStatus(child)).isEqualTo("ACCEPTED");
		// the day it stops counting: the tutor is no longer offered for children (at once) and what was arranged for children ends (through the event)
		this.clock.moveTo(expires.atStartOfDay(zone).toInstant().plus(Duration.ofHours(10)));
		assertThat(this.safeguarding.mayTeachMinors(w.tutor().userId())).isFalse();
		this.job.run();
		await(() -> "CANCELLED".equals(dbStatus(child)));
		assertThat(this.jdbc.queryForMap("select closed_by, reason_code from tutoring_home_requests where id = ?", child)).containsEntry("closed_by", "SYSTEM");
		assertThat(notices(w.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isEqualTo(1);
		// the adult's lesson stands, and the tutor is still listed for adults
		assertThat(dbStatus(adult)).isEqualTo("ACCEPTED");
		assertThat(notices(adultFamily.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isZero();
		assertThat(visible(adultFamily.family(), w.tutor())).isTrue();
		// a second pass changes and tells nobody again
		this.job.run();
		Thread.sleep(1000);
		assertThat(notices(w.family().userId(), "TUTORING_HOME_REQUEST_CANCELLED")).isEqualTo(1);
		// a new request for a child is refused as for any tutor who does not meet the rule: the same answer as an unknown tutor
		call(HttpMethod.POST, HOME, w.family(), valid(w), 404);
	}

}
