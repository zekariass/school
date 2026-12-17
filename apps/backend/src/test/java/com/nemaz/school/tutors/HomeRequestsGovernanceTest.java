package com.nemaz.school.tutors;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Home tutorials in data governance (M48): the family's export holds their own requests, requirements and (while it can be read) the address
 * they gave; a tutor's export holds ids, state and times only, never the family, the learner, the text or the address; erasure deletes both
 * sides' requests with the sealed addresses; a learner with a live request cannot be deleted.
 */
@IntegrationTest
class HomeRequestsGovernanceTest extends HomeRequestTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("tutoring")).findFirst().orElseThrow();
	}

	private ErasureContext context(UUID subject) {
		return new ErasureContext(Ids.newId(), subject, subject, Set.of());
	}

	@Test
	void theFamilyExportHoldsTheirOwnRequestAndAddressAndTheTutorExportHoldsNeitherTheFamilyNorTheTextNorTheAddress() throws Exception {
		World w = world("gov");
		var body = new java.util.LinkedHashMap<>(valid(w));
		body.put("requirements", "GOVREQUIREMENTS shy child");
		UUID id = id(call(HttpMethod.POST, HOME, w.family(), body, 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "GOVADDRESS street 9"), 204);
		World other = withAnotherFamily(w, "gov-other");
		var otherBody = new java.util.LinkedHashMap<>(valid(other));
		otherBody.put("requirements", "GOVOTHERTEXT");
		call(HttpMethod.POST, HOME, other.family(), otherBody, 201);

		ExportSection family = hook().export(new DataSubject(w.family().userId()));
		String text = family.data().toString();
		assertThat(text).contains("GOVREQUIREMENTS", "GOVADDRESS", id.toString(), w.tutor().userId().toString()).doesNotContain("GOVOTHERTEXT");
		assertThat(envelope(id)).doesNotContain("GOVADDRESS");

		ExportSection tutor = hook().export(new DataSubject(w.tutor().userId()));
		String received = tutor.data().toString();
		assertThat(received).contains(id.toString(), "ACCEPTED").doesNotContain("GOVREQUIREMENTS").doesNotContain("GOVADDRESS").doesNotContain("GOVOTHERTEXT")
			.doesNotContain(w.family().userId().toString()).doesNotContain(w.learnerId().toString());
		assertThat(tutor.data()).containsKey("homeRequestsReceived").doesNotContainKey("homeRequests");
		// a person with nothing exports nothing
		assertThat(hook().export(new DataSubject(family("gov-nobody").userId())).isEmpty()).isTrue();
	}

	@Test
	void theExportOfTheAddressIsAuditedAsAReadAndLeavesItOutWhenTheLinkNoLongerHolds() throws Exception {
		World w = world("gov-export");
		UUID school = this.personas.newSchool("gov-export-" + UUID.randomUUID().toString().substring(0, 8));
		UUID child = this.personas.newStudent(school, "GovExportKid");
		this.personas.setDateOfBirth(child, java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(10));
		this.personas.linkGuardian(child, w.family().userId(), "ACTIVE", false);
		UUID learner = id(call(HttpMethod.POST, LEARNERS, w.family(), map("kind", "LINKED", "studentId", child), 201), "id");
		var linked = new java.util.LinkedHashMap<>(valid(w));
		linked.put("learnerId", learner);
		UUID id = id(call(HttpMethod.POST, HOME, w.family(), linked, 201), "id");
		call(HttpMethod.POST, TUTOR_HOME + "/" + id + "/accept", w.tutor(), null, 200);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "GOVEXPORT street 1"), 204);
		int before = this.jdbc.queryForObject("select count(*) from audit_logs where action = 'tutoring.home_address.read' and metadata::text like '%EXPORT%'", Integer.class);
		assertThat(hook().export(new DataSubject(w.family().userId())).data().toString()).contains("GOVEXPORT");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'tutoring.home_address.read' and metadata::text like '%EXPORT%'", Integer.class))
			.isEqualTo(before + 1);
		// the link is restricted: the family may no longer act for the child, so the export carries no address (only that one is stored)
		this.jdbc.update("update student_guardians set custody_restricted = true where student_id = ? and guardian_id = ?", child, w.family().userId());
		String text = hook().export(new DataSubject(w.family().userId())).data().toString();
		assertThat(text).doesNotContain("GOVEXPORT").contains("addressStored");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'tutoring.home_address.read' and metadata::text like '%EXPORT%'", Integer.class))
			.isEqualTo(before + 1);
	}

	@Test
	void anAddressThatCanNoLongerBeReadIsNotExportedEither() throws Exception {
		World w = world("gov-window");
		UUID id = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "GOVLATE street 3"), 204);
		this.clock.moveTo(day(4).plus(java.time.Duration.ofDays(40)));
		String text = hook().export(new DataSubject(w.family().userId())).data().toString();
		assertThat(text).doesNotContain("GOVLATE").contains("addressStored");
	}

	@Test
	void erasureDeletesTheRequestsOfBothSidesWithTheirSealedAddressesAndIsIdempotent() throws Exception {
		World w = world("gov-erase");
		UUID id = accepted(w);
		call(HttpMethod.PUT, HOME + "/" + id + "/address", w.family(), map("address", "GOVERASE street 7"), 204);
		World other = withAnotherFamily(w, "gov-erase-other");
		UUID otherId = asked(other);
		// the other family's erasure leaves the first family's request alone
		assertThat(hook().erase(context(other.family().userId())).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where id = ?", Integer.class, otherId)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where id = ?", Integer.class, id)).isEqualTo(1);
		// the tutor's erasure removes what was addressed to them, the times with it
		assertThat(hook().erase(context(w.tutor().userId())).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where id = ?", Integer.class, id)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_request_times where request_id = ?", Integer.class, id)).isZero();
		assertThat(hook().erase(context(w.tutor().userId())).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
		// the family's erasure removes their own (a fresh one, with an address)
		World again = world("gov-erase-2");
		UUID second = accepted(again);
		call(HttpMethod.PUT, HOME + "/" + second + "/address", again.family(), map("address", "GOVERASE street 8"), 204);
		assertThat(hook().erase(context(again.family().userId())).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where id = ?", Integer.class, second)).isZero();
		assertThat(hook().erase(context(again.family().userId())).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void aLearnerWithALiveRequestCannotBeDeletedAndAnEndedOneTakesItsRequestWithIt() throws Exception {
		World w = world("gov-learner");
		UUID id = asked(w);
		assertThat(code(call(HttpMethod.DELETE, LEARNERS + "/" + w.learnerId(), w.family(), null, 409))).isEqualTo("tutoring.learner_has_bookings");
		call(HttpMethod.POST, HOME + "/" + id + "/cancel", w.family(), null, 200);
		call(HttpMethod.DELETE, LEARNERS + "/" + w.learnerId(), w.family(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_home_requests where id = ?", Integer.class, id)).isZero();
	}

}
