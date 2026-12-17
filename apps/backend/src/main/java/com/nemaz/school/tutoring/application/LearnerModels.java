package com.nemaz.school.tutoring.application;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests and views of the learners of a booking adult (M44, docs/Tutor_Marketplace.md 4.2). Names are unique across the OpenAPI
 * document. A learner view carries a first name, an age and a grade: <b>never</b> a surname, photo, school, class, phone number,
 * address or document (and for a linked child no date of birth at all).
 */
public final class LearnerModels {

	private LearnerModels() {
	}

	@Schema(name = "TutoringLearnerKind", description = "SELF (the adult), LINKED (a child the adult is linked to through a school) or OWN (a child the adult added)")
	public enum LearnerKind {

		SELF, LINKED, OWN

	}

	@Schema(name = "TutoringLearnerCreateRequest", description = """
			Add a learner. SELF: nothing else. LINKED: studentId of a child the caller holds an active link to (404 tutoring.learner_not_found \\
			for any other id). OWN: firstName (at most 40 characters), birthYear and birthMonth and, optionally, gradeLevelId (a level offered in the \\
			caller's country, GET /tutor-directory/curriculum). At most 10 learners per adult""")
	public record LearnerCreateRequest(@NotNull(message = "validation.required") LearnerKind kind, UUID studentId,
			@Size(max = 80, message = "validation.tooLong") String firstName, @Min(1900) @Max(2200) Integer birthYear, @Min(1) @Max(12) Integer birthMonth,
			UUID gradeLevelId) {
	}

	@Schema(name = "TutoringLearnerUpdateRequest", description = "Change a learner the adult added (OWN only; absent fields stay, clearGradeLevel removes the grade)")
	public record LearnerUpdateRequest(@Size(max = 80, message = "validation.tooLong") String firstName, @Min(1900) @Max(2200) Integer birthYear,
			@Min(1) @Max(12) Integer birthMonth, UUID gradeLevelId, Boolean clearGradeLevel) {
	}

	@Schema(name = "TutoringLearnerLevelRef")
	public record LevelRef(UUID id, String code, Map<String, String> name, int sequence) {
	}

	@Schema(name = "TutoringLearner", description = """
			A learner: first name, age in completed years (null for the adult themself) and whether they are under 18. grade is the curriculum \\
			level of an added child, gradeLabel the school's own name of a linked child's grade (read live, never copied). birthYear and \\
			birthMonth are returned for a child the adult added only""")
	public record LearnerView(UUID id, LearnerKind kind, String firstName, Integer ageYears, boolean minor, Integer birthYear, Integer birthMonth,
			LevelRef grade, String gradeLabel, UUID studentId) {
	}

	@Schema(name = "TutoringLearnerList", description = "The caller's learners; a linked child whose link is no longer active is not listed")
	public record LearnerList(List<LearnerView> items) {

		public LearnerList {
			items = List.copyOf(items);
		}

	}

}
