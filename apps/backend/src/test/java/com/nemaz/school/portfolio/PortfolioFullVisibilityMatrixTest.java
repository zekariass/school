package com.nemaz.school.portfolio;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rule book P10 to P13: the visibility matrix of {@link PortfolioVisibilityMatrixTest} (status x audience x person) extended to the
 * full portfolio. A collection's audience is narrower than an item's, feedback is readable by the student, the reviewers and the own
 * guardians only, and a showcase never lists more than the single read of the item allows. The expected answers are written out here
 * independently of the code.
 */
@IntegrationTest
class PortfolioFullVisibilityMatrixTest extends PortfolioFullTestSupport {

	private static final List<String> STATUSES = List.of("DRAFT", "SUBMITTED", "CHANGES_REQUESTED", "APPROVED", "REJECTED", "ARCHIVED");

	private static final List<String> VISIBILITIES = List.of("STUDENT_TEACHER", "GUARDIANS", "CLASS", "SCHOOL");

	private static int rank(String visibility) {
		return VISIBILITIES.indexOf(visibility);
	}

	private static Map<String, Persona> people(Pf p) {
		Map<String, Persona> people = new LinkedHashMap<>();
		people.put("student", p.student1());
		people.put("lead", p.lead());
		people.put("co", p.co());
		people.put("admin", p.admin());
		people.put("assistant", p.assistant());
		people.put("artTeacher", p.artTeacher());
		people.put("classmate", p.student2());
		people.put("guardian", p.guardian1());
		people.put("restricted", p.restricted());
		people.put("revoked", p.revoked());
		people.put("pending", p.pending());
		people.put("guardianOfOther", p.guardian2());
		people.put("otherGuardian", p.otherGuardian());
		people.put("otherTeacher", p.otherTeacher());
		people.put("otherStudent", p.otherStudent());
		people.put("formerClassStudent", p.formerClassStudent());
		people.put("withdrawnStudent", p.withdrawnStudent());
		people.put("adminB", p.adminB());
		people.put("studentB", p.studentB());
		return people;
	}

	/** Item rule of P4 (the item has no subject, so the subject teachers are not its reviewers). */
	private static boolean readsItem(String who, String status, String visibility) {
		boolean approved = status.equals("APPROVED");
		int r = rank(visibility);
		return switch (who) {
			case "student" -> true;
			case "lead", "co", "admin" -> !status.equals("DRAFT");
			case "assistant", "artTeacher", "classmate" -> approved && r >= rank("CLASS");
			case "guardian" -> approved && r >= rank("GUARDIANS");
			case "otherTeacher", "otherStudent", "formerClassStudent" -> approved && r >= rank("SCHOOL");
			default -> false;
		};
	}

	/** P10: the student, the reviewers (not a draft) and the own guardians (approved, guardian-visible); nobody else. */
	private static boolean readsCollection(String who, String status, String visibility) {
		return switch (who) {
			case "student" -> true;
			case "lead", "co", "admin" -> !status.equals("DRAFT");
			case "guardian" -> status.equals("APPROVED") && rank(visibility) >= rank("GUARDIANS");
			default -> false;
		};
	}

	/** P11: the student and the reviewers when they read the item, the own guardians only on an approved, guardian-visible item. */
	private static boolean readsFeedback(String who, String status, String visibility) {
		if (!readsItem(who, status, visibility)) {
			return false;
		}
		return switch (who) {
			case "student", "lead", "co", "admin" -> true;
			case "guardian" -> status.equals("APPROVED") && rank(visibility) >= rank("GUARDIANS");
			default -> false;
		};
	}

	@Test
	void collectionsFollowTheirOwnNarrowerMatrix() throws Exception {
		Pf p = pff("fvm1");
		cap(p, "SCHOOL");
		Map<String, Persona> people = people(p);
		insertItem(p, p.s1(), "APPROVED", "GUARDIANS", p.classId(), null);   // makes the portfolio row
		UUID portfolio = this.jdbc.queryForObject("select id from portfolios where student_id = ? and school_id = ?", UUID.class, p.s1(), p.schoolId());
		Map<String, UUID> collections = new LinkedHashMap<>();
		for (String status : STATUSES) {
			for (String visibility : List.of("STUDENT_TEACHER", "GUARDIANS")) {
				UUID id = Ids.newId();
				this.jdbc.update("""
						insert into portfolio_collections (id, portfolio_id, school_id, student_id, class_id, created_by, title, status, visibility, submitted_at)
						values (?, ?, ?, ?, ?, ?, ?, ?, ?, case when ? = 'DRAFT' then null else now() end)""", id, portfolio, p.schoolId(), p.s1(), p.classId(), p.s1(),
						"Matrix " + status + " " + visibility, status, visibility, status);
				collections.put(status + "/" + visibility, id);
			}
		}
		for (Map.Entry<String, Persona> person : people.entrySet()) {
			for (Map.Entry<String, UUID> collection : collections.entrySet()) {
				String[] key = collection.getKey().split("/");
				int status = statusOf(HttpMethod.GET, collection(p, collection.getValue()), person.getValue(), null);
				assertThat(status).as(person.getKey() + " reads collection " + collection.getKey())
					.isEqualTo(readsCollection(person.getKey(), key[0], key[1]) ? 200 : 404);
			}
		}
		// the lists show exactly what the single reads allow
		for (String who : List.of("student", "lead", "co", "admin", "guardian")) {
			List<String> expected = new ArrayList<>();
			collections.forEach((key, id) -> {
				String[] parts = key.split("/");
				if (readsCollection(who, parts[0], parts[1])) {
					expected.add(id.toString());
				}
			});
			assertThat(ids(get(p.api() + "/students/" + p.s1() + "/portfolio/collections?limit=100", people.get(who)))).as(who)
				.containsExactlyInAnyOrderElementsOf(expected);
		}
		for (String who : List.of("classmate", "assistant", "restricted", "revoked", "pending", "guardianOfOther", "otherGuardian", "otherTeacher", "otherStudent")) {
			// a teacher of the student (the assistant) may open the student's portfolio but sees no collection in it; the others find nothing
			int status = statusOf(HttpMethod.GET, p.api() + "/students/" + p.s1() + "/portfolio/collections", people.get(who), null);
			assertThat(status).as(who).isIn(200, 403, 404);
			if (status == 200) {
				assertThat(ids(get(p.api() + "/students/" + p.s1() + "/portfolio/collections", people.get(who)))).as(who).isEmpty();
			}
		}
		// the review queue is the submitted ones for the reviewers
		List<String> submitted = new ArrayList<>();
		collections.forEach((key, id) -> {
			if (key.startsWith("SUBMITTED/")) {
				submitted.add(id.toString());
			}
		});
		for (String who : List.of("lead", "co", "admin")) {
			assertThat(ids(get(p.classApi() + "/portfolio/collections/review-queue?limit=100", people.get(who)))).as(who).containsExactlyInAnyOrderElementsOf(submitted);
		}
	}

	@Test
	void feedbackFollowsTheItemsMatrixAndNeverReachesMoreThanTheStudentTheReviewersAndTheOwnGuardians() throws Exception {
		Pf p = pff("fvm2");
		cap(p, "SCHOOL");
		Map<String, Persona> people = people(p);
		Map<String, UUID> items = new LinkedHashMap<>();
		for (String status : STATUSES) {
			for (String visibility : VISIBILITIES) {
				UUID id = insertItem(p, p.s1(), status, visibility, p.classId(), null);
				items.put(status + "/" + visibility, id);
				this.jdbc.update("""
						insert into portfolio_feedback (id, item_id, school_id, author_id, body) values (?, ?, ?, ?, 'matrix feedback')""", Ids.newId(), id, p.schoolId(),
						p.lead().userId());
			}
		}
		for (Map.Entry<String, Persona> person : people.entrySet()) {
			for (Map.Entry<String, UUID> item : items.entrySet()) {
				String[] key = item.getKey().split("/");
				int status = statusOf(HttpMethod.GET, p.item(item.getValue()) + "/feedback", person.getValue(), null);
				int expected = readsFeedback(person.getKey(), key[0], key[1]) ? 200 : readsItem(person.getKey(), key[0], key[1]) ? 403 : 404;
				assertThat(status).as(person.getKey() + " reads the feedback of " + item.getKey()).isEqualTo(expected);
				// the count shown on the item agrees with the list
				if (readsItem(person.getKey(), key[0], key[1])) {
					int count = get(p.item(item.getValue()), person.getValue()).get("feedbackCount").asInt();
					assertThat(count).as(person.getKey() + " count on " + item.getKey()).isEqualTo(readsFeedback(person.getKey(), key[0], key[1]) ? 1 : 0);
				}
			}
		}
	}

	@Test
	void showcasesNeverListMoreThanTheSingleReadOfTheItemAllows() throws Exception {
		Pf p = pff("fvm3");
		cap(p, "SCHOOL");
		Map<String, Persona> people = people(p);
		Map<String, UUID> items = new LinkedHashMap<>();
		for (String visibility : VISIBILITIES) {
			for (String scope : List.of("CLASS", "SCHOOL")) {
				UUID id = insertItem(p, p.s1(), "APPROVED", visibility, p.classId(), null);
				this.jdbc.update("update portfolio_items set is_featured = true, featured_scope = ? where id = ?", scope, id);
				items.put(visibility + "/" + scope, id);
			}
		}
		// the same for items that are not approved: a mark cannot exist on them (database CHECK), so they never show up
		for (Map.Entry<String, Persona> person : people.entrySet()) {
			String who = person.getKey();
			List<String> classExpected = new ArrayList<>();
			List<String> schoolExpected = new ArrayList<>();
			items.forEach((key, id) -> {
				String[] parts = key.split("/");
				if (readsItem(who, "APPROVED", parts[0])) {
					if (rank(parts[0]) >= rank("CLASS")) {
						classExpected.add(id.toString());
					}
					if (parts[1].equals("SCHOOL") && rank(parts[0]) >= rank("SCHOOL")) {
						schoolExpected.add(id.toString());
					}
				}
			});
			// a list is exactly what the single read allows (and the showcase's own condition) for whoever may open it at all
			int classStatus = statusOf(HttpMethod.GET, p.classApi() + "/portfolio/featured?limit=100", person.getValue(), null);
			if (classStatus == 200) {
				JsonNode page = get(p.classApi() + "/portfolio/featured?limit=100", person.getValue());
				assertThat(ids(page)).as(who + " class showcase").containsExactlyInAnyOrderElementsOf(classExpected);
			}
			else {
				assertThat(classStatus).as(who + " class showcase").isIn(403, 404);
				assertThat(List.of("restricted", "revoked", "pending", "guardianOfOther", "otherGuardian", "otherTeacher", "otherStudent", "formerClassStudent",
						"withdrawnStudent", "adminB", "studentB")).as(who + " is outside the class").contains(who);
			}
			int schoolStatus = statusOf(HttpMethod.GET, p.api() + "/portfolio/featured?limit=100", person.getValue(), null);
			if (schoolStatus == 200) {
				assertThat(ids(get(p.api() + "/portfolio/featured?limit=100", person.getValue()))).as(who + " school showcase").containsExactlyInAnyOrderElementsOf(schoolExpected);
			}
			else {
				// the school's showcase is for its students and staff: guardians (even of the child), other families and strangers are refused
				assertThat(schoolStatus).as(who + " school showcase").isIn(403, 404);
				assertThat(List.of("guardian", "restricted", "revoked", "pending", "guardianOfOther", "otherGuardian", "withdrawnStudent", "adminB", "studentB"))
					.as(who + " is no member of the school").contains(who);
			}
		}
	}

}
