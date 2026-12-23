package com.nemaz.school.engagement;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.CertificatesSwitch;
import com.nemaz.school.support.MediaFixtures;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The school's own certificate art (rule book C5, D75): uploads of purpose CERTIFICATE_ART, registration, who reads the files, the
 * LARGE rendition, and deleting art.
 */
@IntegrationTest
class CertificateArtApiTest extends CertificateTestSupport {

	private int urlStatus(Persona who, UUID media, String variant) throws Exception {
		return statusOf(HttpMethod.GET, "/api/v1/media/" + media + "/url?variant=" + variant, who, null);
	}

	private UUID mediaOf(JsonNode art) {
		return uuid(art, "mediaId");
	}

	// --- uploading and registering (C5.1) -----------------------------------------------------

	@Test
	void c51OnlyThePointsManagersUploadImagesOfTheSchoolWhileTheFeatureIsOn() throws Exception {
		Feed f = certificateSchool("Cert art upload");
		for (Persona denied : new Persona[] { f.lead(), f.student1(), f.guardian1() }) {
			assertThat(requestUpload(denied, "CERTIFICATE_ART", "a.jpg", "image/jpeg", 1000, school(f.schoolId())).andReturn().getResponse().getStatus())
				.as(denied.name()).isIn(403, 404);
		}
		// images only (JPEG, PNG, WEBP up to 10 MB), for a school, not a class and not another school's
		assertThat(requestUpload(f.admin(), "CERTIFICATE_ART", "a.pdf", "application/pdf", 1000, school(f.schoolId())).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
		assertThat(requestUpload(f.admin(), "CERTIFICATE_ART", "a.mp4", "video/mp4", 1000, school(f.schoolId())).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
		assertThat(requestUpload(f.admin(), "CERTIFICATE_ART", "a.jpg", "image/jpeg", 11L * 1024 * 1024, school(f.schoolId())).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
		assertThat(requestUpload(f.admin(), "CERTIFICATE_ART", "a.jpg", "image/jpeg", 1000, classContext(f.classId())).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
		assertThat(requestUpload(f.admin(), "CERTIFICATE_ART", "a.jpg", "image/jpeg", 1000, school(UUID.randomUUID())).andReturn().getResponse().getStatus()).isIn(403, 404);
		assertThat(requestUpload(f.admin(), "CERTIFICATE_ART", "a.png", "image/png", 1000, school(f.schoolId())).andReturn().getResponse().getStatus()).isEqualTo(201);
		// the purpose is listed for uploads
		JsonNode policies = call(HttpMethod.GET, "/api/v1/media/policies", f.admin(), null, 200);
		assertThat(policies.toString()).contains("CERTIFICATE_ART");
		// feature off: even the administrator cannot start an upload
		CertificatesSwitch.off(this.configuration, this.personas, f.schoolId());
		assertThat(requestUpload(f.admin(), "CERTIFICATE_ART", "a.jpg", "image/jpeg", 1000, school(f.schoolId())).andReturn().getResponse().getStatus()).isIn(403, 404);
	}

	@Test
	void c51ArtIsRegisteredFromTheManagersOwnReadyUploadAndOnlyOnce() throws Exception {
		Feed f = certificateSchool("Cert art register");
		UUID media = artUpload(f.admin(), f.schoolId());
		JsonNode art = call(HttpMethod.POST, certificates(f) + "/art", f.admin(), map("kind", "EMBLEM", "name", "  School seal  ", "mediaId", media), 201);
		assertThat(art.get("kind").asString()).isEqualTo("EMBLEM");
		assertThat(art.get("name").asString()).isEqualTo("School seal");
		assertThat(art.get("mediaId").asString()).isEqualTo(media.toString());
		assertThat(art.get("active").asBoolean()).isTrue();
		assertThat(art.get("inUse").asBoolean()).isFalse();
		// the same file twice, a file that is not art, an unknown or someone else's file
		assertThat(code(call(HttpMethod.POST, certificates(f) + "/art", f.admin(), map("kind", "BACKGROUND", "name", "Again", "mediaId", media), 409))).isEqualTo("media.invalid_state");
		UUID post = schoolPhoto(f.admin(), f.schoolId());
		assertThat(code(call(HttpMethod.POST, certificates(f) + "/art", f.admin(), map("kind", "BACKGROUND", "name", "Photo", "mediaId", post), 400))).isEqualTo("media.purpose_mismatch");
		call(HttpMethod.POST, certificates(f) + "/art", f.admin(), map("kind", "BACKGROUND", "name", "Ghost", "mediaId", UUID.randomUUID()), 404);
		call(HttpMethod.POST, certificates(f) + "/art", f.admin(), map("kind", "NEON", "name", "x", "mediaId", artUpload(f.admin(), f.schoolId())), 400);
		call(HttpMethod.POST, certificates(f) + "/art", f.admin(), map("kind", "EMBLEM", "name", "", "mediaId", artUpload(f.admin(), f.schoolId())), 400);
		// another school's file
		Feed other = certificateSchool("Cert art register other");
		UUID foreign = artUpload(other.admin(), other.schoolId());
		assertThat(statusOf(HttpMethod.POST, certificates(f) + "/art", f.admin(), map("kind", "EMBLEM", "name", "Foreign", "mediaId", foreign))).isIn(400, 403, 404);
		assertThat(count("select count(*) from certificate_art where school_id = ?", f.schoolId())).isEqualTo(1);
		// who may register and read the list: the managers only; the list says what is in use
		for (Persona denied : new Persona[] { f.lead(), f.student1() }) {
			assertThat(statusOf(HttpMethod.GET, certificates(f) + "/art", denied, null)).as(denied.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.POST, certificates(f) + "/art", denied, map("kind", "EMBLEM", "name", "No", "mediaId", UUID.randomUUID()))).as(denied.name()).isEqualTo(403);
		}
		assertThat(statusOf(HttpMethod.GET, certificates(f) + "/art", other.admin(), null)).isEqualTo(404);
		assertThat(call(HttpMethod.GET, certificates(f) + "/art", f.admin(), null, 200)).hasSize(1);
	}

	@Test
	void c5ArtIsRenamedAndSwitchedOffAndAnotherSchoolsArtIsNotFound() throws Exception {
		Feed f = certificateSchool("Cert art update");
		JsonNode art = art(f, "BACKGROUND", "Frame");
		String one = certificates(f) + "/art/" + art.get("id").asString();
		JsonNode renamed = call(HttpMethod.PATCH, one, f.admin(), map("name", "Gold frame", "active", false), 200);
		assertThat(renamed.get("name").asString()).isEqualTo("Gold frame");
		assertThat(renamed.get("active").asBoolean()).isFalse();
		call(HttpMethod.PATCH, one, f.admin(), map("name", ""), 400);
		assertThat(code(call(HttpMethod.PATCH, certificates(f) + "/art/" + UUID.randomUUID(), f.admin(), map("name", "x"), 404))).isEqualTo("certificate.art_not_found");
		Feed other = certificateSchool("Cert art update other");
		assertThat(code(call(HttpMethod.PATCH, certificates(other) + "/art/" + art.get("id").asString(), other.admin(), map("name", "x"), 404))).isEqualTo("certificate.art_not_found");
		assertThat(statusOf(HttpMethod.PATCH, one, f.lead(), map("name", "x"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.PATCH, one, other.admin(), map("name", "x"))).isEqualTo(404);
	}

	// --- deleting (C5.5) ----------------------------------------------------------------------

	@Test
	void c55UnusedArtIsDeletedWithItsFileAndArtThatATemplateUsesIsA409() throws Exception {
		Feed f = certificateSchool("Cert art delete");
		JsonNode unused = art(f, "EMBLEM", "Unused seal");
		call(HttpMethod.DELETE, certificates(f) + "/art/" + unused.get("id").asString(), f.admin(), null, 204);
		assertThat(count("select count(*) from certificate_art where id = ?", uuid(unused, "id"))).isZero();
		assertThat(count("select count(*) from media where id = ? and deleted_at is not null", mediaOf(unused))).isEqualTo(1);
		assertThat(code(call(HttpMethod.DELETE, certificates(f) + "/art/" + unused.get("id").asString(), f.admin(), null, 404))).isEqualTo("certificate.art_not_found");

		JsonNode background = art(f, "BACKGROUND", "Frame");
		JsonNode signature = art(f, "SIGNATURE", "Signature");
		JsonNode emblem = art(f, "EMBLEM", "Seal");
		JsonNode template = template(f, map("name", "Uses all", "backgroundArtId", uuid(background, "id"), "emblemArtId", uuid(emblem, "id"),
				"signatures", List.of(map("name", "A", "artId", uuid(signature, "id")))));
		for (JsonNode used : new JsonNode[] { background, signature, emblem }) {
			assertThat(code(call(HttpMethod.DELETE, certificates(f) + "/art/" + used.get("id").asString(), f.admin(), null, 409))).isEqualTo("certificate.art_in_use");
			assertThat(count("select count(*) from media where id = ? and deleted_at is null", mediaOf(used))).isEqualTo(1);
		}
		assertThat(call(HttpMethod.GET, certificates(f) + "/art", f.admin(), null, 200).findValuesAsString("id")).hasSize(3);
		for (JsonNode listed : call(HttpMethod.GET, certificates(f) + "/art", f.admin(), null, 200)) {
			assertThat(listed.get("inUse").asBoolean()).isTrue();
		}
		// an inactive template, and inactive art, still use it
		call(HttpMethod.PATCH, certificates(f) + "/templates/" + template.get("id").asString(), f.admin(), map("active", false), 200);
		call(HttpMethod.PATCH, certificates(f) + "/art/" + background.get("id").asString(), f.admin(), map("active", false), 200);
		assertThat(code(call(HttpMethod.DELETE, certificates(f) + "/art/" + background.get("id").asString(), f.admin(), null, 409))).isEqualTo("certificate.art_in_use");
		// taken out of the template, it can go
		call(HttpMethod.PATCH, certificates(f) + "/templates/" + template.get("id").asString(), f.admin(), map("clearBackground", true, "signatures", List.of()), 200);
		call(HttpMethod.DELETE, certificates(f) + "/art/" + background.get("id").asString(), f.admin(), null, 204);
		call(HttpMethod.DELETE, certificates(f) + "/art/" + signature.get("id").asString(), f.admin(), null, 204);
		assertThat(statusOf(HttpMethod.DELETE, certificates(f) + "/art/" + emblem.get("id").asString(), f.lead(), null)).isEqualTo(403);
		Feed other = certificateSchool("Cert art delete other");
		assertThat(statusOf(HttpMethod.DELETE, certificates(f) + "/art/" + emblem.get("id").asString(), other.admin(), null)).isEqualTo(404);
	}

	@Test
	void c55TheGenericMediaDeleteIsRefusedForRegisteredArtButAnOrphanUploadIsDeletedByItsUploader() throws Exception {
		Feed f = certificateSchool("Cert art media delete");
		JsonNode art = art(f, "EMBLEM", "Seal");
		assertThat(statusOf(HttpMethod.DELETE, "/api/v1/media/" + mediaOf(art), f.admin(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.DELETE, "/api/v1/media/" + mediaOf(art), f.lead(), null)).isEqualTo(404);
		assertThat(count("select count(*) from media where id = ? and deleted_at is null", mediaOf(art))).isEqualTo(1);
		// an upload not registered yet: its uploader (a manager) may remove it, nobody else
		UUID orphan = artUpload(f.admin(), f.schoolId());
		assertThat(statusOf(HttpMethod.DELETE, "/api/v1/media/" + orphan, f.lead(), null)).isIn(403, 404);
		call(HttpMethod.DELETE, "/api/v1/media/" + orphan, f.admin(), null, 204);
		assertThat(count("select count(*) from media where id = ? and deleted_at is not null", orphan)).isEqualTo(1);
	}

	// --- reading (C5.3, C5.4) -----------------------------------------------------------------

	@Test
	void c53ActiveArtOfAnActiveTemplateIsReadByWhoMayPrintAndAnythingElseByManagersOnly() throws Exception {
		Feed f = certificateSchool("Cert art read");
		Persona otherAdmin = this.personas.schoolAdmin(this.personas.newSchool("Cert art read other school"), "cert-art-read-other-admin");
		JsonNode background = art(f, "BACKGROUND", "Frame");
		JsonNode signature = art(f, "SIGNATURE", "Signature");
		JsonNode emblem = art(f, "EMBLEM", "Seal");
		JsonNode unusedArt = art(f, "EMBLEM", "Unused");
		JsonNode template = template(f, map("name", "T", "backgroundArtId", uuid(background, "id"), "emblemArtId", uuid(emblem, "id"),
				"signatures", List.of(map("name", "A", "artId", uuid(signature, "id")))));
		String templateUrl = certificates(f) + "/templates/" + template.get("id").asString();
		UUID bg = mediaOf(background);
		UUID sig = mediaOf(signature);
		UUID seal = mediaOf(emblem);
		UUID unused = mediaOf(unusedArt);

		// families may not print by default: the staff read the art of an active template, families do not
		for (UUID media : new UUID[] { bg, sig, seal }) {
			for (Persona staff : new Persona[] { f.admin(), f.lead(), f.otherTeacher(), f.subject() }) {
				assertThat(urlStatus(staff, media, "MEDIUM")).as(staff.name()).isEqualTo(200);
			}
			for (Persona family : new Persona[] { f.student1(), f.student2(), f.guardian1(), f.guardian2(), f.otherGuardian(), f.otherStudent(), otherAdmin }) {
				assertThat(urlStatus(family, media, "MEDIUM")).as(family.name() + " (families off)").isIn(403, 404);
			}
		}
		assertThat(urlStatus(null, bg, "MEDIUM")).isEqualTo(401);
		// families switched on: the school's students and the guardians of its students read them; restricted and revoked links still
		// count as a guardian of the school only when the link is live (the school's other children's guardians read too)
		setFamilies(f, true);
		for (UUID media : new UUID[] { bg, sig, seal }) {
			for (Persona family : new Persona[] { f.student1(), f.student2(), f.otherStudent(), f.guardian1(), f.guardian2(), f.otherGuardian() }) {
				assertThat(urlStatus(family, media, "MEDIUM")).as(family.name() + " (families on)").isEqualTo(200);
			}
			for (Persona denied : new Persona[] { f.revoked(), f.restricted(), otherAdmin }) {
				assertThat(urlStatus(denied, media, "MEDIUM")).as(denied.name()).isIn(403, 404);
			}
		}
		// art no active template uses is the managers' (staff and families do not read it)
		assertThat(urlStatus(f.admin(), unused, "MEDIUM")).isEqualTo(200);
		for (Persona denied : new Persona[] { f.lead(), f.student1(), f.guardian1() }) {
			assertThat(urlStatus(denied, unused, "MEDIUM")).as(denied.name()).isIn(403, 404);
		}
		// inactive art, inactive template, feature off: managers only
		call(HttpMethod.PATCH, certificates(f) + "/art/" + background.get("id").asString(), f.admin(), map("active", false), 200);
		assertThat(urlStatus(f.admin(), bg, "MEDIUM")).isEqualTo(200);
		assertThat(urlStatus(f.lead(), bg, "MEDIUM")).isIn(403, 404);
		assertThat(urlStatus(f.student1(), bg, "MEDIUM")).isIn(403, 404);
		assertThat(urlStatus(f.guardian1(), seal, "MEDIUM")).isEqualTo(200);
		call(HttpMethod.PATCH, templateUrl, f.admin(), map("active", false), 200);
		assertThat(urlStatus(f.admin(), seal, "MEDIUM")).isEqualTo(200);
		assertThat(urlStatus(f.guardian1(), seal, "MEDIUM")).isIn(403, 404);
		assertThat(urlStatus(f.lead(), sig, "MEDIUM")).isIn(403, 404);
		call(HttpMethod.PATCH, templateUrl, f.admin(), map("active", true), 200);
		assertThat(urlStatus(f.guardian1(), seal, "MEDIUM")).isEqualTo(200);
		CertificatesSwitch.off(this.configuration, this.personas, f.schoolId());
		assertThat(urlStatus(f.guardian1(), seal, "MEDIUM")).isIn(403, 404);
		assertThat(urlStatus(f.lead(), seal, "MEDIUM")).isIn(403, 404);
		assertThat(urlStatus(f.admin(), seal, "MEDIUM")).isEqualTo(200);
		// never an original
		assertThat(urlStatus(f.admin(), seal, "ORIGINAL")).isGreaterThanOrEqualTo(400);
	}

	@Test
	void c52OnlyCertificateArtHasALargeRenditionForPrint() throws Exception {
		Feed f = certificateSchool("Cert art large");
		UUID big = UUID.fromString(uploadReady(f.admin(), "CERTIFICATE_ART", "big.jpg", "image/jpeg", MediaFixtures.jpeg(3000, 2000), school(f.schoolId())).get("id").asString());
		JsonNode art = call(HttpMethod.POST, certificates(f) + "/art", f.admin(), map("kind", "BACKGROUND", "name", "Big", "mediaId", big), 201);
		assertThat(urlStatus(f.admin(), mediaOf(art), "LARGE")).isEqualTo(200);
		assertThat(this.jdbc.queryForList("select variant from media_variants where media_id = ? order by width", String.class, big))
			.containsExactly("THUMB", "SMALL", "MEDIUM", "LARGE");
		assertThat(this.jdbc.queryForObject("select width from media_variants where media_id = ? and variant = 'LARGE'", Integer.class, big)).isEqualTo(2400);
		// a post photo keeps its three renditions; LARGE is not found for it
		UUID photo = photo(f.lead(), f.classId());
		// (the fixture photo is small, so its renditions share one width: their order is not defined)
		assertThat(this.jdbc.queryForList("select variant from media_variants where media_id = ?", String.class, photo))
			.containsExactlyInAnyOrder("THUMB", "SMALL", "MEDIUM");
		assertThat(urlStatus(f.lead(), photo, "LARGE")).isEqualTo(404);
		assertThat(urlStatus(f.lead(), photo, "MEDIUM")).isEqualTo(200);
	}

}
