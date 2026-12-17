package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

/**
 * D67 canary: the words of a group class under review (title and description) are shown in the reviewers' queue and the tutor's own views,
 * and nowhere else: never in audit rows, stored events, notifications (the one decision notice is generic), the idempotency store or the
 * application log. A class of its own, with its own marker.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class GroupClassReviewNoTextLeakTest extends GroupTestSupport {

	private static final String MARK = "MK-CLASS-REVIEW-WORDS-LEAK";

	@Test
	void theWordsOfAClassUnderReviewStayInTheClassAndItsQueue(CapturedOutput output) throws Exception {
		Tutor tutor = tutor("clsleak-tutor");
		Persona reviewer = admin("clsleak-reviewer");
		JsonNode created = call(HttpMethod.POST, TEACHING + "/group-classes", tutor.persona(), map("title", MARK + " title", "description", MARK + " description",
				"subjectId", subjectOf(tutor), "ageGroups", List.of("LOWER_SECONDARY"), "mediaFormat", "VIDEO", "pricePerSessionMinor", 40_000,
				"sessionMinutes", 60, "minLearners", 1, "maxLearners", 4), 201);
		UUID classId = id(created);
		call(HttpMethod.POST, TEACHING + "/group-classes/" + classId + "/submit", tutor.persona(), null, 200);
		JsonNode queue = call(HttpMethod.GET, PLATFORM_GROUPS + "/group-class-reviews?limit=100", reviewer, null, 200);
		// the queue is where a reviewer reads the words
		assertThat(queue.toString()).contains(MARK);
		int rev = 0;
		for (JsonNode i : queue.get("items")) {
			if (i.get("classId").asString().equals(classId.toString())) {
				rev = i.get("contentRev").asInt();
			}
		}
		call(HttpMethod.POST, PLATFORM_GROUPS + "/group-classes/" + classId + "/review", reviewer, map("decision", "REJECT", "reasonCode", "INCOMPLETE", "contentRev", rev),
				204);
		call(HttpMethod.PATCH, TEACHING + "/group-classes/" + classId, tutor.persona(), map("title", MARK + " second title"), 200);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs", String.class);
		assertThat(String.join("\n", audit)).doesNotContain(MARK);
		assertThat(count("select count(*) from audit_logs where action in ('tutoring.group_class.review', 'tutoring.group_class.submit', 'tutoring.group_class.update')"))
			.isGreaterThanOrEqualTo(3);
		assertThat(String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class))).doesNotContain(MARK);
		assertThat(String.join("\n", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications",
				String.class))).doesNotContain(MARK).doesNotContain("REJECT").doesNotContain("INCOMPLETE");
		assertThat(notices(tutor.id(), "TUTORING_GROUP_CLASS_REVIEWED")).isEqualTo(1);
		assertThat(String.join("\n", this.jdbc.queryForList("select coalesce(response_body::text, '') from idempotency_keys", String.class))).doesNotContain(MARK);
		assertThat(output.getAll()).doesNotContain(MARK);
		// the words exist where they belong
		assertThat(count("select count(*) from tutoring_group_classes where id = ? and title like ? and description like ?", classId, MARK + "%", MARK + "%"))
			.isEqualTo(1);
	}

}
