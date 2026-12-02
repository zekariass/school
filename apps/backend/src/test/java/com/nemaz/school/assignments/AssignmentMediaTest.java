package com.nemaz.school.assignments;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.media.application.MediaScanSweep;
import com.nemaz.school.media.domain.ScanResult;
import com.nemaz.school.support.ControllableScanner;
import com.nemaz.school.support.MediaFixtures;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The files of assignments and submissions (media purposes ASSIGNMENT and SUBMISSION, R-30, U-11): who may upload, who may read what
 * is attached, never classmates, and a document that is being scanned or was quarantined is never attached, read or served.
 */
@IntegrationTest
class AssignmentMediaTest extends AssignmentTestSupport {

	@Autowired
	ControllableScanner scanner;

	@Autowired
	MediaScanSweep sweep;

	@AfterEach
	void healthyScanner() {
		this.scanner.reset();
	}

	private int upload(Persona who, UUID school, String purpose, String mime) throws Exception {
		return requestUpload(who, purpose, "f", mime, 1000, school(school)).andReturn().getResponse().getStatus();
	}

	private String mediaStatus(UUID id) {
		return this.jdbc.queryForObject("select status from media where id = ?", String.class, id);
	}

	/** Requests, PUTs and completes an upload; returns the media id whatever state the pipeline leaves it in. */
	private UUID uploadDocument(Persona who, UUID school, String purpose, byte[] content) throws Exception {
		JsonNode ticket = newUpload(who, purpose, "work.pdf", "application/pdf", content, school(school));
		assertThat(putToStorage(ticket.get("upload"), content, "application/pdf")).isEqualTo(200);
		complete(who, ticket.get("mediaId").asString()).andReturn();
		return UUID.fromString(ticket.get("mediaId").asString());
	}

	private static byte[] infectedPdf() {
		byte[] base = MediaFixtures.pdf(1);
		byte[] tail = ("\n%" + ControllableScanner.MALWARE).getBytes(StandardCharsets.ISO_8859_1);
		byte[] all = new byte[base.length + tail.length];
		System.arraycopy(base, 0, all, 0, base.length);
		System.arraycopy(tail, 0, all, base.length, tail.length);
		return all;
	}

	@Test
	void whoMayUploadForWhichPurpose() throws Exception {
		Pf p = fixture("med-up");
		for (Persona teacher : List.of(p.lead(), p.co(), p.mathsTeacher(), p.artTeacher())) {
			assertThat(upload(teacher, p.schoolId(), "ASSIGNMENT", "application/pdf")).as(teacher.name()).isEqualTo(201);
			assertThat(upload(teacher, p.schoolId(), "SUBMISSION", "image/jpeg")).as(teacher.name()).isEqualTo(403);
		}
		for (Persona other : List.of(p.assistant(), p.student1(), p.guardian1(), p.admin(), p.adminB(), p.otherTeacher())) {
			assertThat(upload(other, p.schoolId(), "ASSIGNMENT", "image/jpeg")).as(other.name()).isEqualTo(other == p.otherTeacher() ? 201 : 403);
		}
		for (Persona child : List.of(p.student1(), p.student2(), p.guardian1(), p.guardian2())) {
			assertThat(upload(child, p.schoolId(), "SUBMISSION", "application/pdf")).as(child.name()).isEqualTo(201);
		}
		for (Persona refused : List.of(p.lead(), p.admin(), p.restricted(), p.revoked(), p.pending(), p.withdrawnStudent(), p.adminB(), p.studentB())) {
			assertThat(upload(refused, p.schoolId(), "SUBMISSION", "image/jpeg")).as(refused.name()).isEqualTo(403);
		}
		// only images and PDFs
		for (String mime : List.of("video/mp4", "audio/mpeg", "image/gif", "text/csv")) {
			assertThat(upload(p.student1(), p.schoolId(), "SUBMISSION", mime)).as(mime).isEqualTo(400);
			assertThat(upload(p.lead(), p.schoolId(), "ASSIGNMENT", mime)).as(mime).isEqualTo(400);
		}
		// a school without the feature offers neither
		Pf off = pf("med-off");
		assertThat(upload(off.lead(), off.schoolId(), "ASSIGNMENT", "image/jpeg")).isEqualTo(403);
		assertThat(upload(off.student1(), off.schoolId(), "SUBMISSION", "image/jpeg")).isEqualTo(403);
	}

	@Test
	void aSubmissionsFilesAreReadByTheStudentTheirGuardiansAndTheReviewersOnceHandedIn() throws Exception {
		Pf p = fixture("med-sub");
		UUID a = assignment(p);
		UUID photo = submissionPhoto(p.student1(), p.schoolId());
		UUID pdf = submissionPdf(p.student1(), p.schoolId());
		// before it is attached, the uploader only
		assertThat(mediaUrlStatus(p.student1(), photo)).isEqualTo(200);
		for (Persona other : List.of(p.guardian1(), p.lead(), p.student2())) {
			assertThat(mediaUrlStatus(other, photo)).as(other.name()).isEqualTo(404);
		}
		JsonNode draft = call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", newId(), "textContent", "with files", "mode", "DRAFT",
				"mediaIds", List.of(photo, pdf)), 201);
		assertThat(draft.get("files")).hasSize(2);
		UUID id = id(draft);
		// a draft: the student and their guardian, nobody else
		for (Persona reader : List.of(p.student1(), p.guardian1())) {
			assertThat(mediaUrlStatus(reader, photo)).as(reader.name()).isEqualTo(200);
		}
		for (Persona blind : List.of(p.lead(), p.co(), p.admin(), p.student2(), p.guardian2(), p.restricted(), p.revoked(), p.adminB())) {
			assertThat(mediaUrlStatus(blind, photo)).as(blind.name()).isEqualTo(404);
		}
		// handed in: the reviewing teachers too, still not the classmates, the others' parents, the assistant, the manager
		call(HttpMethod.POST, submissions(p, a) + "/" + id + "/submit", p.student1(), null, 200);
		for (UUID media : List.of(photo, pdf)) {
			for (Persona reader : List.of(p.student1(), p.guardian1(), p.lead(), p.co())) {
				assertThat(mediaUrlStatus(reader, media)).as(reader.name()).isEqualTo(200);
			}
			for (Persona blind : List.of(p.assistant(), p.admin(), p.artTeacher(), p.mathsTeacher(), p.student2(), p.student3(), p.guardian2(), p.restricted(),
					p.revoked(), p.pending(), p.otherTeacher(), p.otherStudent(), p.adminB(), p.studentB(), p.withdrawnStudent())) {
				assertThat(mediaUrlStatus(blind, media)).as(blind.name()).isEqualTo(404);
			}
		}
		// the guardian loses the files with the link, the student does not
		this.jdbc.update("update student_guardians set status = 'REVOKED', revoked_at = now() where guardian_id = ? and student_id = ?",
				p.guardian1().userId(), p.s1());
		assertThat(mediaUrlStatus(p.guardian1(), photo)).isEqualTo(404);
		assertThat(mediaUrlStatus(p.student1(), photo)).isEqualTo(200);
		// a subject teacher reviews the assignments of their subject, and then reads those files
		UUID maths = assignment(p, "subjectId", p.mathsId());
		UUID photo2 = submissionPhoto(p.student2(), p.schoolId());
		JsonNode s2 = start(p, maths, p.student2(), null, "x", "SUBMIT", 201);
		assertThat(s2.get("id")).isNotNull();
		call(HttpMethod.PATCH, submissions(p, maths) + "/" + id(s2), p.student2(), body("mediaIds", List.of(photo2)), 409); // handed in: no longer a draft
		UUID withFile = id(start(p, maths, p.student3(), null, "x", "DRAFT", 201));
		UUID photo3 = submissionPhoto(p.student3(), p.schoolId());
		call(HttpMethod.PATCH, submissions(p, maths) + "/" + withFile, p.student3(), body("mediaIds", List.of(photo3)), 200);
		call(HttpMethod.POST, submissions(p, maths) + "/" + withFile + "/submit", p.student3(), null, 200);
		assertThat(mediaUrlStatus(p.mathsTeacher(), photo3)).isEqualTo(200);
		assertThat(mediaUrlStatus(p.artTeacher(), photo3)).isEqualTo(404);
	}

	@Test
	void aFileIsUsedOnceByItsUploaderAndOfTheRightKind() throws Exception {
		Pf p = fixture("med-use");
		UUID a = assignment(p);
		UUID photo = submissionPhoto(p.student1(), p.schoolId());
		// somebody else's upload does not exist for you; the guardian's own upload is the guardian's to attach
		assertThat(code(call(HttpMethod.POST, submissions(p, a), p.student2(), body("clientOpId", newId(), "mediaIds", List.of(photo), "textContent", "x"), 404)))
			.isEqualTo("media.not_found");
		JsonNode first = call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", newId(), "mediaIds", List.of(photo), "mode", "DRAFT"), 201);
		UUID b = assignment(p);
		assertThat(code(call(HttpMethod.POST, submissions(p, b), p.student1(), body("clientOpId", newId(), "mediaIds", List.of(photo), "mode", "DRAFT"), 409)))
			.isEqualTo("assignments.file_already_attached");
		assertThat(first.get("files")).hasSize(1);
		// the same file twice, too many files, a file of another purpose
		UUID other = submissionPhoto(p.student1(), p.schoolId());
		assertThat(code(call(HttpMethod.POST, submissions(p, b), p.student1(), body("clientOpId", newId(), "mediaIds", List.of(other, other)), 400)))
			.isEqualTo("assignments.file_already_attached");
		UUID portfolioPhoto = photo(p.student1(), p.schoolId());
		assertThat(code(call(HttpMethod.POST, submissions(p, b), p.student1(), body("clientOpId", newId(), "mediaIds", List.of(portfolioPhoto)), 400)))
			.isEqualTo("media.purpose_mismatch");
		// kinds follow the submission types of the assignment
		UUID photosOnly = assignment(p, "submissionTypes", List.of("PHOTO"));
		UUID pdf = submissionPdf(p.student1(), p.schoolId());
		assertThat(code(call(HttpMethod.POST, submissions(p, photosOnly), p.student1(), body("clientOpId", newId(), "mediaIds", List.of(pdf)), 400)))
			.isEqualTo("assignments.file_kind_not_allowed");
		UUID textOnly = assignment(p, "submissionTypes", List.of("TEXT"));
		assertThat(code(call(HttpMethod.POST, submissions(p, textOnly), p.student1(), body("clientOpId", newId(), "mediaIds", List.of(other)), 400)))
			.isEqualTo("assignments.type_not_allowed");
		// a file removed from a draft is discarded
		call(HttpMethod.PATCH, submissions(p, a) + "/" + id(first), p.student1(), body("mediaIds", List.of()), 200);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(mediaStatus(photo)).isEqualTo("DELETED"));
		assertThat(mediaUrlStatus(p.student1(), photo)).isEqualTo(404);
	}

	@Test
	void aDocumentBeingScannedOrQuarantinedIsNeverAttachedReadOrServed() throws Exception {
		Pf p = fixture("med-scan");
		UUID a = assignment(p);
		// quarantined: the scan found something
		UUID infected = uploadDocument(p.student1(), p.schoolId(), "SUBMISSION", infectedPdf());
		await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(mediaStatus(infected)).isEqualTo("QUARANTINED"));
		assertThat(code(call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", newId(), "mediaIds", List.of(infected), "mode", "DRAFT"), 409)))
			.isEqualTo("media.quarantined");
		for (Persona who : List.of(p.student1(), p.guardian1(), p.lead(), p.student2(), p.adminB())) {
			assertThat(mediaUrlStatus(who, infected)).as(who.name()).isIn(404, 409); // the uploader is told why, nobody gets a link
		}
		assertThat(this.jdbc.queryForObject("select count(*) from submission_attachments where media_id = ?", Integer.class, infected)).isZero();

		// still being scanned: the scanner is down, the document waits
		this.scanner.failWith(ScanResult.error("timeout", true));
		UUID waiting = uploadDocument(p.student1(), p.schoolId(), "SUBMISSION", MediaFixtures.pdf(1));
		await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(mediaStatus(waiting)).isEqualTo("SCANNING"));
		assertThat(code(call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", newId(), "mediaIds", List.of(waiting), "mode", "DRAFT"), 409)))
			.isEqualTo("media.scan_pending");
		assertThat(mediaUrlStatus(p.student1(), waiting)).isEqualTo(409);
		for (Persona who : List.of(p.guardian1(), p.lead(), p.student2(), p.adminB())) {
			assertThat(mediaUrlStatus(who, waiting)).as(who.name()).isEqualTo(404);
		}
		// the teacher's attachments follow the same rule
		UUID waitingSheet = uploadDocument(p.lead(), p.schoolId(), "ASSIGNMENT", MediaFixtures.pdf(1));
		await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(mediaStatus(waitingSheet)).isEqualTo("SCANNING"));
		assertThat(code(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "mediaIds", List.of(waitingSheet)), 409))).isEqualTo("media.scan_pending");

		// the scanner comes back: the scan completes and the file attaches
		this.scanner.reset();
		this.jdbc.update("update media set scan_next_at = now() - interval '1 hour' where id in (?, ?)", waiting, waitingSheet);
		this.sweep.sweep();
		await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(mediaStatus(waiting)).isEqualTo("READY"));
		JsonNode view = call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", newId(), "mediaIds", List.of(waiting), "mode", "DRAFT"), 201);
		assertThat(view.get("files")).hasSize(1);
	}

	@Test
	void theFilesOfAnAssignmentFollowTheAssignment() throws Exception {
		Pf p = fixture("med-asg");
		UUID sheet = assignmentPdf(p.lead(), p.schoolId());
		// before it is attached, the uploader only; the co-teacher cannot attach somebody else's upload
		assertThat(mediaUrlStatus(p.lead(), sheet)).isEqualTo(200);
		assertThat(mediaUrlStatus(p.co(), sheet)).isEqualTo(404);
		assertThat(code(call(HttpMethod.POST, base(p), p.co(), assignmentBody(p, "mediaIds", List.of(sheet)), 404))).isEqualTo("media.not_found");
		// a draft: its reviewing teachers
		UUID draft = id(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "mode", "DRAFT", "subjectId", p.mathsId(), "mediaIds", List.of(sheet)), 201));
		assertThat(mediaUrlStatus(p.lead(), sheet)).isEqualTo(200);
		assertThat(mediaUrlStatus(p.mathsTeacher(), sheet)).isEqualTo(200);
		for (Persona blind : List.of(p.student1(), p.guardian1(), p.assistant(), p.artTeacher(), p.admin(), p.adminB())) {
			assertThat(mediaUrlStatus(blind, sheet)).as(blind.name()).isEqualTo(404);
		}
		// published: the class, their guardians, the other teachers and the manager
		call(HttpMethod.POST, one(p, draft) + "/publish", p.lead(), null, 200);
		for (Persona reader : List.of(p.student1(), p.student2(), p.guardian1(), p.guardian2(), p.assistant(), p.artTeacher(), p.admin(), p.co())) {
			assertThat(mediaUrlStatus(reader, sheet)).as(reader.name()).isEqualTo(200);
		}
		for (Persona blind : List.of(p.restricted(), p.revoked(), p.otherTeacher(), p.otherStudent(), p.adminB(), p.studentB(), p.withdrawnStudent())) {
			assertThat(mediaUrlStatus(blind, sheet)).as(blind.name()).isEqualTo(404);
		}
		// an assignment for some students: the files are theirs only
		UUID sheet2 = assignmentPdf(p.lead(), p.schoolId());
		call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "targetStudentIds", List.of(p.s1()), "mediaIds", List.of(sheet2)), 201);
		assertThat(mediaUrlStatus(p.student1(), sheet2)).isEqualTo(200);
		assertThat(mediaUrlStatus(p.guardian1(), sheet2)).isEqualTo(200);
		for (Persona blind : List.of(p.student2(), p.guardian2())) {
			assertThat(mediaUrlStatus(blind, sheet2)).as(blind.name()).isEqualTo(404);
		}
		// the attachments in the view; replacing them discards the file; a deleted draft takes its files along
		JsonNode seen = get(one(p, draft), p.student1());
		assertThat(seen.get("files")).hasSize(1);
		UUID gone = assignmentPdf(p.lead(), p.schoolId());
		UUID draft2 = id(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, "mode", "DRAFT", "mediaIds", List.of(gone)), 201));
		call(HttpMethod.DELETE, one(p, draft2), p.lead(), null, 204);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(mediaStatus(gone)).isEqualTo("DELETED"));
	}

}
