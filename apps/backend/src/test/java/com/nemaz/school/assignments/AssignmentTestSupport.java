package com.nemaz.school.assignments;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.portfolio.PortfolioTestSupport;
import com.nemaz.school.support.MediaFixtures;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;

import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * A school with classes and the people around them (the portfolio fixture: class 1A with LEAD, CO_TEACHER, a Maths and an Art
 * SUBJECT_TEACHER and an ASSISTANT; students Abel (s1), Bethlehem (s2), Chala (s3); guardians of s1 and s2, a custody-restricted, a
 * revoked and a pending guardian of s1; class 2B with its own teacher and student; another school) with the assignments feature
 * switched on and Maths and Art taught in the class. Files are real uploads through the media API.
 */
public abstract class AssignmentTestSupport extends PortfolioTestSupport {

	@Autowired
	protected PlatformConfigurationService configuration;

	/** A fixture school with the feature on (it ships off). */
	protected Pf fixture(String label) {
		Pf p = pf(label);
		enable(p.schoolId());
		for (UUID subject : List.of(p.mathsId(), p.artId())) {
			this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?)", p.classId(), subject, p.schoolId());
		}
		return p;
	}

	protected void enable(UUID schoolId) {
		this.configuration.setFeatureOverride("assignments", SettingScope.school(schoolId), true, null, this.personas.platformAdmin().userId());
	}

	protected static String base(Pf p) {
		return "/api/v1/schools/" + p.schoolId() + "/assignments";
	}

	protected static String one(Pf p, Object assignment) {
		return base(p) + "/" + assignment;
	}

	protected static String submissions(Pf p, UUID assignment) {
		return one(p, assignment) + "/submissions";
	}

	protected Instant in(Duration d) {
		return this.clock.instant().plus(d);
	}

	/** The body of an assignment of class 1A, PUBLISHED at once, due in three days; {@code extra} pairs override, add or (null value) remove. */
	protected Map<String, Object> assignmentBody(Pf p, Object... extra) {
		Map<String, Object> map = body("classId", p.classId(), "assignmentType", "HOMEWORK", "title", "Fractions", "instructions",
				"Do exercise 4", "mode", "PUBLISH", "dueAt", in(Duration.ofDays(3)).toString());
		for (int i = 0; i < extra.length; i += 2) {
			if (extra[i + 1] == null) {
				map.remove((String) extra[i]);
			}
			else {
				map.put((String) extra[i], extra[i + 1]);
			}
		}
		return map;
	}

	/** The lead creates an assignment (PUBLISHED at once unless the extras say otherwise); returns its id. */
	protected UUID assignment(Pf p, Object... extra) throws Exception {
		return id(call(HttpMethod.POST, base(p), p.lead(), assignmentBody(p, extra), 201));
	}

	/** An attempt started by {@code who} for {@code student} (null: themself) with a fresh clientOpId. */
	protected JsonNode start(Pf p, UUID assignment, Persona who, UUID student, String text, String mode, int status) throws Exception {
		Map<String, Object> request = body("clientOpId", newId(), "textContent", text, "mode", mode);
		if (student != null) {
			request.put("studentId", student);
		}
		return call(HttpMethod.POST, submissions(p, assignment), who, request, status);
	}

	protected JsonNode submitText(Pf p, UUID assignment, Persona student, String text) throws Exception {
		return start(p, assignment, student, null, text, "SUBMIT", 201);
	}

	protected JsonNode review(Pf p, UUID assignment, UUID submission, Persona who, String action, String feedback, int status) throws Exception {
		return call(HttpMethod.POST, submissions(p, assignment) + "/" + submission + "/review", who, body("action", action, "feedback", feedback),
				status);
	}

	// --- uploads (SCHOOL context of the fixture school) -------------------------------------------

	protected UUID file(Persona who, UUID schoolId, String purpose, String name, String mime, byte[] content) throws Exception {
		return UUID.fromString(uploadReady(who, purpose, name, mime, content, school(schoolId)).get("id").asString());
	}

	protected UUID submissionPhoto(Persona who, UUID schoolId) throws Exception {
		return file(who, schoolId, "SUBMISSION", "work.jpg", "image/jpeg", MediaFixtures.jpeg(64, 48));
	}

	protected UUID submissionPdf(Persona who, UUID schoolId) throws Exception {
		return file(who, schoolId, "SUBMISSION", "work.pdf", "application/pdf", MediaFixtures.pdf(1));
	}

	protected UUID assignmentPdf(Persona who, UUID schoolId) throws Exception {
		return file(who, schoolId, "ASSIGNMENT", "sheet.pdf", "application/pdf", MediaFixtures.pdf(1));
	}

	/** The status of the signed-link call: an image is asked for its SMALL variant, a document (PDF) for its link without a variant. */
	@Override
	protected int mediaUrlStatus(Persona who, Object mediaId) throws Exception {
		String mime = this.jdbc.queryForObject("select mime_type from media where id = ?", String.class, UUID.fromString(mediaId.toString()));
		String variant = mime.startsWith("image/") ? "?variant=SMALL" : "";
		return perform(HttpMethod.GET, "/api/v1/media/" + mediaId + "/url" + variant, who, null).andReturn().getResponse().getStatus();
	}

	protected static String status(JsonNode view) {
		return view.get("status").asString();
	}

}
