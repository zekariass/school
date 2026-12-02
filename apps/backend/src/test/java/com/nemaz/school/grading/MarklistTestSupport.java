package com.nemaz.school.grading;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.support.Persona;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

/** The school of {@link GradingTestSupport} plus the building blocks of M40: plans, linked assessments, marklists and period results. */
abstract class MarklistTestSupport extends GradingTestSupport {

	protected record Published(UUID plan, UUID component, UUID assessment, UUID marklist) {
	}

	protected static String plans(G g, UUID classId) {
		return g.cls(classId) + "/assessment-plans";
	}

	protected static String marklists(G g, UUID classId) {
		return g.cls(classId) + "/marklists";
	}

	protected static Map<String, Object> comp(String name, String type, double weight, int max, int drop) {
		return map("name", name, "componentType", type, "weightPct", weight, "maxScore", max, "dropLowestN", drop);
	}

	@SafeVarargs
	protected final JsonNode createPlan(G g, UUID classId, UUID subject, UUID period, Persona by, int status, Map<String, Object>... components) throws Exception {
		return call(HttpMethod.POST, plans(g, classId), by, map("subjectId", subject, "academicPeriodId", period, "components", List.of(components)), status);
	}

	@SafeVarargs
	protected final UUID activePlan(G g, UUID classId, UUID subject, UUID period, Persona by, Map<String, Object>... components) throws Exception {
		UUID plan = id(createPlan(g, classId, subject, period, by, 201, components));
		call(HttpMethod.POST, plans(g, classId) + "/" + plan + "/activate", by, null, 200);
		return plan;
	}

	protected JsonNode plan(G g, UUID classId, UUID planId, Persona by) throws Exception {
		return get(plans(g, classId) + "/" + planId, by);
	}

	protected static UUID componentOf(JsonNode plan, int index) {
		return UUID.fromString(plan.get("components").get(index).get("id").asString());
	}

	protected JsonNode link(G g, UUID classId, UUID assessment, UUID component, Persona by, int status) throws Exception {
		return call(HttpMethod.PUT, g.cls(classId) + "/assessments/" + assessment + "/component", by, map("componentId", component), status);
	}

	protected JsonNode link(G g, UUID classId, UUID assessment, UUID component, String reason, Persona by, int status) throws Exception {
		return call(HttpMethod.PUT, g.cls(classId) + "/assessments/" + assessment + "/component", by, map("componentId", component, "reasonCode", reason), status);
	}

	/** An assessment of the class (no weight of its own: the plan decides) put into a component. */
	protected UUID linked(G g, UUID classId, UUID subject, UUID period, UUID component, String title, int max, Persona by) throws Exception {
		UUID assessment = assessment(g, classId, subject, period, title, max, null, by);
		link(g, classId, assessment, component, by, 200);
		return assessment;
	}

	protected UUID openMarklist(G g, UUID classId, UUID subject, UUID period, Persona by) throws Exception {
		return id(call(HttpMethod.POST, marklists(g, classId), by, map("subjectId", subject, "academicPeriodId", period), 201));
	}

	protected JsonNode step(G g, UUID classId, UUID marklist, String action, Persona by, int status) throws Exception {
		return call(HttpMethod.POST, marklists(g, classId) + "/" + marklist + "/" + action, by, null, status);
	}

	protected JsonNode sheet(G g, UUID classId, UUID marklist, Persona by) throws Exception {
		return get(marklists(g, classId) + "/" + marklist, by);
	}

	protected static JsonNode rowOf(JsonNode sheet, UUID student) {
		for (JsonNode r : sheet.get("rows")) {
			if (student.toString().equals(r.get("studentId").asString())) {
				return r;
			}
		}
		throw new AssertionError("no row for " + student);
	}

	/**
	 * Maths of class 1A in term 1: a one-component plan (an exam out of 100 that is all of the grade), the marks of the students given
	 * (percent equals the mark), the marklist submitted and published by {@code by}.
	 */
	protected Published publishedMaths(G g, Persona by, Map<UUID, Integer> marks) throws Exception {
		return published(g, g.class1A(), g.maths(), g.period1(), by, marks);
	}

	protected Published published(G g, UUID classId, UUID subject, UUID period, Persona by, Map<UUID, Integer> marks) throws Exception {
		UUID plan = activePlan(g, classId, subject, period, by, comp("Exam", "FINAL", 100, 100, 0));
		UUID component = componentOf(plan(g, classId, plan, by), 0);
		UUID assessment = linked(g, classId, subject, period, component, "Exam", 100, by);
		List<Map<String, Object>> entries = new java.util.ArrayList<>();
		marks.forEach((student, score) -> entries.add(mark(student, score)));
		call(HttpMethod.PUT, g.cls(classId) + "/assessments/" + assessment + "/results", by, map("entries", entries), 200);
		UUID marklist = openMarklist(g, classId, subject, period, by);
		step(g, classId, marklist, "submit", by, 200);
		step(g, classId, marklist, "publish", by, 200);
		return new Published(plan, component, assessment, marklist);
	}

	protected UUID newStudentIn(G g, UUID classId, String name) {
		UUID student = this.personas.newStudent(g.schoolId(), name);
		this.personas.addStudentToClass(g.schoolId(), classId, student);
		return student;
	}

	protected JsonNode periodResults(G g, UUID classId, UUID period, Persona by) throws Exception {
		return get(g.cls(classId) + "/period-results?academicPeriodId=" + period, by);
	}

	protected JsonNode computeResults(G g, UUID classId, UUID period, Persona by) throws Exception {
		return call(HttpMethod.POST, g.cls(classId) + "/period-results/compute", by, map("academicPeriodId", period), 200);
	}

	protected static JsonNode resultOfStudent(JsonNode sheet, UUID student) {
		for (JsonNode r : sheet.get("results")) {
			if (student.toString().equals(r.get("studentId").asString())) {
				return r;
			}
		}
		throw new AssertionError("no result for " + student);
	}

}
