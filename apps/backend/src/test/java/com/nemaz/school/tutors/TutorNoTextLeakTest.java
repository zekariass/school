package com.nemaz.school.tutors;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The canary of the tutor module: what a tutor writes (headline, bio, subjects, qualification titles and institutions), the name of
 * an identity document's file and what a reviewer writes (the note) never reach an audit row, an event, a notification, or the
 * tutor's own view of the review. The same flows run with planted markers and then every place that must stay clean is searched.
 */
@IntegrationTest
class TutorNoTextLeakTest extends TutorTestSupport {

	private static final String MARKER = "CANARY-TUTOR";

	@Test
	void textsAndReviewerNotesStayInTheirOwnTables() throws Exception {
		Persona tutor = adult("canary-tutor");
		Persona reviewer = reviewer("canary-reviewer");
		call(HttpMethod.POST, TUTORS + "/me", tutor, map("countryCode", COUNTRY, "adultConfirmed", true, "headline", MARKER + "-headline", "bio", MARKER + "-bio"), 201);
		acceptTerms(tutor);
		call(HttpMethod.PUT, TUTORS + "/me/subjects", tutor, map("subjects", List.of(MARKER + "-subject")), 200);
		UUID doc = readyDocument(tutor);
		this.jdbc.update("update media set original_filename = ? where id = ?", MARKER + "-passport-of-the-tutor.pdf", doc);
		UUID certificate = readyDocument(tutor);
		call(HttpMethod.POST, TUTORS + "/me/qualifications", tutor,
				map("type", "DEGREE", "title", MARKER + "-title", "institution", MARKER + "-institution", "documentMediaId", certificate), 201);
		attach(tutor, "NATIONAL_ID", doc, 200);
		UUID request = id(call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 200), "requestId");
		JsonNode detail = call(HttpMethod.GET, REVIEW + "/verification-requests/" + request, reviewer, null, 200);
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/NATIONAL_ID", reviewer, map("decision", "REJECTED", "reasonCode", "UNREADABLE"), 200);
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/qualifications/" + id(detail.get("qualifications").get(0), "id"), reviewer,
				map("decision", "REJECTED", "reasonCode", "MISMATCH"), 200);
		call(HttpMethod.POST, REVIEW + "/verification-requests/" + request + "/decision", reviewer,
				map("decision", "NEEDS_INFO", "reasonCode", "UNREADABLE", "note", MARKER + "-reviewer-note"), 200);
		// the note is kept for reviewers and shown to nobody else
		assertThat(call(HttpMethod.GET, REVIEW + "/verification-requests/" + request, reviewer, null, 200).get("reviewerNotes").asString()).isEqualTo(MARKER + "-reviewer-note");
		String tutorViews = call(HttpMethod.GET, TUTORS + "/me/verification", tutor, null, 200) + " " + call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200);
		assertThat(tutorViews).doesNotContain(MARKER + "-reviewer-note").doesNotContain("reviewerNotes");
		// replace the document, submit again, verify, list, change, suspend: every kind of action once
		attach(tutor, "NATIONAL_ID", readyDocument(tutor), 200);
		call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 200);
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/NATIONAL_ID", reviewer, map("decision", "ACCEPTED"), 200);
		call(HttpMethod.POST, REVIEW + "/verification-requests/" + request + "/decision", reviewer, map("decision", "VERIFY", "note", MARKER + "-second-note"), 200);
		call(HttpMethod.POST, TUTORS + "/me/listing/submit", tutor, null, 200);
		int rev = call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200).get("contentRev").asInt();
		call(HttpMethod.POST, REVIEW + "/" + tutor.userId() + "/listing/decision", reviewer, map("decision", "REJECT", "reasonCode", "OTHER", "contentRev", rev), 204);
		call(HttpMethod.PATCH, TUTORS + "/me", tutor, map("bio", MARKER + "-new-bio"), 200);
		call(HttpMethod.POST, TUTORS + "/me/qualifications", tutor, map("type", "EXPERIENCE", "title", MARKER + "-later"), 201);
		// the directory profile (M26): the neighbourhood name the tutor typed is public text, and stays out of audit, events and notifications
		call(HttpMethod.PUT, TUTORS + "/me/locations", tutor, map("locations", List.of(map("areaId", area("canary-area"), "neighbourhood", MARKER + "-neighbourhood"))), 200);
		call(HttpMethod.PUT, TUTORS + "/me/availability", tutor, map("slots", List.of(map("dayOfWeek", 1, "startTime", "09:00", "endTime", "11:00"))), 200);
		call(HttpMethod.PATCH, TUTORS + "/me/directory", tutor, map("teachesOnline", true, "rateFromMinor", 25000, "rateUnit", "HOUR", "currencyCode", "ETB"), 200);
		call(HttpMethod.POST, REVIEW + "/" + tutor.userId() + "/suspend", reviewer, map("reasonCode", "OTHER"), 204);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where action like 'tutor.%' or action = 'media.read'",
				String.class);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'tutor.%'", Integer.class)).isGreaterThan(10);
		assertThat(audit).isNotEmpty().allSatisfy((row) -> assertThat(row).doesNotContain(MARKER).doesNotContain("passport"));
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication", String.class);
		assertThat(events).allSatisfy((event) -> assertThat(event).doesNotContain(MARKER));
		List<String> notes = new ArrayList<>(this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where user_id = ?", String.class, tutor.userId()));
		assertThat(notes).hasSizeGreaterThanOrEqualTo(4).allSatisfy((text) -> assertThat(text).doesNotContain(MARKER).doesNotContain("UNREADABLE").doesNotContain("MISMATCH"));
		// the planted text exists where it belongs
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_qualifications where title like '" + MARKER + "%'", Integer.class)).isEqualTo(2);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_locations where neighbourhood like '" + MARKER + "%'", Integer.class)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select reviewer_notes from tutor_verification_requests where id = ?", String.class, request)).contains(MARKER);
	}

}
