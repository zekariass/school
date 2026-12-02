package com.nemaz.school.library;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.MediaFixtures;
import com.nemaz.school.media.MediaDeleted;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Files of the library (media purpose LIBRARY): who uploads, who reads which rendition, and licence-controlled downloads: the signed
 * original of a document or audio file only where the licence and the owner allow downloading, images only as variants, only READY
 * (scanned) files attach, and one file belongs to one resource.
 */
@IntegrationTest
class LibraryMediaTest extends LibraryTestSupport {

	@org.springframework.beans.factory.annotation.Autowired
	org.springframework.context.ApplicationEventPublisher events;

	private UUID pdfResource(Lib l, Persona as, boolean downloadable, Map<String, Object> rule) throws Exception {
		UUID file = uploadPdf(as, l.schoolId());
		Map<String, Object> body = body("title", "Worksheet " + UUID.randomUUID(), "resourceType", "PDF", "mediaId", file, "licenseType", "OWNED",
				"rightsConfirmed", true, "downloadable", downloadable);
		UUID id = create(l, as, body);
		rules(l, as, id, rule);
		publish(l, as, id);
		return UUID.fromString(get(l.base() + "/resources/" + id, as).get("media").get("id").asString());
	}

	@Test
	void onlyStaffAndManagersUploadAndTheFileIsTheirsUntilAttached() throws Exception {
		Lib l = lib("med-upload");
		for (Persona who : List.of(l.teacher5(), l.staffOnly(), l.admin())) {
			assertThat(requestUpload(who, "LIBRARY", "a.pdf", "application/pdf", 100, school(l.schoolId())).andReturn().getResponse().getStatus())
				.as(who.name()).isEqualTo(201);
		}
		for (Persona who : List.of(l.s5A(), l.g5A(), l.stranger(), l.otherTeacher())) {
			assertThat(requestUpload(who, "LIBRARY", "a.pdf", "application/pdf", 100, school(l.schoolId())).andReturn().getResponse().getStatus())
				.as(who.name()).isEqualTo(403);
		}
		// no video, no spreadsheets; audio and images and PDFs yes
		for (String mime : List.of("video/mp4", "text/csv", "application/zip")) {
			assertThat(requestUpload(l.teacher5(), "LIBRARY", "x", mime, 100, school(l.schoolId())).andReturn().getResponse().getStatus()).as(mime).isEqualTo(400);
		}
		for (String mime : List.of("audio/mpeg", "audio/ogg", "audio/wav", "image/png")) {
			assertThat(requestUpload(l.teacher5(), "LIBRARY", "x", mime, 100, school(l.schoolId())).andReturn().getResponse().getStatus()).as(mime).isEqualTo(201);
		}
		// a file not yet attached is its uploader's alone
		UUID file = uploadPdf(l.teacher5(), l.schoolId());
		assertThat(mediaStatus(l.teacher5(), file, "PDF_PREVIEW")).isEqualTo(200);
		for (Persona who : List.of(l.admin(), l.staffOnly(), l.s5A(), l.stranger())) {
			assertThat(mediaStatus(who, file, "PDF_PREVIEW")).as(who.name()).isEqualTo(404);
		}
	}

	@Test
	void onlyAReadyFileOfTheCreatorsOwnUploadAttachesAndOnlyOnce() throws Exception {
		Lib l = lib("med-attach");
		JsonNode ticket = newUpload(l.teacher5(), "LIBRARY", "late.pdf", "application/pdf", MediaFixtures.pdf(1), school(l.schoolId()));
		UUID notReady = UUID.fromString(ticket.get("mediaId").asString());
		int status = statusOf(HttpMethod.POST, l.base() + "/resources", l.teacher5(),
				body("title", "Early", "resourceType", "PDF", "mediaId", notReady));
		assertThat(status).isEqualTo(409);
		// somebody else's upload is not yours to attach
		UUID theirs = uploadPdf(l.staffOnly(), l.schoolId());
		assertThat(statusOf(HttpMethod.POST, l.base() + "/resources", l.teacher5(), body("title", "Stolen", "resourceType", "PDF", "mediaId", theirs)))
			.isIn(403, 404);
		// a file of another purpose or school does not attach
		UUID otherSchoolFile = uploadPdf(l.otherTeacher(), l.otherSchool());
		assertThat(statusOf(HttpMethod.POST, l.base() + "/resources", l.teacher5(), body("title", "Foreign", "resourceType", "PDF", "mediaId", otherSchoolFile)))
			.isIn(403, 404, 409);
		// one file, one resource
		UUID file = uploadPdf(l.teacher5(), l.schoolId());
		create(l, l.teacher5(), body("title", "First", "resourceType", "PDF", "mediaId", file));
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(), body("title", "Second", "resourceType", "PDF", "mediaId", file), 409))
			.isEqualTo("library.media_in_use");
		// only images, documents and audio: a file that is none of them is not a library file (and the media rules refuse most at upload)
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(), body("title", "Typed", "resourceType", "AUDIO", "mediaId", uploadPdf(l.teacher5(), l.schoolId())), 422))
			.isEqualTo("library.type_mismatch");
	}

	@Test
	void theOriginalOfADocumentIsSignedOnlyWhereTheLicenceAndTheOwnerAllowDownloading() throws Exception {
		Lib l = lib("med-download");
		UUID viewOnly = pdfResource(l, l.teacher5(), false, rule("CLASS", "classId", l.class5A()));
		UUID downloadable = pdfResource(l, l.teacher5(), true, rule("CLASS", "classId", l.class5A()));
		for (Persona reader : List.of(l.s5A(), l.g5A())) {
			// the preview of either is open to the audience
			assertThat(mediaStatus(reader, viewOnly, "PDF_PREVIEW")).as(reader.name()).isEqualTo(200);
			assertThat(mediaStatus(reader, downloadable, "PDF_PREVIEW")).as(reader.name()).isEqualTo(200);
			// the original only where downloading is allowed
			assertThat(failure(HttpMethod.GET, "/api/v1/media/" + viewOnly + "/url", reader, null, 403)).isEqualTo("media.original_not_allowed");
			assertThat(failure(HttpMethod.GET, "/api/v1/media/" + viewOnly + "/url?variant=ORIGINAL", reader, null, 403)).isEqualTo("media.original_not_allowed");
			JsonNode signed = get("/api/v1/media/" + downloadable + "/url", reader);
			HttpResponse<byte[]> file = fetch(signed.get("url").asString());
			assertThat(file.statusCode()).isEqualTo(200);
			assertThat(new String(file.body(), 0, 5)).isEqualTo("%PDF-");
		}
		// the capability says so too
		UUID viewOnlyResource = this.jdbc.queryForObject("select id from library_resources where media_id = ?", UUID.class, viewOnly);
		UUID downloadableResource = this.jdbc.queryForObject("select id from library_resources where media_id = ?", UUID.class, downloadable);
		assertThat(get(l.base() + "/resources/" + viewOnlyResource, l.s5A()).get("capabilities").get("canDownload").asBoolean()).isFalse();
		assertThat(get(l.base() + "/resources/" + downloadableResource, l.s5A()).get("capabilities").get("canDownload").asBoolean()).isTrue();
		// the owner and the library managers always reach their own file
		assertThat(mediaStatus(l.teacher5(), viewOnly, null)).isEqualTo(200);
		assertThat(mediaStatus(l.admin(), viewOnly, null)).isEqualTo(200);
		// somebody the rule does not reach gets nothing of either
		for (Persona other : List.of(l.s5B(), l.s6A(), l.teacher6(), l.stranger(), l.otherStudent(), l.gRestricted())) {
			assertThat(mediaStatus(other, downloadable, "PDF_PREVIEW")).as(other.name()).isEqualTo(404);
			assertThat(mediaStatus(other, downloadable, null)).as(other.name()).isEqualTo(404);
		}
		// switching downloading off takes the original back at once
		call(HttpMethod.PATCH, l.base() + "/resources/" + downloadableResource, l.teacher5(), Map.of("downloadable", false), 200);
		assertThat(mediaStatus(l.s5A(), downloadable, null)).isEqualTo(403);
		assertThat(mediaStatus(l.s5A(), downloadable, "PDF_PREVIEW")).isEqualTo(200);
	}

	@Test
	void imagesAreServedOnlyAsVariantsWhateverTheLicence() throws Exception {
		Lib l = lib("med-image");
		UUID file = uploadImage(l.teacher5(), l.schoolId());
		UUID id = create(l, l.teacher5(), body("title", "A chart", "resourceType", "NOTES", "mediaId", file, "licenseType", "CC_BY", "rightsConfirmed", true));
		rules(l, l.teacher5(), id, rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		publish(l, l.teacher5(), id);
		for (String variant : List.of("THUMB", "SMALL", "MEDIUM")) {
			assertThat(mediaStatus(l.s5B(), file, variant)).as(variant).isEqualTo(200);
		}
		assertThat(failure(HttpMethod.GET, "/api/v1/media/" + file + "/url?variant=ORIGINAL", l.s5B(), null, 400)).isEqualTo("media.original_not_available");
		assertThat(failure(HttpMethod.GET, "/api/v1/media/" + file + "/url", l.s5B(), null, 400)).isEqualTo("media.variant_required");
		assertThat(mediaStatus(l.s6A(), file, "THUMB")).isEqualTo(404);
		// an image cannot be marked downloadable into a way to fetch the original: the capability stays off
		assertThat(get(l.base() + "/resources/" + id, l.s5B()).get("capabilities").get("canDownload").asBoolean()).isFalse();
	}

	@Test
	void audioIsPlayedFromItsFileSoItNeedsALicenceThatAllowsCopies() throws Exception {
		Lib l = lib("med-audio");
		UUID file = uploadAudio(l.teacher5(), l.schoolId());
		UUID id = create(l, l.teacher5(), body("title", "A story", "resourceType", "AUDIO", "mediaId", file, "licenseType", "OWNED", "rightsConfirmed", true));
		assertThat(failure(HttpMethod.POST, l.base() + "/resources/" + id + "/publish", l.teacher5(), null, 422)).isEqualTo("library.audio_needs_download");
		call(HttpMethod.PATCH, l.base() + "/resources/" + id, l.teacher5(), Map.of("downloadable", true), 200);
		rules(l, l.teacher5(), id, rule("CLASS", "classId", l.class5A(), "audienceRoles", List.of("STUDENT")));
		publish(l, l.teacher5(), id);
		assertThat(get("/api/v1/media/" + file + "/url", l.s5A()).get("url").asString()).startsWith("http");
		assertThat(mediaStatus(l.s5B(), file, null)).isEqualTo(404);
		assertThat(mediaStatus(l.g5A(), file, null)).as("guardians are not in this rule's roles").isEqualTo(404);
		// an audio file belongs to an AUDIO resource, and a PDF to anything but
		assertThat(failure(HttpMethod.POST, l.base() + "/resources", l.teacher5(), body("title", "Wrong", "resourceType", "NOTES", "mediaId", uploadAudio(l.teacher5(), l.schoolId())), 422))
			.isEqualTo("library.type_mismatch");
	}

	@Test
	void deletingOrReplacingAFileReleasesIt() throws Exception {
		Lib l = lib("med-release");
		UUID first = uploadPdf(l.teacher5(), l.schoolId());
		UUID second = uploadPdf(l.teacher5(), l.schoolId());
		UUID id = create(l, l.teacher5(), body("title", "Versions", "resourceType", "PDF", "mediaId", first));
		call(HttpMethod.PATCH, l.base() + "/resources/" + id, l.teacher5(), Map.of("mediaId", second), 200);
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, first)).isEqualTo("DELETED");
		call(HttpMethod.DELETE, l.base() + "/resources/" + id, l.teacher5(), null, 204);
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, second)).isEqualTo("DELETED");
		assertThat(mediaStatus(l.teacher5(), second, "PDF_PREVIEW")).isEqualTo(404);
		// a link resource has no file
		JsonNode link = call(HttpMethod.POST, l.base() + "/resources", l.teacher5(), link("Just a link"), 201);
		assertThat(link.hasNonNull("media")).isFalse();
	}

	@Test
	void aDeletedFileLeavesItsResourceArchivedNotBroken() throws Exception {
		Lib l = lib("med-gone");
		UUID file = uploadPdf(l.teacher5(), l.schoolId());
		UUID id = create(l, l.teacher5(), body("title", "Will lose its file", "resourceType", "PDF", "mediaId", file, "licenseType", "OWNED", "rightsConfirmed", true));
		rules(l, l.teacher5(), id, rule("CLASS", "classId", l.class5A()));
		publish(l, l.teacher5(), id);
		// the uploader may delete a file through the media API only while it is unattached
		assertThat(statusOf(HttpMethod.DELETE, "/api/v1/media/" + file, l.teacher5(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.DELETE, "/api/v1/media/" + file, l.s5A(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.DELETE, "/api/v1/media/" + file, l.stranger(), null)).isEqualTo(404);
		// when the media module deletes it (an administrator, a retention job) the resource is archived
		this.tx.executeWithoutResult((status) -> this.events.publishEvent(new MediaDeleted(file)));
		org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() ->
			assertThat(this.jdbc.queryForObject("select status from library_resources where id = ?", String.class, id)).isEqualTo("ARCHIVED"));
		assertThat(this.jdbc.queryForObject("select media_id is null from library_resources where id = ?", Boolean.class, id)).isTrue();
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + id, l.s5A(), null)).isEqualTo(404);
	}

}
