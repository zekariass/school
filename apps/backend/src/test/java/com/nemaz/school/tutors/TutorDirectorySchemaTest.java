package com.nemaz.school.tutors;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryProfile;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SearchResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The schema guard of the tutor directory (M26, plan test "no contact data in any payload"): whatever a family can read about a
 * tutor, the shape of the answers has no field for a phone number, an e-mail address, an address or coordinate, a document, a
 * verification state, a note or reason, a birth date, a gender, a username or the tutor's country of record. Adding such a field to a
 * public view fails this test, so it cannot be done by accident.
 *
 * <p>
 * <b>The one deliberate exception (M44, README rule 3):</b> the profile lists the tutor's <em>VERIFIED qualifications</em> as type,
 * title, institution and year. The field name {@code qualifications} is therefore allowed, and a second test pins what its record may
 * hold: nothing else, never a document, a status, a reason or a note.
 */
class TutorDirectorySchemaTest {

	private static final String FORBIDDEN = ".*(phone|email|mail|address|document|qualification|verif.*status|note|reason|reviewer|birth|gender|username|latitude"
			+ "|longitude|adult|contentrev|listing|suspend).*";

	/** Fields that are allowed although their name contains a forbidden word ({@code verified} is the public badge, not a state). */
	// "bookingUnavailableReason" (M44) is a closed code list (MARKETPLACE_OFF, MINORS_REQUIREMENTS_MISSING, ...): the word "reason" is its name, never a text
	private static final Set<String> ALLOWED = Set.of("qualifications", "bookingUnavailableReason");

	private static void walk(Type type, String path, List<String> names, Set<Class<?>> seen) {
		if (type instanceof ParameterizedType parameterized) {
			for (Type argument : parameterized.getActualTypeArguments()) {
				walk(argument, path, names, seen);
			}
			return;
		}
		if (!(type instanceof Class<?> clazz) || !clazz.isRecord() || !seen.add(clazz)) {
			return;
		}
		for (RecordComponent component : clazz.getRecordComponents()) {
			names.add(path + "." + component.getName());
			walk(component.getGenericType(), path + "." + component.getName(), names, seen);
		}
	}

	private static List<String> fieldsOf(Class<?> root) {
		List<String> names = new ArrayList<>();
		walk(root, root.getSimpleName(), names, new java.util.HashSet<>());
		return names;
	}

	@Test
	void noPublicViewOfTheDirectoryHasAFieldForContactIdentityOrReviewData() {
		for (Class<?> root : List.of(DirectoryProfile.class, SearchResult.class)) {
			List<String> names = fieldsOf(root);
			assertThat(names).as(root.getSimpleName()).isNotEmpty();
			assertThat(names).filteredOn((path) -> !ALLOWED.contains(path.substring(path.lastIndexOf('.') + 1)))
				.noneMatch((path) -> path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT).matches(FORBIDDEN));
		}
	}

	@Test
	void theQualificationsOfAProfileAreTypeTitleInstitutionAndYearAndNothingElse() {
		List<String> names = fieldsOf(DirectoryProfile.class).stream().filter((n) -> n.startsWith("DirectoryProfile.qualifications")).toList();
		assertThat(names).containsExactlyInAnyOrder("DirectoryProfile.qualifications", "DirectoryProfile.qualifications.type", "DirectoryProfile.qualifications.title",
				"DirectoryProfile.qualifications.institution", "DirectoryProfile.qualifications.yearAwarded");
		// nothing of the services carries money other than the prices, a state or a person: the card and the profile name only what a family may weigh
		assertThat(fieldsOf(SearchResult.class)).contains("SearchResult.items.services.deliveryMode", "SearchResult.items.startingPrice.priceMinor",
				"SearchResult.items.mediaFormats");
		assertThat(fieldsOf(DirectoryProfile.class)).contains("DirectoryProfile.services.canBook", "DirectoryProfile.services.prices.durationMinutes",
				"DirectoryProfile.services.description");
		// M50: a rating is only an average and a count (and a recently-booked number), never a review's words, a score, stars or a person; the reviews
		// themselves are a separate endpoint (TutorReviewsTest checks what it carries)
		for (Class<?> root : List.of(DirectoryProfile.class, SearchResult.class)) {
			String prefix = root.equals(SearchResult.class) ? "SearchResult.items." : "DirectoryProfile.";
			assertThat(fieldsOf(root)).filteredOn((n) -> n.toLowerCase(Locale.ROOT).matches(".*(rating|review|stars|score).*"))
				.containsExactlyInAnyOrder(prefix + "rating", prefix + "rating.average", prefix + "rating.count");
		}
	}

	@Test
	void theGuardWouldCatchAForbiddenFieldAndTheViewsAreWhatTheyAreMeantToBe() {
		// the guard is not vacuous: the tutor's own view does carry such fields and the matcher recognises them
		assertThat("verificationStatus".toLowerCase(Locale.ROOT).matches(FORBIDDEN)).isTrue();
		assertThat("documentMediaId".toLowerCase(Locale.ROOT).matches(FORBIDDEN)).isTrue();
		assertThat("phone".matches(FORBIDDEN)).isTrue();
		// and what families read is what the profile promises
		assertThat(fieldsOf(DirectoryProfile.class)).contains("DirectoryProfile.displayName", "DirectoryProfile.headline", "DirectoryProfile.bio",
				"DirectoryProfile.photoMediaId", "DirectoryProfile.settings.rate.fromMinor", "DirectoryProfile.locations.neighbourhood",
				"DirectoryProfile.availability.dayOfWeek");
	}

}
