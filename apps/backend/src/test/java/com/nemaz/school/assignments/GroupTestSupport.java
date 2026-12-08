package com.nemaz.school.assignments;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Group work and extensions (M17c): helpers on top of the assignments fixture (class 1A with Abel, Bethlehem and Chala). */
public abstract class GroupTestSupport extends AssignmentTestSupport {

	/** A published group assignment of class 1A, due in three days (extras override the usual body). */
	protected UUID groupAssignment(Pf p, Object... extra) throws Exception {
		Object[] all = new Object[extra.length + 2];
		all[0] = "groupWork";
		all[1] = true;
		System.arraycopy(extra, 0, all, 2, extra.length);
		return assignment(p, all);
	}

	protected static String groupsUrl(Pf p, UUID assignment) {
		return one(p, assignment) + "/groups";
	}

	protected static String extensionsUrl(Pf p, UUID assignment) {
		return one(p, assignment) + "/extensions";
	}

	/** The lead forms a group; returns its id. */
	protected UUID group(Pf p, UUID assignment, String name, UUID... members) throws Exception {
		return id(call(HttpMethod.POST, groupsUrl(p, assignment), p.lead(), body("name", name, "memberIds", List.of(members)), 201));
	}

	protected JsonNode groupBy(Persona who, Pf p, UUID assignment, UUID group) throws Exception {
		for (JsonNode g : get(groupsUrl(p, assignment), who)) {
			if (g.get("id").asString().equals(group.toString())) {
				return g;
			}
		}
		return null;
	}

	/** An extra ACTIVE student of class 1A (with a login of their own). */
	protected Persona student(Pf p, String name) {
		UUID id = this.personas.newStudent(p.schoolId(), name);
		this.personas.addStudentToClass(p.schoolId(), p.classId(), id);
		return this.personas.personaFor(name.toLowerCase() + "-" + id, id);
	}

	protected JsonNode extendStudent(Pf p, UUID assignment, Persona who, UUID student, Instant due, Instant lateUntil, String reason, int status)
			throws Exception {
		Map<String, Object> request = body("studentId", student, "dueAt", due.toString(), "reasonCode", reason);
		if (lateUntil != null) {
			request.put("lateUntil", lateUntil.toString());
		}
		return call(HttpMethod.PUT, extensionsUrl(p, assignment), who, request, status);
	}

	protected JsonNode extendGroup(Pf p, UUID assignment, Persona who, UUID group, Instant due, Instant lateUntil, String reason, int status)
			throws Exception {
		Map<String, Object> request = body("groupId", group, "dueAt", due.toString(), "reasonCode", reason);
		if (lateUntil != null) {
			request.put("lateUntil", lateUntil.toString());
		}
		return call(HttpMethod.PUT, extensionsUrl(p, assignment), who, request, status);
	}

	/** The member's view of a group hand-in: an attempt for the group (SUBMIT or DRAFT) by {@code who}. */
	protected JsonNode groupStart(Pf p, UUID assignment, Persona who, UUID student, String text, String mode, int status) throws Exception {
		return start(p, assignment, who, student, text, mode, status);
	}

	/** An edit of a group's draft against the version the editor saw. */
	protected JsonNode groupEdit(Pf p, UUID assignment, UUID submission, Persona who, String text, int version, int status) throws Exception {
		return call(HttpMethod.PATCH, submissions(p, assignment) + "/" + submission, who, body("textContent", text, "expectedVersion", version), status);
	}

	/** Waits until the listeners of the assignment's events and the school's notification fan-out are through. */
	protected void settle(Pf p, UUID assignment) {
		await("assignment events of " + assignment).atMost(Duration.ofSeconds(30))
			.pollInterval(Duration.ofMillis(50))
			.until(() -> this.jdbc.queryForObject("""
					select count(*) from event_publication where completion_date is null and event_type like '%.assignments.%'
					  and position(?::text in serialized_event::text) > 0""", Integer.class, assignment.toString()) == 0);
		NotificationFanoutSupport.awaitFanout(this.jdbc, p.schoolId(), "%ASSIGNMENT%");
	}

	protected List<String> inbox(UUID user, String type) {
		return this.jdbc.queryForList("select title || ' | ' || coalesce(body, '') || ' | ' || coalesce(data::text, '') from notifications where user_id = ? and type_code = ?",
				String.class, user, type);
	}

	/** True when the field is missing or null (the API leaves out what the caller may not read). */
	protected static boolean absent(JsonNode node, String field) {
		return node.get(field) == null || node.get(field).isNull();
	}

	protected void assertNoName(JsonNode json, String... names) {
		String text = json.toString();
		for (String name : names) {
			assertThat(text).as("no " + name).doesNotContain(name);
		}
	}

}
