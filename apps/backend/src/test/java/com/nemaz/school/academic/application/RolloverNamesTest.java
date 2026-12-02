package com.nemaz.school.academic.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.academic.application.RolloverPlanner.Grade;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The pure rules of the rollover plan: the name of a promoted class and the next grade level. */
class RolloverNamesTest {

	@Test
	void aClassNameStartingWithItsGradeCodeMovesUpWithTheGrade() {
		assertThat(RolloverPlanner.suggestedName("8A", "8", "9", false)).isEqualTo("9A");
		assertThat(RolloverPlanner.suggestedName(" 8a ", "8", "9", false)).isEqualTo("9a");
		assertThat(RolloverPlanner.suggestedName("KG1-Red", "KG1", "KG2", false)).isEqualTo("KG2-Red");
		assertThat(RolloverPlanner.suggestedName("8", "8", "9", false)).isEqualTo("9");
	}

	@Test
	void aCodeIsNotMatchedInsideALongerNumberAndOtherNamesStay() {
		assertThat(RolloverPlanner.suggestedName("10A", "1", "2", false)).isEqualTo("10A");
		assertThat(RolloverPlanner.suggestedName("Sunflowers", "8", "9", false)).isEqualTo("Sunflowers");
		assertThat(RolloverPlanner.suggestedName("8A", null, "9", false)).isEqualTo("8A");
		assertThat(RolloverPlanner.suggestedName("8A", "8", "", false)).isEqualTo("8A");
		assertThat(RolloverPlanner.suggestedName("8A", " ", "9", false)).isEqualTo("8A");
		// the same grade keeps its name
		assertThat(RolloverPlanner.suggestedName("8A", "8", "8", true)).isEqualTo("8A");
		// a letter code may be followed by a digit
		assertThat(RolloverPlanner.suggestedName("G8", "G", "H", false)).isEqualTo("H8");
	}

	@Test
	void theNextGradeIsTheActiveOneJustAboveAndTheLastHasNone() {
		Grade g7 = new Grade(UUID.randomUUID(), "7", "7", 1);
		Grade g8 = new Grade(UUID.randomUUID(), "8", "8", 5);
		Grade g9 = new Grade(UUID.randomUUID(), "9", "9", 9);
		List<Grade> active = List.of(g7, g8, g9);
		assertThat(RolloverPlanner.nextGrade(active, g7)).isEqualTo(g8);
		assertThat(RolloverPlanner.nextGrade(active, g8)).isEqualTo(g9);
		assertThat(RolloverPlanner.nextGrade(active, g9)).isNull();
		// an inactive grade between (not in the list) is not a target
		assertThat(RolloverPlanner.nextGrade(List.of(g7, g9), g7)).isEqualTo(g9);
	}

}
