package com.nemaz.school.tutors;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M26, the listing photo: it is an AVATAR upload whose policy lives in {@code identity}; the directory adds one rule through
 * {@code AvatarViewerRule}. A verified adult of the tutor's country reads exactly the picture the listed tutor chose as their listing
 * photo, while the tutor is in the directory; never another avatar of the tutor, never the avatar of anybody who is not listed, and
 * never for a student or an adult nobody verified.
 */
@IntegrationTest
class TutorDirectoryPhotoTest extends TutorTestSupport {

	private static String media(UUID id) {
		return "/api/v1/media/" + id;
	}

	private int status(Persona who, UUID media) throws Exception {
		return perform(HttpMethod.GET, media(media), who, null).andReturn().getResponse().getStatus();
	}

	@Test
	void aVisitorReadsTheListingPhotoOfAListedTutorAndNothingElseOfTheirs() throws Exception {
		Persona tutor = tutor("photo-listed");
		UUID earlier = avatar(tutor, "READY");
		UUID photo = avatar(tutor, "READY");
		call(HttpMethod.PATCH, TUTORS + "/me", tutor, map("photoMediaId", photo), 200);
		// make the tutor verified and listed with the photo set
		Persona family = family("photo-family");
		UUID request = id(call(HttpMethod.POST, TUTORS + "/me/verification/submit", withDocument(tutor), null, 200), "requestId");
		Persona reviewer = reviewer("photo-reviewer");
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/NATIONAL_ID", reviewer, map("decision", "ACCEPTED"), 200);
		call(HttpMethod.POST, REVIEW + "/verification-requests/" + request + "/decision", reviewer, map("decision", "VERIFY"), 200);
		// before the listing is approved nobody but the tutor and the reviewers reads it
		assertThat(status(tutor, photo)).isEqualTo(200);
		assertThat(status(reviewer, photo)).isEqualTo(200);
		assertThat(status(family, photo)).isEqualTo(404);
		call(HttpMethod.POST, TUTORS + "/me/listing/submit", tutor, null, 200);
		assertThat(status(family, photo)).isEqualTo(404);
		approveListing(tutor);
		// approved is not enough since M27: the listing also needs a live subscription
		assertThat(status(family, photo)).isEqualTo(404);
		subscribe(tutor);

		// in the directory: the listing photo, for verified adults of the country, and only that one
		assertThat(status(family, photo)).isEqualTo(200);
		assertThat(status(family, earlier)).isEqualTo(404);
		assertThat(status(this.personas.get(Name.GUARDIAN_A1), photo)).isEqualTo(200);
		assertThat(status(adult("photo-unverified"), photo)).isEqualTo(404);
		assertThat(status(this.personas.get(Name.STUDENT_A1), photo)).isEqualTo(404);
		assertThat(status(this.personas.get(Name.TEACHER_LEAD_A), photo)).isEqualTo(404);
		assertThat(status(this.personas.get(Name.STUDENT_FORMER_A), photo)).isEqualTo(404);
		perform(HttpMethod.GET, media(photo), null, null).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
		// a visitor of another country does not see this country's tutors, nor their photos
		Persona abroad = family("photo-abroad");
		this.jdbc.update("update users set home_country_code = 'KE' where id = ?", abroad.userId());
		assertThat(status(abroad, photo)).isEqualTo(404);

		// a change of the words withdraws the whole listing, photo included, until the reviewers approve it again
		call(HttpMethod.PATCH, TUTORS + "/me", tutor, map("bio", "A new bio for review"), 200);
		assertThat(status(family, photo)).isEqualTo(404);
		assertThat(status(tutor, photo)).isEqualTo(200);
		approveListing(tutor);
		assertThat(status(family, photo)).isEqualTo(200);
		// suspension, and the directory being switched off
		call(HttpMethod.POST, REVIEW + "/" + tutor.userId() + "/suspend", reviewer, map("reasonCode", "OTHER"), 204);
		assertThat(status(family, photo)).isEqualTo(404);
		call(HttpMethod.POST, REVIEW + "/" + tutor.userId() + "/reinstate", reviewer, null, 204);
		assertThat(status(family, photo)).isEqualTo(200);
		setDirectory(false);
		assertThat(status(family, photo)).isEqualTo(404);
		setDirectory(true);
		// a new photo replaces the old one: the old picture is no longer the listing photo
		UUID next = avatar(tutor, "READY");
		call(HttpMethod.PATCH, TUTORS + "/me", tutor, map("photoMediaId", next), 200);
		approveListing(tutor);
		assertThat(status(family, next)).isEqualTo(200);
		assertThat(status(family, photo)).isEqualTo(404);
	}

	@Test
	void theAvatarOfSomebodyWhoIsNotListedIsNeverReadThroughTheDirectory() throws Exception {
		Persona family = family("photo-other-family");
		Persona unlisted = tutor("photo-unlisted");
		UUID photo = avatar(unlisted, "READY");
		call(HttpMethod.PATCH, TUTORS + "/me", unlisted, map("photoMediaId", photo), 200);
		Persona plain = adult("photo-plain");
		UUID plainAvatar = avatar(plain, "READY");
		assertThat(status(family, photo)).isEqualTo(404);
		assertThat(status(family, plainAvatar)).isEqualTo(404);
		// a listed tutor's photo, claimed by a profile that is not theirs, opens nothing: the rule needs the very upload on the profile
		Persona listed = listed("photo-real");
		UUID realPhoto = avatar(listed, "READY");
		assertThat(status(family, realPhoto)).isEqualTo(404);
		call(HttpMethod.PATCH, TUTORS + "/me", listed, map("photoMediaId", realPhoto), 200);
		approveListing(listed);
		assertThat(status(family, realPhoto)).isEqualTo(200);
		assertThat(status(family, photo)).isEqualTo(404);
	}

	/** The tutor with the mandatory identity document in their open request. */
	private Persona withDocument(Persona tutor) throws Exception {
		attach(tutor, "NATIONAL_ID", readyDocument(tutor), 200);
		return tutor;
	}

}
