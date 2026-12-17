package com.nemaz.school.grading;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Question banks (M42): who may read, add and approve; versions; review by a second person; CSV import; platform banks and their
 * copies; no access across schools; composing quizzes (deterministic draws, copies that a later bank change never touches).
 */
@IntegrationTest
class QuestionBankTest extends ExamTestSupport {

	private Set<String> listed(G g, Persona who) throws Exception {
		Set<String> ids = new LinkedHashSet<>();
		String cursor = null;
		do {
			JsonNode pageNode = get(banks(g) + "?limit=100" + ((cursor == null) ? "" : "&cursor=" + cursor), who);
			pageNode.get("items").forEach((b) -> ids.add(b.get("id").asString()));
			cursor = nothing(pageNode, "nextCursor") ? null : pageNode.get("nextCursor").asString();
		}
		while (cursor != null);
		return ids;
	}

	@Test
	void whoReadsABankFollowsItsVisibilityAndTheListAgreesWithTheSingleRead() throws Exception {
		G g = e("bank-who");
		UUID mine = bank(g, g.lead(), "PRIVATE", null);
		UUID team = bank(g, g.mathsTeacher(), "SUBJECT_TEAM", g.maths());
		UUID school = bank(g, g.lead(), "SCHOOL", null);
		Map<Persona, List<UUID>> reads = Map.of(g.lead(), List.of(mine, school), g.mathsTeacher(), List.of(team, school), g.englishTeacher(), List.of(school),
				g.co(), List.of(school), g.teacherB(), List.of(school), g.admin(), List.of(team, school));
		for (Map.Entry<Persona, List<UUID>> entry : reads.entrySet()) {
			Persona who = entry.getKey();
			Set<String> list = listed(g, who);
			for (UUID bank : List.of(mine, team, school)) {
				boolean may = entry.getValue().contains(bank);
				assertThat(list.contains(bank.toString())).as(who + " list " + bank).isEqualTo(may);
				assertThat(statusOf(HttpMethod.GET, banks(g) + "/" + bank, who, null)).as(who + " read " + bank).isEqualTo(may ? 200 : 404);
			}
		}
		// never an assistant, a student or a guardian; never another school
		for (Persona member : List.of(g.assistant(), g.studentA1())) {
			assertThat(failure(HttpMethod.GET, banks(g), member, null, 403)).isEqualTo("exam.not_allowed");
			assertThat(failure(HttpMethod.GET, banks(g) + "/" + school, member, null, 403)).isEqualTo("exam.not_allowed");
		}
		for (Persona stranger : List.of(g.gA1(), g.outsider(), g.otherAdmin())) {
			assertThat(failure(HttpMethod.GET, banks(g) + "/" + school, stranger, null, 404)).isEqualTo("school.not_found");
		}
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.otherSchool()), true, null, this.personas.platformAdmin().userId());
		this.configuration.setFeatureOverride("grading", SettingScope.school(g.otherSchool()), true, null, this.personas.platformAdmin().userId());
		subscribe(g.otherSchool());
		assertThat(failure(HttpMethod.GET, "/api/v1/schools/" + g.otherSchool() + "/question-banks/" + school, g.otherAdmin(), null, 404))
			.isEqualTo("exam.bank_not_found");
		assertThat(get("/api/v1/schools/" + g.otherSchool() + "/question-banks", g.otherAdmin()).toString()).doesNotContain(school.toString());
		// only the owner takes a bank private; a team bank needs a subject the teacher teaches
		assertThat(failure(HttpMethod.PATCH, banks(g) + "/" + school, g.admin(), map("visibility", "PRIVATE"), 403)).isEqualTo("exam.not_allowed");
		call(HttpMethod.PATCH, banks(g) + "/" + school, g.admin(), map("name", "Renamed"), 200);
		assertThat(failure(HttpMethod.PATCH, banks(g) + "/" + school, g.co(), map("name", "Mine now"), 403)).isEqualTo("exam.not_allowed");
		assertThat(failure(HttpMethod.POST, banks(g), g.englishTeacher(), map("name", "x", "visibility", "SUBJECT_TEAM", "subjectId", g.maths()), 403))
			.isEqualTo("exam.not_allowed");
		assertThat(failure(HttpMethod.POST, banks(g), g.lead(), map("name", "x", "visibility", "SUBJECT_TEAM"), 400)).isEqualTo("exam.subject_required");
		// a school bank is read by all teachers but written by its owner and the exam managers
		assertThat(failure(HttpMethod.POST, banks(g) + "/" + school + "/questions", g.co(), trueFalse("x", true), 403)).isEqualTo("exam.not_allowed");
		question(g, g.admin(), school, trueFalse("Added by a manager", true));
		// switched off, nothing answers
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(failure(HttpMethod.GET, banks(g), g.lead(), null, 403)).isEqualTo("exam.feature_disabled");
	}

	@Test
	void questionsAreVersionedApprovedAndWithReviewOnBySomeoneElse() throws Exception {
		G g = e("bank-review");
		UUID bank = bank(g, g.mathsTeacher(), "SUBJECT_TEAM", g.maths());
		UUID q = question(g, g.mathsTeacher(), bank, trueFalse("Two is prime", true));
		JsonNode listed = get(banks(g) + "/" + bank + "/questions", g.mathsTeacher()).get("items").get(0);
		assertThat(listed.get("status").asString()).isEqualTo("DRAFT");
		assertThat(listed.toString()).doesNotContain("CANARY").doesNotContain("key").doesNotContain("explanation");
		assertThat(listed.get("canEdit").asBoolean()).isTrue();
		assertThat(listed.get("canApprove").asBoolean()).isTrue();
		// review off: the author approves their own
		approve(g, g.mathsTeacher(), bank, q, 1, 200);
		// a change is a new version and a draft again; an approval names the version that was read
		JsonNode changed = call(HttpMethod.PUT, banks(g) + "/" + bank + "/questions/" + q, g.mathsTeacher(),
				map("expectedVersion", 1, "question", trueFalse("Two is even", true)), 200);
		assertThat(changed.get("questionVersion").asInt()).isEqualTo(2);
		assertThat(changed.get("status").asString()).isEqualTo("DRAFT");
		assertThat(failure(HttpMethod.PUT, banks(g) + "/" + bank + "/questions/" + q, g.mathsTeacher(), map("expectedVersion", 1, "question", trueFalse("x", true)), 409))
			.isEqualTo("exam.question_changed");
		approve(g, g.mathsTeacher(), bank, q, 1, 409);
		setting(g.schoolId(), "quizzes.bank.review_required", true);
		approve(g, g.mathsTeacher(), bank, q, 2, 403);
		JsonNode detail = get(banks(g) + "/" + bank + "/questions/" + q, g.mathsTeacher());
		assertThat(detail.get("canApprove").asBoolean()).isFalse();
		assertThat(get(banks(g) + "/" + bank + "/questions", g.mathsTeacher()).get("items").get(0).get("canApprove").asBoolean()).as("the list agrees").isFalse();
		assertThat(get(banks(g) + "/" + bank + "/questions", g.admin()).get("items").get(0).get("canApprove").asBoolean()).isTrue();
		approve(g, g.admin(), bank, q, 2, 200);
		// whoever changed it last may not approve it either
		call(HttpMethod.PUT, banks(g) + "/" + bank + "/questions/" + q, g.admin(), map("expectedVersion", 2, "question", trueFalse("Two is small", true)), 200);
		approve(g, g.admin(), bank, q, 3, 403);
		approve(g, g.mathsTeacher(), bank, q, 3, 403);
		assertThat(failure(HttpMethod.POST, banks(g) + "/" + bank + "/questions", g.mathsTeacher(),
				map("type", "TRUE_FALSE", "prompt", "x", "points", 1, "key", map("value", true), "language", "zz"), 400)).isEqualTo("exam.language_invalid");
		assertThat(failure(HttpMethod.POST, banks(g) + "/" + bank + "/questions", g.mathsTeacher(), map("type", "TRUE_FALSE", "prompt", "x", "points", 1), 400))
			.isEqualTo("quiz.key_invalid");
		call(HttpMethod.POST, banks(g) + "/" + bank + "/questions/" + q + "/retire", g.mathsTeacher(), null, 200);
		assertThat(failure(HttpMethod.PUT, banks(g) + "/" + bank + "/questions/" + q, g.mathsTeacher(), map("expectedVersion", 3, "question", trueFalse("x", true)), 409))
			.isEqualTo("exam.question_retired");
		call(HttpMethod.PATCH, banks(g) + "/" + bank, g.mathsTeacher(), map("status", "ARCHIVED"), 200);
		assertThat(failure(HttpMethod.POST, banks(g) + "/" + bank + "/questions", g.mathsTeacher(), trueFalse("x", true), 409)).isEqualTo("exam.bank_archived");
		// ids and counts only in the audit log
		String audit = String.join("\n", this.jdbc.queryForList("select action || ' ' || coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs "
				+ "where school_id = ? and action like 'exam.%'", String.class, g.schoolId()));
		assertThat(audit).contains("exam.question.approve").doesNotContain("prime").doesNotContain("CANARY");
	}

	@Test
	void aCsvImportIsAllOrNothingAndItsProblemsNameLinesNotContent() throws Exception {
		G g = e("bank-import");
		UUID bank = bank(g, g.lead(), "PRIVATE", null);
		String bad = "type,prompt,options,targets,answer,points\n" + "SINGLE_CHOICE,CANARY-CSV one,A|B,,3,1\n" + "WHATEVER,CANARY-CSV two,,,true,1\n"
				+ "TRUE_FALSE,CANARY-CSV three,,,true,1\n";
		JsonNode refused = call(HttpMethod.POST, banks(g) + "/" + bank + "/import", g.lead(), map("csv", bad), 200);
		assertThat(refused.get("imported").asInt()).isZero();
		assertThat(refused.get("problems")).hasSize(2);
		assertThat(refused.toString()).contains("answer_invalid").contains("type_invalid").doesNotContain("CANARY-CSV");
		assertThat(this.jdbc.queryForObject("select count(*) from bank_questions where bank_id = ?", Integer.class, bank)).isZero();
		String good = "type,prompt,options,targets,answer,points,difficulty,explanation\n" + "SINGLE_CHOICE,Pick the first,A|B|C,,1,2,1,Because\n"
				+ "MULTI_CHOICE,Pick two,A|B|C,,1|3,2,,\n" + "TRUE_FALSE,Is it,,,false,1,5,\n" + "SHORT_TEXT,Name it,,,Adama|Nazret,1,,\n"
				+ "NUMERIC,How much,,,4.25~0.01,1,,\n" + "ESSAY,\"Describe, with care\",,,,5,,\n" + "MATCHING,Match,Cow|Cat,Meow|Moo,2|1,3,,\n"
				+ "ORDERING,Order,Ten|Twenty|Thirty,,,3,,\n";
		JsonNode imported = call(HttpMethod.POST, banks(g) + "/" + bank + "/import", g.lead(), map("csv", good), 200);
		assertThat(imported.get("imported").asInt()).isEqualTo(8);
		assertThat(this.jdbc.queryForObject("select count(*) from bank_questions where bank_id = ? and status = 'DRAFT'", Integer.class, bank)).isEqualTo(8);
		assertThat(call(HttpMethod.POST, banks(g) + "/" + bank + "/import", g.lead(), map("csv", "prompt,answer\nx,true\n"), 200).toString()).contains("header_invalid");
	}

	@Test
	void anArchivedBankRefusesChangingAndRetiringItsQuestionsAsItsFlagsSay() throws Exception {
		G g = e("bank-archived");
		UUID bank = id(call(HttpMethod.POST, banks(g), g.mathsTeacher(), map("name", "Old " + UUID.randomUUID()), 201));
		String question = banks(g) + "/" + bank + "/questions/"
				+ id(call(HttpMethod.POST, banks(g) + "/" + bank + "/questions", g.mathsTeacher(), trueFalse("Kept as it was", true), 201));
		assertThat(get(question, g.mathsTeacher()).get("canEdit").asBoolean()).isTrue();
		call(HttpMethod.PATCH, banks(g) + "/" + bank, g.mathsTeacher(), map("status", "ARCHIVED"), 200);

		assertThat(get(question, g.mathsTeacher()).get("canEdit").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.PUT, question, g.mathsTeacher(), map("expectedVersion", 1, "question", trueFalse("Changed", false)), 409))
			.isEqualTo("exam.bank_archived");
		assertThat(failure(HttpMethod.POST, question + "/retire", g.mathsTeacher(), null, 409)).isEqualTo("exam.bank_archived");
		JsonNode unchanged = get(question, g.mathsTeacher());
		assertThat(unchanged.get("status").asString()).isEqualTo("DRAFT");
		assertThat(unchanged.get("prompt").asString()).isEqualTo("Kept as it was");

		call(HttpMethod.PATCH, banks(g) + "/" + bank, g.mathsTeacher(), map("status", "ACTIVE"), 200);
		call(HttpMethod.POST, question + "/retire", g.mathsTeacher(), null, 200);
	}

	@Test
	void platformBanksAreWrittenByThePlatformOnlyReadBySchoolsAndCopiedNeverChanged() throws Exception {
		G g = e("bank-platform");
		Persona platform = this.personas.platformAdmin();
		String root = "/api/v1/platform/question-banks";
		UUID bank = id(call(HttpMethod.POST, root, platform, map("name", "National practice " + UUID.randomUUID()), 201));
		UUID q = id(call(HttpMethod.POST, root + "/" + bank + "/questions", platform, trueFalse("Platform question", true), 201));
		call(HttpMethod.POST, root + "/" + bank + "/questions", platform, trueFalse("Still a draft", false), 201);
		call(HttpMethod.POST, root + "/" + bank + "/questions/approve", platform, map("questions", List.of(map("questionId", q, "expectedVersion", 1))), 200);
		for (Persona nobody : List.of(g.admin(), g.lead(), g.studentA1())) {
			assertThat(statusOf(HttpMethod.GET, root, nobody, null)).isEqualTo(403);
			assertThat(statusOf(HttpMethod.POST, root + "/" + bank + "/questions", nobody, trueFalse("x", true))).isEqualTo(403);
		}
		assertThat(listed(g, g.lead())).contains(bank.toString());
		assertThat(get(banks(g) + "/" + bank + "/questions/" + q, g.lead()).get("canEdit").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.POST, banks(g) + "/" + bank + "/questions", g.lead(), trueFalse("x", true), 403)).isEqualTo("exam.bank_read_only");
		assertThat(failure(HttpMethod.PATCH, banks(g) + "/" + bank, g.admin(), map("name", "x"), 403)).isEqualTo("exam.bank_read_only");
		assertThat(failure(HttpMethod.POST, banks(g) + "/" + bank + "/questions/" + q + "/retire", g.admin(), null, 403)).isEqualTo("exam.bank_read_only");
		JsonNode copy = call(HttpMethod.POST, banks(g) + "/" + bank + "/copy", g.lead(), map(), 201);
		assertThat(copy.get("platform").asBoolean()).isFalse();
		assertThat(copy.get("visibility").asString()).isEqualTo("PRIVATE");
		assertThat(copy.get("questionCount").asInt()).as("only the approved ones").isEqualTo(1);
		assertThat(copy.get("approvedCount").asInt()).isZero();
		assertThat(failure(HttpMethod.POST, banks(g) + "/" + copy.get("id").asString() + "/copy", g.lead(), map(), 409)).isEqualTo("exam.copy_platform_only");
		call(HttpMethod.PATCH, root + "/" + bank, platform, map("status", "ARCHIVED"), 200);
		assertThat(failure(HttpMethod.GET, banks(g) + "/" + bank, g.lead(), null, 404)).isEqualTo("exam.bank_not_found");
	}

	@Test
	void composingCopiesApprovedQuestionsAndABankChangeNeverReachesTheQuiz() throws Exception {
		G g = e("bank-compose");
		UUID bank = bank(g, g.lead(), "SCHOOL", null);
		List<UUID> pool = new ArrayList<>();
		for (int i = 0; i < 12; i++) {
			pool.add(approved(g, g.lead(), bank, "Pool question " + i));
		}
		UUID draft = question(g, g.lead(), bank, trueFalse("Not approved", true));
		UUID secret = bank(g, g.co(), "PRIVATE", null);
		UUID hidden = approved(g, g.co(), secret, "Somebody else's");
		UUID quiz = createQuiz(g, g.lead(), "title", "Composed");
		assertThat(failure(HttpMethod.POST, compose(g, quiz), g.lead(), map("questionIds", List.of(draft)), 409)).isEqualTo("exam.question_not_approved");
		assertThat(failure(HttpMethod.POST, compose(g, quiz), g.lead(), map("questionIds", List.of(hidden)), 404)).isEqualTo("exam.question_not_found");
		assertThat(failure(HttpMethod.POST, compose(g, quiz), g.lead(), map("draws", List.of(map("bankId", secret, "count", 1))), 404)).isEqualTo("exam.bank_not_found");
		assertThat(failure(HttpMethod.POST, compose(g, quiz), g.lead(), map("draws", List.of(map("bankId", bank, "count", 13))), 409)).isEqualTo("exam.draw_not_enough");
		assertThat(failure(HttpMethod.POST, compose(g, quiz), g.lead(), map("draws", List.of(map("bankId", bank, "count", 1, "difficulties", List.of(5)))), 409))
			.isEqualTo("exam.draw_not_enough");
		JsonNode result = call(HttpMethod.POST, compose(g, quiz), g.lead(),
				map("questionIds", List.of(pool.get(0)), "draws", List.of(map("bankId", bank, "count", 4, "points", 3)), "seed", 42), 200);
		assertThat(result.get("added").asInt()).isEqualTo(5);
		assertThat(dec(result.get("totalPoints"))).isEqualByComparingTo("13");
		assertThat(result.toString()).doesNotContain("CANARY").doesNotContain("Pool question");
		// the same seed over the same bank draws the same questions into another quiz
		UUID again = createQuiz(g, g.lead(), "title", "Composed again");
		call(HttpMethod.POST, compose(g, again), g.lead(),
				map("questionIds", List.of(pool.get(0)), "draws", List.of(map("bankId", bank, "count", 4, "points", 3)), "seed", 42), 200);
		assertThat(links(again)).isEqualTo(links(quiz));
		// a question already there is skipped
		assertThat(call(HttpMethod.POST, compose(g, quiz), g.lead(), map("questionIds", List.of(pool.get(0))), 200).get("skipped").asInt()).isEqualTo(1);
		// the copy never changes with the bank
		call(HttpMethod.PUT, banks(g) + "/" + bank + "/questions/" + pool.get(0), g.lead(), map("expectedVersion", 1, "question", trueFalse("Rewritten later", false)), 200);
		JsonNode detail = quiz(g, quiz, g.lead());
		assertThat(detail.toString()).contains("Pool question 0").doesNotContain("Rewritten later");
		assertThat(this.jdbc.queryForObject("select bank_question_version from quiz_questions where quiz_id = ? and bank_question_id = ?", Integer.class, quiz, pool.get(0)))
			.isEqualTo(1);
		// a student of the class has no way to a bank, and nobody composes into a quiz given to students
		assertThat(failure(HttpMethod.POST, compose(g, quiz), g.studentA1(), map("questionIds", List.of(pool.get(1))), 403)).isEqualTo("grading.not_allowed");
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/open", g.lead(), null, 200);
		assertThat(failure(HttpMethod.POST, compose(g, quiz), g.lead(), map("questionIds", List.of(pool.get(1))), 409)).isEqualTo("quiz.not_draft");
	}

	@Test
	void aPlatformBankMeantForAnotherCountryOrEducationSystemIsNotBrowsedBySchoolsOutsideIt() throws Exception {
		G g = e("bank-scope");
		Persona platform = this.personas.platformAdmin();
		String root = "/api/v1/platform/question-banks";
		String own = this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, g.schoolId()).trim();
		String other = this.jdbc.queryForObject("select code from countries where code <> ? order by code limit 1", String.class, own).trim();
		UUID mySystem = UUID.randomUUID();
		UUID otherSystem = UUID.randomUUID();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, ?, ?, 'Scope system')", mySystem, own, "QB_MY_" + System.nanoTime());
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, null, ?, 'International scope system')", otherSystem,
				"QB_INT_" + System.nanoTime());
		String tag = UUID.randomUUID().toString().substring(0, 8);
		UUID open = id(call(HttpMethod.POST, root, platform, map("name", "Open " + tag), 201));
		UUID ofCountry = id(call(HttpMethod.POST, root, platform, map("name", "Own country " + tag, "countryCode", own), 201));
		UUID ofOtherCountry = id(call(HttpMethod.POST, root, platform, map("name", "Other country " + tag, "countryCode", other), 201));
		UUID ofSystem = id(call(HttpMethod.POST, root, platform, map("name", "Own system " + tag, "educationSystemId", mySystem), 201));
		UUID ofOtherSystem = id(call(HttpMethod.POST, root, platform, map("name", "Other system " + tag, "educationSystemId", otherSystem), 201));
		UUID both = id(call(HttpMethod.POST, root, platform, map("name", "Both " + tag, "countryCode", own, "educationSystemId", mySystem), 201));
		JsonNode created = get(root + "/" + both, platform);
		assertThat(created.get("countryCode").asString()).isEqualTo(own);
		assertThat(created.get("educationSystemId").asString()).isEqualTo(mySystem.toString());

		// a school with no education system sees what is open or of its country; setting the system opens the banks of that system only
		for (Persona who : List.of(g.lead(), g.admin())) {
			Set<String> list = listed(g, who);
			assertThat(list).contains(open.toString(), ofCountry.toString()).doesNotContain(ofOtherCountry.toString(), ofSystem.toString(), ofOtherSystem.toString(),
					both.toString());
		}
		assertThat(failure(HttpMethod.GET, banks(g) + "/" + ofOtherCountry, g.lead(), null, 404)).isEqualTo("exam.bank_not_found");
		assertThat(failure(HttpMethod.POST, banks(g) + "/" + ofSystem + "/copy", g.lead(), map(), 404)).isEqualTo("exam.bank_not_found");
		this.jdbc.update("update schools set education_system_id = ? where id = ?", mySystem, g.schoolId());
		Set<String> list = listed(g, g.lead());
		assertThat(list).contains(open.toString(), ofCountry.toString(), ofSystem.toString(), both.toString())
			.doesNotContain(ofOtherCountry.toString(), ofOtherSystem.toString());
		assertThat(statusOf(HttpMethod.GET, banks(g) + "/" + both, g.lead(), null)).isEqualTo(200);
		assertThat(call(HttpMethod.POST, banks(g) + "/" + ofSystem + "/copy", g.lead(), map(), 201).get("platform").asBoolean()).isFalse();
		// another school of the same country but of no system does not see the system's banks
		G elsewhere = e("bank-scope-elsewhere");
		assertThat(listed(elsewhere, elsewhere.lead())).contains(open.toString(), ofCountry.toString()).doesNotContain(ofSystem.toString(), both.toString());

		// the platform sees every bank and changes the scope; a country or system the platform does not have is refused
		Set<String> platformList = new LinkedHashSet<>();
		get(root + "?limit=200", platform).get("items").forEach((b) -> platformList.add(b.get("id").asString()));
		assertThat(platformList).contains(open.toString(), ofOtherCountry.toString(), ofOtherSystem.toString());
		call(HttpMethod.PATCH, root + "/" + ofOtherCountry, platform, map("clearCountry", true), 200);
		assertThat(nothing(get(root + "/" + ofOtherCountry, platform), "countryCode")).isTrue();
		assertThat(listed(g, g.lead())).contains(ofOtherCountry.toString());
		call(HttpMethod.PATCH, root + "/" + open, platform, map("countryCode", other), 200);
		assertThat(listed(g, g.lead())).doesNotContain(open.toString());
		assertThat(failure(HttpMethod.POST, root, platform, map("name", "Bad " + tag, "countryCode", "ZZ"), 400)).isEqualTo("exam.bank_scope_invalid");
		assertThat(failure(HttpMethod.POST, root, platform, map("name", "Bad " + tag, "educationSystemId", UUID.randomUUID()), 400)).isEqualTo("exam.bank_scope_invalid");
		assertThat(failure(HttpMethod.POST, root, platform, map("name", "Bad " + tag, "countryCode", other, "educationSystemId", mySystem), 400))
			.isEqualTo("exam.bank_scope_invalid");
		assertThat(failure(HttpMethod.POST, root, platform, map("name", "Bad " + tag, "countryCode", "et"), 400)).isNotNull();
		// a school's own bank never carries a scope, whatever the request says
		UUID mine = id(call(HttpMethod.POST, banks(g), g.lead(), map("name", "School " + tag, "countryCode", other), 201));
		assertThat(nothing(get(banks(g) + "/" + mine, g.lead()), "countryCode")).isTrue();
		assertThat(this.jdbc.queryForObject("select country_code is null and education_system_id is null from question_banks where id = ?", Boolean.class, mine)).isTrue();

		// the picker: platform writers only
		assertThat(get(root + "/education-systems", platform).toString()).contains(mySystem.toString(), otherSystem.toString());
		for (Persona nobody : List.of(g.admin(), g.lead(), g.studentA1())) {
			assertThat(statusOf(HttpMethod.GET, root + "/education-systems", nobody, null)).isEqualTo(403);
		}
	}

	private List<String> links(UUID quiz) {
		return this.jdbc.queryForList("select bank_question_id::text from quiz_questions where quiz_id = ? order by sort_order", String.class, quiz);
	}

}
