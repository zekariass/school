package com.nemaz.school.lessonplans;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The PDF of a lesson plan (M39-pdf): made on the print engine of report cards, in the plan's template layout, in the language
 * asked for, for exactly the readers of the plan; a sample format says so; text the font cannot print refuses the print; the text
 * of the plan is in no audit row and no log.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class LessonPlanPrintTest extends LessonPlanTestSupport {

	private static final String SAMPLE = "This is a sample format, not an official one";

	@Autowired
	private ControllableRateLimitStore rateLimits;

	@AfterEach
	void restoreRedis() {
		this.rateLimits.restore();
	}

	private MockHttpServletResponse fetch(String url, Persona as) throws Exception {
		var request = MockMvcRequestBuilders.get(url);
		if (as != null) {
			request = request.with(as.bearer());
		}
		return this.mvc.perform(request).andReturn().getResponse();
	}

	private byte[] pdf(World w, Persona as, UUID plan, String language) throws Exception {
		MockHttpServletResponse response = fetch(w.plans() + "/" + plan + "/pdf" + ((language != null) ? "?language=" + language : ""), as);
		assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
		return response.getContentAsByteArray();
	}

	private static String textOf(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setSortByPosition(true);
			return stripper.getText(document);
		}
	}

	private static int pagesOf(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			return document.getNumberOfPages();
		}
	}

	private static String flat(String text) {
		return text.replaceAll("\\s+", " ");
	}

	@Test
	void theSampleDailyPlanPrintsInItsTemplateOrderWithTheSampleNotice() throws Exception {
		World w = world("lp-pdf-en");
		UUID plan = draft(w);
		MockHttpServletResponse response = fetch(w.plans() + "/" + plan + "/pdf?language=en", w.lead());
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(response.getContentType()).isEqualTo("application/pdf");
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		assertThat(response.getHeader("Content-Disposition")).contains("attachment").contains("lesson-plan-" + plan + ".pdf");
		String text = flat(textOf(response.getContentAsByteArray()));

		assertThat(text).contains("Daily lesson plan", SAMPLE, "Fractions", "Class", "1A", "Maths", "Teacher", "Date", "26/04/2019 E.C.", "Draft, revision 1");
		// the template's order, headings in English, text as written
		List<String> order = List.of("Objectives", "Compare fractions", "Lesson content", "Halves and quarters", "Activities and their timing", "Warm up",
				"Group work", "Total: 25 minutes", "Assessment", "Exit question", "Homework", "(Nothing written)", "Teacher's reflection");
		int at = -1;
		for (String part : order) {
			int found = text.indexOf(part, at + 1);
			assertThat(found).as(part + " after the one before it in: " + text).isGreaterThan(at);
			at = found;
		}
		assertThat(text).contains("Page 1 of 1").contains("Format: Sample daily lesson plan (not an official format) (version 1)");
		// a plan carries no review text: the PDF is the plan, nothing else
		assertThat(text).doesNotContain("changes");
	}

	@Test
	void theHeadingsAndLabelsFollowTheRequestedLanguageAndEthiopicTextPrints() throws Exception {
		World w = world("lp-pdf-am");
		UUID plan = planId(createPlan(w, w.lead(), daily(w, MONDAY, "title", "ክፍልፋዮች", "content", complete("objectives", "ክፍልፋዮችን ማወዳደር",
				"activities", List.of(body("description", "የቡድን ሥራ", "minutes", 15), body("description", "ጥያቄና መልስ", "minutes", 10))))));
		String text = flat(textOf(pdf(w, w.lead(), plan, "am")));
		assertThat(text).contains("የዕለቱ የትምህርት እቅድ", "ይህ የናሙና ቅርጸት ነው፤ ኦፊሴላዊ አይደለም", "ክፍልፋዮች", "ዓላማዎች", "ክፍልፋዮችን ማወዳደር", "የትምህርቱ ይዘት",
				"ተግባራትና የሚወስዱት ጊዜ", "የቡድን ሥራ", "ጥያቄና መልስ", "ጠቅላላ፦ 25 ደቂቃ", "ምዘና", "ገጽ 1 ከ1", "ረቂቅ");
		assertThat(text).doesNotContain("Objectives").doesNotContain(SAMPLE);
		// an unknown language is English, as for every other printed document
		assertThat(flat(textOf(pdf(w, w.lead(), plan, "xx")))).contains("Daily lesson plan");
		// without a language the request's is used (Accept-Language)
		var request = MockMvcRequestBuilders.get(w.plans() + "/" + plan + "/pdf").with(w.lead().bearer()).header("Accept-Language", "am");
		assertThat(flat(textOf(this.mvc.perform(request).andReturn().getResponse().getContentAsByteArray()))).contains("የዕለቱ የትምህርት እቅድ");
	}

	@Test
	void everyFieldTypeAndAnActualFormatPrintWithoutTheSampleNoticeAndFallBackToEnglishHeadings() throws Exception {
		World w = world("lp-pdf-fields");
		call(HttpMethod.POST, w.base() + "/lesson-plan-templates", w.admin(),
				body("code", "OUR_DAILY", "planLevel", "DAILY", "name", body("en", "Our daily plan"), "fields",
						List.of(body("key", "goal", "type", "TEXT", "required", true, "label", body("en", "Goal of the day")),
								body("key", "notes", "type", "LONG_TEXT", "required", false, "label", body("en", "Notes", "am", "ማስታወሻ")),
								body("key", "steps", "type", "ACTIVITIES", "required", false, "label", body("en", "Steps")))),
				201);
		UUID plan = planId(createPlan(w, w.lead(), daily(w, MONDAY, "content", body("goal", "Halves", "notes", "First line\nSecond line", "steps",
				List.of(body("description", "Cut the paper", "minutes", 7), body("description", "No minutes given"))))));
		String text = flat(textOf(pdf(w, w.lead(), plan, "en")));
		assertThat(text).doesNotContain(SAMPLE).doesNotContain("not an official");
		assertThat(text).contains("Goal of the day", "Halves", "Notes", "First line Second line", "Steps", "Cut the paper", "7", "No minutes given",
				"Total: 7 minutes", "Format: Our daily plan (version 1)");
		// the heading that has no Amharic falls back to English, the one that has it is Amharic
		String amharic = flat(textOf(pdf(w, w.lead(), plan, "am")));
		assertThat(amharic).contains("Goal of the day", "ማስታወሻ", "Steps", "ዕለቱ");
	}

	@Test
	void everyKindOfPlanHasItsHeading() throws Exception {
		World w = world("lp-pdf-levels");
		UUID annual = planId(createPlan(w, w.lead(), body("planLevel", "ANNUAL", "classId", w.class1A(), "subjectId", w.maths(), "title", "Year")));
		UUID term = planId(createPlan(w, w.lead(), body("planLevel", "TERM", "classId", w.class1A(), "subjectId", w.maths(), "title", "Term",
				"academicPeriodId", w.term(), "parentPlanId", annual)));
		UUID week = planId(createPlan(w, w.lead(), body("planLevel", "WEEKLY", "classId", w.class1A(), "subjectId", w.maths(), "title", "Week",
				"weekStart", MONDAY, "parentPlanId", term)));
		assertThat(flat(textOf(pdf(w, w.lead(), annual, "en")))).contains("Annual lesson plan");
		assertThat(flat(textOf(pdf(w, w.lead(), term, "en")))).contains("Scheme of work for the term", "Term 2");
		assertThat(flat(textOf(pdf(w, w.lead(), week, "en")))).contains("Weekly lesson plan", "Week starting", "26/04/2019 E.C.");
		// a school on the Gregorian calendar prints Gregorian dates
		this.jdbc.update("update schools set default_calendar_code = 'GREGORIAN' where id = ?", w.school());
		assertThat(flat(textOf(pdf(w, w.lead(), week, "en")))).contains("04/01/2027").doesNotContain("E.C.");
	}

	@Test
	void aLongPlanFlowsOntoMorePagesAndLosesNothing() throws Exception {
		World w = world("lp-pdf-long");
		StringBuilder long1 = new StringBuilder();
		for (int i = 0; i < 400; i++) {
			long1.append("word").append(i).append(' ');
		}
		List<Map<String, Object>> rows = new java.util.ArrayList<>();
		for (int i = 0; i < 30; i++) {
			rows.add(body("description", "Activity number " + i + " " + "x".repeat(60), "minutes", 3));
		}
		UUID plan = planId(createPlan(w, w.lead(), daily(w, MONDAY, "content",
				complete("lesson_content", long1.toString().strip(), "activities", rows, "homework", "The very last words"))));
		byte[] file = pdf(w, w.lead(), plan, "en");
		assertThat(pagesOf(file)).isGreaterThan(1);
		String text = flat(textOf(file));
		assertThat(text).contains("word0 ", "word399", "Activity number 0", "Activity number 29", "Total: 90 minutes", "The very last words", "Teacher's reflection");
		assertThat(text).contains("Page 1 of " + pagesOf(file)).contains("Page " + pagesOf(file) + " of " + pagesOf(file));
	}

	@Test
	void onlyTheReadersOfThePlanGetItAndNonStaffGetNothing() throws Exception {
		World w = world("lp-pdf-access");
		UUID plan = draft(w);
		String url = w.plans() + "/" + plan + "/pdf";
		assertThat(fetch(url, null).getStatus()).isEqualTo(401);
		// students, guardians, a stranger, another school's administrator and teacher: the school is not theirs to know
		for (Persona nobody : List.of(w.studentPersona(), w.guardian(), w.outsider(), w.otherAdmin(), w.otherTeacher())) {
			MockHttpServletResponse response = fetch(url, nobody);
			assertThat(response.getStatus()).as(nobody.toString()).isEqualTo(404);
			assertThat(this.json.readTree(response.getContentAsString()).get("code").asString()).isEqualTo("school.not_found");
		}
		// a teacher of another class, an assistant and a colleague who only has a subject here cannot read this draft
		for (Persona colleague : List.of(w.other(), w.assistant(), w.english(), w.reader(), w.head())) {
			MockHttpServletResponse response = fetch(url, colleague);
			assertThat(response.getStatus()).as(colleague.toString()).isEqualTo(404);
			assertThat(this.json.readTree(response.getContentAsString()).get("code").asString()).isEqualTo("lesson_plan.not_found");
		}
		// the author, the class's lead teacher as reviewer and the administrator of the school
		assertThat(pdf(w, w.lead(), plan, "en")).isNotEmpty();
		assertThat(pdf(w, w.admin(), plan, "en")).isNotEmpty();
		// a plan that was submitted is readable by a holder of the read permission, and so printable by it
		call(HttpMethod.POST, url.replace("/pdf", "") + "/submit", w.lead(), null, 200);
		assertThat(pdf(w, w.reader(), plan, "en")).isNotEmpty();
		// an unknown plan is 404, as for reading
		assertThat(fetch(w.plans() + "/" + UUID.randomUUID() + "/pdf", w.lead()).getStatus()).isEqualTo(404);
		// a school with the feature off: staff get 403 as everywhere in lesson planning
		feature(w.school(), "lesson_planning", false);
		MockHttpServletResponse off = fetch(url, w.lead());
		assertThat(off.getStatus()).isEqualTo(403);
		assertThat(this.json.readTree(off.getContentAsString()).get("code").asString()).isEqualTo("lesson_plan.feature_disabled");
	}

	@Test
	void textTheFontCannotPrintRefusesThePrintAndNothingIsDroppedOrReplaced() throws Exception {
		World w = world("lp-pdf-glyph");
		UUID plan = planId(createPlan(w, w.lead(), daily(w, MONDAY, "content", complete("assessment", "Exit question 😀"))));
		MockHttpServletResponse response = fetch(w.plans() + "/" + plan + "/pdf?language=en", w.lead());
		assertThat(response.getStatus()).isEqualTo(422);
		JsonNode problem = this.json.readTree(response.getContentAsString());
		assertThat(problem.get("code").asString()).isEqualTo("lesson_plan.unprintable_text");
		assertThat(problem.get("fields").toString()).contains("assessment");
		assertThat(response.getContentAsString()).doesNotContain("Exit question");
		// fixing it makes it print
		call(HttpMethod.PATCH, w.plans() + "/" + plan, w.lead(), body("version", 0, "content", complete()), 200);
		assertThat(pdf(w, w.lead(), plan, "en")).isNotEmpty();
	}

	@Test
	void printingIsRateLimitedAndFailsClosedWhenRedisIsDown() throws Exception {
		World w = world("lp-pdf-limit");
		UUID plan = draft(w);
		this.rateLimits.set(ControllableRateLimitStore.State.DOWN);
		MockHttpServletResponse down = fetch(w.plans() + "/" + plan + "/pdf", w.lead());
		assertThat(down.getStatus()).isEqualTo(503);
		assertThat(this.json.readTree(down.getContentAsString()).get("code").asString()).isEqualTo("rate_limit.unavailable");
		this.rateLimits.restore();
		// 120 an hour for one person: the next one is refused with 429
		Persona author = w.lead();
		for (int i = 0; i < 120; i++) {
			assertThat(fetch(w.plans() + "/" + plan + "/pdf", author).getStatus()).as("print " + i).isEqualTo(200);
		}
		MockHttpServletResponse limited = fetch(w.plans() + "/" + plan + "/pdf", author);
		assertThat(limited.getStatus()).isEqualTo(429);
		assertThat(this.json.readTree(limited.getContentAsString()).get("code").asString()).isEqualTo("lesson_plan.print_rate_limited");
	}

	@Test
	void theTextOfThePlanIsNeverInAuditRowsOrTheLog(CapturedOutput output) throws Exception {
		World w = world("lp-pdf-leak");
		String mark = "M39PDF-LEAK";
		UUID plan = planId(createPlan(w, w.lead(), daily(w, MONDAY, "title", mark + "-TITLE", "content",
				complete("objectives", mark + "-OBJECTIVES", "activities", List.of(body("description", mark + "-ACTIVITY", "minutes", 5))))));
		assertThat(textOf(pdf(w, w.lead(), plan, "en"))).contains(mark + "-TITLE", mark + "-OBJECTIVES", mark + "-ACTIVITY");
		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, w.school());
		assertThat(String.join("\n", audit)).doesNotContain(mark);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action = 'lesson_plan.print'", Integer.class, w.school()))
			.isEqualTo(1);
		String printRow = this.jdbc.queryForObject("select metadata::text from audit_logs where school_id = ? and action = 'lesson_plan.print'",
				String.class, w.school());
		assertThat(printRow).contains("DAILY").contains("\"en\"");
		assertThat(output.getAll()).doesNotContain(mark);
		assertThat(String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class))).doesNotContain(mark);
	}

}
