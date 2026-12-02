package com.nemaz.school.tutors;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.ControllableScanner;
import com.nemaz.school.support.MediaFixtures;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Identity documents (purpose VERIFICATION_DOC): who may upload, who may read, and that the whole pipeline (real upload, real
 * malware scan) is what makes a file attachable. Only the tutor and platform reviewers read a document; no school role, no
 * administrator of a country or organization, no other tutor.
 */
@IntegrationTest
class TutorMediaPolicyTest extends TutorTestSupport {

	private static String url(UUID media) {
		return "/api/v1/media/" + media + "/url";
	}

	private static Map<String, Object> context(Persona owner) {
		return Map.of("type", "USER", "id", owner.userId().toString());
	}

	@Test
	void onlyATutorMayUploadIdentityDocumentsAndOnlyIntoTheirOwnAccount() throws Exception {
		Persona tutor = tutor("upload-tutor");
		Persona plain = adult("upload-plain");
		assertThat(requestUpload(tutor, "VERIFICATION_DOC", "id.pdf", "application/pdf", 100, context(tutor)).andReturn().getResponse().getStatus()).isEqualTo(201);
		// not a tutor: no profile, no upload
		assertThat(requestUpload(plain, "VERIFICATION_DOC", "id.pdf", "application/pdf", 100, context(plain)).andReturn().getResponse().getStatus()).isEqualTo(403);
		// somebody else's account and a school context
		assertThat(requestUpload(tutor, "VERIFICATION_DOC", "id.pdf", "application/pdf", 100, context(plain)).andReturn().getResponse().getStatus()).isEqualTo(403);
		assertThat(requestUpload(tutor, "VERIFICATION_DOC", "id.pdf", "application/pdf", 100, school(this.personas.fixture().schoolA())).andReturn()
			.getResponse().getStatus()).isEqualTo(400);
		// students never get here (no profile)
		Persona student = this.personas.get(Name.STUDENT_A1);
		assertThat(requestUpload(student, "VERIFICATION_DOC", "id.pdf", "application/pdf", 100, context(student)).andReturn().getResponse().getStatus()).isEqualTo(403);
		// a document type the purpose does not take
		assertThat(requestUpload(tutor, "VERIFICATION_DOC", "id.mp4", "video/mp4", 100, context(tutor)).andReturn().getResponse().getStatus()).isEqualTo(400);
	}

	@Test
	void aRealUploadIsScannedAndOnlyACleanFileAttaches() throws Exception {
		Persona tutor = tutor("scan-tutor");
		JsonNode clean = uploadReady(tutor, "VERIFICATION_DOC", "id.pdf", "application/pdf", MediaFixtures.pdf(1), context(tutor));
		UUID cleanId = UUID.fromString(clean.get("id").asString());
		attach(tutor, "NATIONAL_ID", cleanId, 200);
		// an infected file is quarantined and can never be attached, signed or read
		byte[] base = MediaFixtures.pdf(1);
		byte[] infected = new byte[base.length + 200];
		System.arraycopy(base, 0, infected, 0, base.length);
		byte[] marker = ("\n%" + ControllableScanner.MALWARE + "x".repeat(150)).getBytes(StandardCharsets.ISO_8859_1);
		System.arraycopy(marker, 0, infected, base.length, Math.min(marker.length, 200));
		JsonNode ticket = newUpload(tutor, "VERIFICATION_DOC", "bad.pdf", "application/pdf", infected, context(tutor));
		assertThat(putToStorage(ticket.get("upload"), infected, "application/pdf")).isEqualTo(200);
		complete(tutor, ticket.get("mediaId").asString()).andReturn();
		UUID bad = UUID.fromString(ticket.get("mediaId").asString());
		await().atMost(Duration.ofSeconds(60)).untilAsserted(
				() -> assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, bad)).isEqualTo("QUARANTINED"));
		assertThat(code(attach(tutor, "POLICE_CLEARANCE", bad, 409))).isEqualTo("media.quarantined");
		assertThat(code(call(HttpMethod.GET, url(bad), tutor, null, 409))).isEqualTo("media.quarantined");
	}

	@Test
	void theTutorAndPlatformReviewersReadADocumentAndNobodyElseDoes() throws Exception {
		Submitted s = submitted("read-tutor");
		Persona reviewer = reviewer("read-reviewer");
		// the tutor reads their own, and each read is audited with the purpose only
		call(HttpMethod.GET, url(s.media()), s.tutor(), null, 200);
		call(HttpMethod.GET, "/api/v1/media/" + s.media(), s.tutor(), null, 200);
		// reviewers (platform moderators and platform administrators) read it once the request is submitted
		call(HttpMethod.GET, url(s.media()), reviewer, null, 200);
		call(HttpMethod.GET, url(s.media()), this.personas.platformAdmin(), null, 200);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'media.read' and actor_user_id = ? and target_id = ?", Integer.class,
				reviewer.userId(), s.media())).isEqualTo(1);
		String metadata = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'media.read' and actor_user_id = ? and target_id = ?",
				String.class, reviewer.userId(), s.media());
		assertThat(metadata).contains("VERIFICATION_DOC").doesNotContain("id-card").doesNotContain(s.tutor().userId().toString());
		// nobody else: no school role at any level, no other tutor, no support agent or safeguarding lead, no guardian or student
		List<Persona> others = List.of(this.personas.get(Name.SCHOOL_ADMIN_A), this.personas.get(Name.SCHOOL_ADMIN_B), this.personas.get(Name.CAMPUS_ADMIN_A),
				this.personas.get(Name.COUNTRY_ADMIN_ET), this.personas.get(Name.ORG_ADMIN), this.personas.get(Name.TEACHER_LEAD_A),
				this.personas.get(Name.STUDENT_A1), this.personas.get(Name.GUARDIAN_A1), this.personas.get(Name.UNRELATED_ADULT),
				this.personas.supportAgent("read-support"), this.personas.platformLead("read-lead"), this.personas.safeguardingLead(this.personas.fixture().schoolA(),
						"read-school-lead"), tutor("read-other-tutor"));
		for (Persona other : others) {
			assertThat(code(call(HttpMethod.GET, url(s.media()), other, null, 404))).as(other.name()).isEqualTo("media.not_found");
			call(HttpMethod.GET, "/api/v1/media/" + s.media(), other, null, 404);
			call(HttpMethod.DELETE, "/api/v1/media/" + s.media(), other, null, 404);
		}
	}

	@Test
	void aDraftIsTheTutorsOwnAndReviewersDoNotReadItUntilItIsSubmitted() throws Exception {
		Persona tutor = tutor("draft-read-tutor");
		UUID doc = readyDocument(tutor);
		attach(tutor, "NATIONAL_ID", doc, 200);
		Persona reviewer = reviewer("draft-read-reviewer");
		call(HttpMethod.GET, url(doc), reviewer, null, 404);
		call(HttpMethod.GET, url(doc), this.personas.platformAdmin(), null, 404);
		call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 200);
		call(HttpMethod.GET, url(doc), reviewer, null, 200);
		// a file of a tutor that is attached to nothing is not for reviewers either
		UUID loose = readyDocument(tutor);
		call(HttpMethod.GET, url(loose), reviewer, null, 404);
		call(HttpMethod.GET, url(loose), tutor, null, 200);
	}

	@Test
	void aDocumentOfAReviewIsEvidenceAndOnlyAnUnattachedUploadCanBeDeletedByItsTutor() throws Exception {
		Submitted s = submitted("delete-tutor");
		assertThat(code(call(HttpMethod.DELETE, "/api/v1/media/" + s.media(), s.tutor(), null, 403))).isEqualTo("media.forbidden");
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, s.media())).isEqualTo("READY");
		UUID loose = readyDocument(s.tutor());
		call(HttpMethod.DELETE, "/api/v1/media/" + loose, s.tutor(), null, 204);
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, loose)).isEqualTo("DELETED");
		// reviewers cannot delete it either
		assertThat(code(call(HttpMethod.DELETE, "/api/v1/media/" + s.media(), reviewer("delete-reviewer"), null, 403))).isEqualTo("media.forbidden");
	}

	@Test
	void theTutorProfilePhotoAndItsDeletionLeaveTheListingClean() throws Exception {
		Persona tutor = tutor("photo-delete-tutor");
		UUID photo = com.nemaz.school.common.id.Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status, width, height)
				values (?, ?, 'AVATAR', 'USER', ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 1000, 'READY', 10, 10)""", photo, tutor.userId(), tutor.userId(),
				"users/" + tutor.userId() + "/avatar/" + photo + "/original");
		call(HttpMethod.PATCH, TUTORS + "/me", tutor, map("photoMediaId", photo), 200);
		call(HttpMethod.GET, "/api/v1/media/" + photo, reviewer("photo-reviewer"), null, 200);
		call(HttpMethod.DELETE, "/api/v1/media/" + photo, tutor, null, 204);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(absent(call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200), "photoMediaId")).isTrue());
	}

}
