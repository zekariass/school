package com.nemaz.school.idcards;

import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.feed.FeedTestSupport;
import com.nemaz.school.support.IdCardsSwitch;
import com.nemaz.school.support.MediaFixtures;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The photo of an ID card (media purpose ID_PHOTO, M35): a school record read through its card only. The student, their active
 * guardians and the school's card managers read it; a teacher who scans the card, another family and another school do not; and it
 * can never be attached to a post, a story or anything else (so it never enters the feed).
 */
@IntegrationTest
class IdCardPhotoTest extends FeedTestSupport {

	@Autowired
	PlatformConfigurationService configuration;

	private Feed cardsFeed(String label) throws Exception {
		Feed f = feed(label);
		IdCardsSwitch.on(this.jdbc, this.configuration, this.personas, f.schoolId());
		call(HttpMethod.POST, f.api() + "/id-card-templates", f.admin(), Map.of("name", "Pupil card"), 201);
		return f;
	}

	private UUID idPhoto(Persona who, UUID schoolId) throws Exception {
		return UUID.fromString(uploadReady(who, "ID_PHOTO", "id.jpg", "image/jpeg", MediaFixtures.jpeg(64, 48), school(schoolId)).get("id").asString());
	}

	private JsonNode issue(Feed f, UUID student, UUID photo) throws Exception {
		return call(HttpMethod.POST, f.api() + "/students/" + student + "/id-cards", f.admin(), (photo != null) ? Map.of("photoMediaId", photo) : null, 201);
	}

	@Test
	void theCardsPhotoIsReadByTheStudentTheirGuardiansAndTheSchoolsManagersOnly() throws Exception {
		Feed f = cardsFeed("Photo access school");
		UUID photo = idPhoto(f.admin(), f.schoolId());
		// before a card has it, only the uploader reads it
		assertThat(mediaUrlStatus(f.admin(), photo.toString())).isEqualTo(200);
		assertThat(mediaUrlStatus(f.student1(), photo.toString())).isIn(403, 404);
		assertThat(mediaUrlStatus(f.guardian1(), photo.toString())).isIn(403, 404);

		JsonNode card = issue(f, f.s1(), photo);
		assertThat(card.get("card").get("photoMediaId").asString()).isEqualTo(photo.toString());
		assertThat(mediaUrlStatus(f.admin(), photo.toString())).isEqualTo(200);
		assertThat(mediaUrlStatus(f.student1(), photo.toString())).isEqualTo(200);
		assertThat(mediaUrlStatus(f.guardian1(), photo.toString())).isEqualTo(200);
		// the lead teacher (who scans the card and sees a first name and an avatar), another child's family, a restricted or revoked
		// guardian, a teacher of another class, another student and another school's administrator read nothing
		Persona otherAdmin = this.personas.schoolAdmin(this.personas.newSchool("Photo access other school"), "photo-other-admin");
		for (Persona denied : new Persona[] { f.lead(), f.co(), f.guardian2(), f.restricted(), f.revoked(), f.otherTeacher(), f.student2(), f.otherStudent(),
				f.otherGuardian(), otherAdmin }) {
			assertThat(mediaUrlStatus(denied, photo.toString())).as(denied.name()).isIn(403, 404);
		}
		assertThat(perform(HttpMethod.GET, "/api/v1/media/" + photo + "/url?variant=SMALL", null, null).andReturn().getResponse().getStatus()).isEqualTo(401);
		// an original is never signed for an image, the card or not
		assertThat(mediaUrlStatus(f.admin(), photo.toString())).isEqualTo(200);
		assertThat(perform(HttpMethod.GET, "/api/v1/media/" + photo + "/url?variant=ORIGINAL", f.admin(), null).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
		// off again: nobody but the uploader's rights remain (the policy checks the feature on every read)
		IdCardsSwitch.off(this.configuration, this.personas, f.schoolId());
		assertThat(mediaUrlStatus(f.guardian1(), photo.toString())).isIn(403, 404);
		assertThat(mediaUrlStatus(f.student1(), photo.toString())).isIn(403, 404);
	}

	@Test
	void onlyCardManagersUploadAPhotoAndOnlyAnImageForTheSchool() throws Exception {
		Feed f = cardsFeed("Photo upload school");
		for (Persona denied : new Persona[] { f.lead(), f.student1(), f.guardian1() }) {
			assertThat(requestUpload(denied, "ID_PHOTO", "id.jpg", "image/jpeg", 1000, school(f.schoolId())).andReturn().getResponse().getStatus()).as(denied.name())
				.isIn(403, 404);
		}
		// not a PDF, not a video, not a class's media, not another school's
		assertThat(requestUpload(f.admin(), "ID_PHOTO", "id.pdf", "application/pdf", 1000, school(f.schoolId())).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
		assertThat(requestUpload(f.admin(), "ID_PHOTO", "id.mp4", "video/mp4", 1000, school(f.schoolId())).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
		assertThat(requestUpload(f.admin(), "ID_PHOTO", "id.jpg", "image/jpeg", 1000, classContext(f.classId())).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
		assertThat(requestUpload(f.admin(), "ID_PHOTO", "id.jpg", "image/jpeg", 1000, school(UUID.randomUUID())).andReturn().getResponse().getStatus()).isIn(403, 404);
		// off: even the administrator cannot start an upload
		IdCardsSwitch.off(this.configuration, this.personas, f.schoolId());
		assertThat(requestUpload(f.admin(), "ID_PHOTO", "id.jpg", "image/jpeg", 1000, school(f.schoolId())).andReturn().getResponse().getStatus()).isIn(403, 404);
	}

	@Test
	void aCardPhotoNeverEntersTheFeedOrAnyOtherObject() throws Exception {
		Feed f = cardsFeed("Photo feed school");
		UUID photo = idPhoto(f.admin(), f.schoolId());
		issue(f, f.s1(), photo);
		// the control: the same request (the same consent confirmation) with a real post photo works for the same author, in the class
		// and in the school; only the purpose of the file differs
		classPost(f.lead(), f, "control", 201, Map.of("media", refs(photo(f.lead(), f.classId())), "confirmNoUnconsentedStudents", true));
		call(HttpMethod.POST, f.api() + "/posts", f.admin(), Map.of("body", "control", "media", refs(schoolPhoto(f.admin(), f.schoolId())), "confirmNoUnconsentedStudents", true), 201);
		assertThat(count("select count(*) from posts where school_id = ?", f.schoolId())).isEqualTo(2);
		// not a class post, not a school post, not a story: the feed attaches its own purposes only, and says so (not the consent gate)
		// the uploader (who may attach what they uploaded) is told the purpose is wrong; anybody else does not even find the file
		assertThat(code(call(HttpMethod.POST, f.classApi() + "/posts", f.admin(), Map.of("body", "hello", "media", refs(photo), "confirmNoUnconsentedStudents", true), 400)))
			.isEqualTo("media.purpose_mismatch");
		assertThat(code(call(HttpMethod.POST, f.classApi() + "/posts", f.lead(), Map.of("body", "hello", "media", refs(photo), "confirmNoUnconsentedStudents", true), 404)))
			.isEqualTo("media.not_found");
		assertThat(code(call(HttpMethod.POST, f.api() + "/posts", f.admin(), Map.of("body", "hello", "media", refs(photo), "confirmNoUnconsentedStudents", true), 400))).startsWith("media.");
		assertThat(statusOf(HttpMethod.POST, f.classApi() + "/stories", f.lead(), Map.of("media", refs(photo), "confirmNoUnconsentedStudents", true))).isGreaterThanOrEqualTo(400);
		assertThat(count("select count(*) from posts where school_id = ?", f.schoolId())).isEqualTo(2);
		assertThat(count("select count(*) from post_media where media_id = ?", photo)).isZero();
		assertThat(statusOf(HttpMethod.PUT, "/api/v1/me/avatar", f.admin(), Map.of("mediaId", photo))).isGreaterThanOrEqualTo(400);
		// and a post photo, an avatar or a portfolio photo cannot become a card photo
		UUID post = photo(f.lead(), f.classId());
		assertThat(statusOf(HttpMethod.PUT, f.api() + "/id-cards/" + cardOf(f, f.s1()) + "/photo", f.admin(), Map.of("mediaId", post))).isGreaterThanOrEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, f.api() + "/students/" + f.s2() + "/id-cards", f.admin(), Map.of("photoMediaId", post))).isGreaterThanOrEqualTo(400);
		assertThat(count("select count(*) from id_cards where school_id = ? and student_id = ?", f.schoolId(), f.s2())).isZero();
	}

	private int count(String sql, Object... args) {
		return this.jdbc.queryForObject(sql, Integer.class, args);
	}

	private UUID cardOf(Feed f, UUID student) {
		return this.jdbc.queryForObject("select id from id_cards where school_id = ? and student_id = ? and status = 'ACTIVE'", UUID.class, f.schoolId(), student);
	}

	@Test
	void thePhotoCanBeReplacedRemovedAndInheritedAndAnOldOneIsDiscardedWhenNoCardUsesIt() throws Exception {
		Feed f = cardsFeed("Photo change school");
		UUID first = idPhoto(f.admin(), f.schoolId());
		JsonNode card = issue(f, f.s1(), first);
		UUID cardId = UUID.fromString(card.get("card").get("id").asString());
		// a media attached to a card cannot be deleted through the media API (the card changes it)
		assertThat(statusOf(HttpMethod.DELETE, "/api/v1/media/" + first, f.admin(), null)).isIn(403, 404, 409);
		assertThat(this.jdbc.queryForObject("select deleted_at is null from media where id = ?", Boolean.class, first)).isTrue();
		// a reissue without a photo keeps the person's previous one
		JsonNode second = call(HttpMethod.POST, f.api() + "/students/" + f.s1() + "/id-cards/reissue", f.admin(), Map.of("reason", "LOST"), 201);
		assertThat(second.get("card").get("photoMediaId").asString()).isEqualTo(first.toString());
		UUID secondId = UUID.fromString(second.get("card").get("id").asString());
		// replacing the photo of the live card: the old one is still on the replaced card, so it stays
		UUID next = idPhoto(f.admin(), f.schoolId());
		JsonNode changed = call(HttpMethod.PUT, f.api() + "/id-cards/" + secondId + "/photo", f.admin(), Map.of("mediaId", next), 200);
		assertThat(changed.get("photoMediaId").asString()).isEqualTo(next.toString());
		assertThat(this.jdbc.queryForObject("select deleted_at is null from media where id = ?", Boolean.class, first)).isTrue();
		// removing it discards the new one, which no card uses any more; the old card still has the first
		JsonNode removed = call(HttpMethod.PUT, f.api() + "/id-cards/" + secondId + "/photo", f.admin(), java.util.Collections.singletonMap("mediaId", null), 200);
		assertThat(removed.has("photoMediaId") && !removed.get("photoMediaId").isNull()).isFalse();
		org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(20)).untilAsserted(
				() -> assertThat(this.jdbc.queryForObject("select deleted_at is not null from media where id = ?", Boolean.class, next)).isTrue());
		assertThat(this.jdbc.queryForObject("select photo_media_id from id_cards where id = ?", UUID.class, cardId)).isEqualTo(first);
		// a card that ended cannot get a new photo; another school's media is refused
		assertThat(code(call(HttpMethod.PUT, f.api() + "/id-cards/" + cardId + "/photo", f.admin(), Map.of("mediaId", next), 409))).isEqualTo("idcard.card_not_active");
		Feed other = cardsFeed("Photo change other school");
		UUID foreign = idPhoto(other.admin(), other.schoolId());
		assertThat(statusOf(HttpMethod.PUT, f.api() + "/id-cards/" + secondId + "/photo", f.admin(), Map.of("mediaId", foreign))).isGreaterThanOrEqualTo(400);
		// the student sees the photo of their live card and not a stranger's
		assertThat(statusOf(HttpMethod.PUT, f.api() + "/id-cards/" + secondId + "/photo", f.student1(), Map.of("mediaId", first))).isEqualTo(403);
	}

}
