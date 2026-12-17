package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaInfo;
import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaPurposePolicy;
import com.nemaz.school.media.MediaStatus;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * M47 the platform's side and the rules around group classes: operations cancel a weekly time or one enrolment (never their own), a
 * suspended tutor's weekly times are cancelled and refunded, a learner with a place cannot be deleted, the class image's policy (purpose
 * GROUP_CLASS), the hold limits shared with the lessons and failing closed.
 */
@IntegrationTest
class GroupPlatformTest extends GroupTestSupport {

	@Autowired
	List<MediaPurposePolicy> mediaPolicies;

	@Test
	void operationsCancelAWeeklyTimeOrOneEnrolmentButNeverTheirOwn() throws Exception {
		Tutor tutor = tutor("group-ops-tutor");
		UUID classId = publishedClass(tutor, "Economics", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 5, 10, 2, null);
		Persona family = adult("group-ops-family");
		UUID enrolment = enrolled(family, learner(family, "Ops"), section);
		// an operator who is also a booking adult of the weekly time decides nothing about it
		Persona ownAdmin = admin("group-ops-own");
		this.personas.setDateOfBirth(ownAdmin.userId(), LocalDate.now(ZoneOffset.UTC).minusYears(35));
		acceptNotice(ownAdmin);
		UUID own = enrolled(ownAdmin, learner(ownAdmin, "Own"), section);
		assertThat(code(call(HttpMethod.POST, PLATFORM_GROUPS + "/group-sections/" + section + "/cancel", ownAdmin, map("reasonCode", "SAFETY"), 409)))
			.isEqualTo("tutoring.own_lesson");
		assertThat(code(call(HttpMethod.POST, PLATFORM_GROUPS + "/group-enrolments/" + own + "/cancel", ownAdmin, map("reasonCode", "SAFETY"), 409)))
			.isEqualTo("tutoring.own_lesson");
		Persona ops = admin("group-ops");
		// a family's reason is not the platform's
		assertThat(code(call(HttpMethod.POST, PLATFORM_GROUPS + "/group-enrolments/" + enrolment + "/cancel", ops, map("reasonCode", "SCHEDULE_CHANGE"), 400)))
			.isEqualTo("tutoring.cancel_reason_invalid");
		JsonNode one = call(HttpMethod.POST, PLATFORM_GROUPS + "/group-enrolments/" + enrolment + "/cancel", ops, map("reasonCode", "SAFETY"), 200);
		assertThat(enrolmentStatus(enrolment)).isEqualTo("CANCELLED");
		assertThat(refunded(enrolment)).isEqualTo(80_000);
		assertThat(one.get("enrolments")).hasSize(2);
		assertThat(notices(family.userId(), "TUTORING_GROUP_ENROLMENT_CANCELLED")).isEqualTo(1);
		assertThat(notices(tutor.id(), "TUTORING_GROUP_ENROLMENT_CANCELLED")).isEqualTo(1);
		// the list and the single read (ids, money and states)
		JsonNode list = call(HttpMethod.GET, PLATFORM_GROUPS + "/group-sections?tutorId=" + tutor.id(), ops, null, 200);
		assertThat(list.get("items")).hasSize(1);
		JsonNode read = call(HttpMethod.GET, PLATFORM_GROUPS + "/group-sections/" + section, ops, null, 200);
		assertThat(read.get("sessions")).hasSize(2);
		assertThat(read.toString()).doesNotContain("Ops", "Economics");
		// the whole weekly time: the other family refunded, both told
		JsonNode all = call(HttpMethod.POST, PLATFORM_GROUPS + "/group-sections/" + section + "/cancel", ops, map("reasonCode", "SAFETY"), 200);
		assertThat(all.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(refunded(own)).isEqualTo(80_000);
		assertThat(notices(ownAdmin.userId(), "TUTORING_GROUP_SECTION_CANCELLED")).isEqualTo(1);
		assertThat(notices(tutor.id(), "TUTORING_GROUP_SECTION_CANCELLED")).isEqualTo(1);
		// nobody else: a family or the tutor is 403 on the platform's endpoints
		call(HttpMethod.GET, PLATFORM_GROUPS + "/group-sections", family, null, 403);
		call(HttpMethod.POST, PLATFORM_GROUPS + "/group-sections/" + section + "/cancel", tutor.persona(), map("reasonCode", "SAFETY"), 403);
	}

	@Test
	void aSuspendedTutorsWeeklyTimesAreCancelledAndALearnerWithAPlaceCannotBeDeleted() throws Exception {
		Tutor tutor = tutor("group-susp-tutor");
		UUID classId = publishedClass(tutor, "Statistics", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 5, 12, 2, null);
		Persona family = adult("group-susp-family");
		UUID learner = learner(family, "Kept");
		UUID enrolment = enrolled(family, learner, section);
		assertThat(code(call(HttpMethod.DELETE, LEARNERS + "/" + learner, family, null, 409))).isEqualTo("tutoring.learner_has_bookings");
		call(HttpMethod.POST, "/api/v1/platform/tutors/" + tutor.id() + "/suspend", this.personas.platformModerator("group-susp-moderator"),
				map("reasonCode", "OTHER"), 204);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(sectionStatus(section)).isEqualTo("CANCELLED"));
		assertThat(enrolmentStatus(enrolment)).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select cancel_reason from tutoring_group_sections where id = ?", String.class, section)).isEqualTo("TUTOR_SUSPENDED");
		assertThat(refunded(enrolment)).isEqualTo(80_000);
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(family.userId(), "TUTORING_GROUP_SECTION_CANCELLED") == 1);
	}

	@Test
	void theClassImageIsTheTutorsAndIsReadByFamiliesOnlyWhileTheClassIsOffered() throws Exception {
		MediaPurposePolicy policy = this.mediaPolicies.stream().filter((p) -> p.purpose() == MediaPurpose.GROUP_CLASS).findFirst().orElseThrow();
		Tutor tutor = tutor("group-image-tutor");
		Persona family = adult("group-image-family");
		Persona child = this.personas.get(com.nemaz.school.support.Personas.Name.STUDENT_A1);
		CurrentUser asTutor = new CurrentUser(tutor.id(), Ids.newId(), Locale.ENGLISH, List.of());
		CurrentUser asFamily = new CurrentUser(family.userId(), Ids.newId(), Locale.ENGLISH, List.of());
		CurrentUser asChild = new CurrentUser(child.userId(), Ids.newId(), Locale.ENGLISH, List.of());
		// uploads: the tutor into their own context only
		assertThat(policy.canCreate(asTutor, MediaContext.user(tutor.id()))).isTrue();
		assertThat(policy.canCreate(asTutor, MediaContext.user(family.userId()))).isFalse();
		assertThat(policy.canCreate(asFamily, MediaContext.user(family.userId()))).isFalse();
		UUID media = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status, original_filename)
				values (?, ?, 'GROUP_CLASS', 'USER', ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 1000, 'READY', 'class.jpg')""", media, tutor.id(), tutor.id(),
				"users/" + tutor.id() + "/group-class/" + media + "/original");
		MediaInfo info = new MediaInfo(media, tutor.id(), MediaPurpose.GROUP_CLASS, MediaContext.user(tutor.id()), null, MediaStatus.READY, MediaKind.IMAGE,
				"image/jpeg");
		// not named by any class: nobody but the tutor
		assertThat(policy.canRead(asFamily, info)).isFalse();
		UUID classId = publishedClass(tutor, "Drawing", 1, 4, 40_000);
		this.jdbc.update("update tutoring_group_classes set image_media_id = ?, approved_image_media_id = ? where id = ?", media, media, classId);
		// a published class without a weekly time that takes enrolments is not offered
		assertThat(policy.canRead(asFamily, info)).isFalse();
		UUID section = publishedSection(tutor, classId, 6, 9, 2, null);
		assertThat(policy.canRead(asFamily, info)).isTrue();
		assertThat(policy.canRead(asChild, info)).isFalse();
		// the image a class names cannot be deleted by the tutor
		assertThat(policy.canManage(asTutor, info)).isFalse();
		// an enrolled family; then the tutor puts a new image up for review: the families read only the last approved one
		Persona enrolled = adult("group-image-enrolled");
		enrolled(enrolled, learner(enrolled, "Painter"), section);
		CurrentUser asEnrolled = new CurrentUser(enrolled.userId(), Ids.newId(), Locale.ENGLISH, List.of());
		UUID pending = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status, original_filename)
				values (?, ?, 'GROUP_CLASS', 'USER', ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 1000, 'READY', 'new.jpg')""", pending, tutor.id(), tutor.id(),
				"users/" + tutor.id() + "/group-class/" + pending + "/original");
		MediaInfo pendingInfo = new MediaInfo(pending, tutor.id(), MediaPurpose.GROUP_CLASS, MediaContext.user(tutor.id()), null, MediaStatus.READY,
				MediaKind.IMAGE, "image/jpeg");
		this.jdbc.update("update tutoring_group_classes set image_media_id = ?, status = 'PENDING_REVIEW' where id = ?", pending, classId);
		assertThat(policy.canRead(asEnrolled, info)).isTrue();
		assertThat(policy.canRead(asEnrolled, pendingInfo)).isFalse();
		assertThat(policy.canRead(asTutor, pendingInfo)).isTrue();
		// back in review: families who are not enrolled no longer read it
		assertThat(policy.canRead(asFamily, info)).isFalse();
		this.jdbc.update("update tutoring_group_classes set image_media_id = null, approved_image_media_id = null where id = ?", classId);
		this.jdbc.update("delete from media where id in (?, ?)", media, pending);
	}

	@Test
	void holdsShareTheLessonsLimitsAndFailClosed() throws Exception {
		Tutor tutor = tutor("group-limit-tutor");
		UUID classId = publishedClass(tutor, "Logic", 1, 10, 40_000);
		UUID section = publishedSection(tutor, classId, 5, 16, 2, null);
		Persona family = adult("group-limit-family");
		set("tutoring.max_live_holds", 1);
		// an individual hold and a group hold count together
		held(family, learner(family, "Lesson"), tutor, at(2, 10));
		assertThat(code(enrol(family, learner(family, "Group"), section, 409))).isEqualTo("tutoring.too_many_holds");
		set("tutoring.max_live_holds", 3);
		UUID down = learner(family, "Down");
		this.rateLimits.set(ControllableRateLimitStore.State.DOWN);
		try {
			int before = count("select count(*) from tutoring_group_enrolments");
			assertThat(enrol(family, down, section, 503).path("code").asString()).isEqualTo("rate_limit.unavailable");
			assertThat(count("select count(*) from tutoring_group_enrolments")).isEqualTo(before);
		}
		finally {
			this.rateLimits.restore();
		}
	}

}
