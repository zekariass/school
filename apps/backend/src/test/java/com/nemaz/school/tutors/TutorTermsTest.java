package com.nemaz.school.tutors;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

/**
 * M27a, the tutor terms (Database_Design §4.27): a policy document of the tutor's country, DRAFT until counsel reviewed it, versioned;
 * a tutor accepts the version in force before the listing can be submitted, and the acceptance is an append-only consent record.
 */
@IntegrationTest
class TutorTermsTest extends TutorTestSupport {

	@Test
	void theTermsInForceAreAcceptedBeforeTheListingIsSubmitted() throws Exception {
		Persona tutor = adult("terms-tutor");
		call(HttpMethod.POST, TUTORS + "/me", tutor, map("countryCode", COUNTRY, "adultConfirmed", true, "headline", "Physics", "bio",
				"Twenty years of physics."), 201);
		JsonNode terms = call(HttpMethod.GET, TUTORS + "/me/terms", tutor, null, 200);
		assertThat(terms.get("accepted").asBoolean()).isFalse();
		assertThat(terms.get("content").asString()).contains("DRAFT").contains("does not run, supervise or guarantee");
		// verified, but the terms not accepted yet
		UUID media = readyDocument(tutor);
		attach(tutor, "NATIONAL_ID", media, 200);
		UUID request = id(call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 200), "requestId");
		Persona reviewer = reviewer("terms-reviewer");
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/NATIONAL_ID", reviewer, map("decision", "ACCEPTED"), 200);
		call(HttpMethod.POST, REVIEW + "/verification-requests/" + request + "/decision", reviewer, map("decision", "VERIFY"), 200);
		assertThat(code(call(HttpMethod.POST, TUTORS + "/me/listing/submit", tutor, null, 409))).isEqualTo("tutor.terms_not_accepted");
		// only the version in force can be accepted
		assertThat(code(call(HttpMethod.POST, TUTORS + "/me/terms/accept", tutor, map("versionId", UUID.randomUUID()), 409)))
			.isEqualTo("consent.version_outdated");
		JsonNode accepted = call(HttpMethod.POST, TUTORS + "/me/terms/accept", tutor, map("versionId", terms.get("versionId").asString()), 200);
		assertThat(accepted.get("accepted").asBoolean()).isTrue();
		call(HttpMethod.POST, TUTORS + "/me/terms/accept", tutor, map("versionId", terms.get("versionId").asString()), 200);
		assertThat(this.jdbc.queryForObject("""
				select count(*) from consent_records where subject_user_id = ? and consent_type = 'TUTOR_TERMS' and decision = 'GRANTED'""",
				Integer.class, tutor.userId())).isEqualTo(1);
		call(HttpMethod.POST, TUTORS + "/me/listing/submit", tutor, null, 200);
		// nobody but a tutor has terms to read or accept
		assertThat(code(call(HttpMethod.GET, TUTORS + "/me/terms", adult("terms-nobody"), null, 404))).isEqualTo("tutor.profile_not_found");
	}

}
