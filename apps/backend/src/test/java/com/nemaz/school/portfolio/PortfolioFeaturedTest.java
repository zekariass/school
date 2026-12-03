package com.nemaz.school.portfolio;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Rule book P13: featured work at class and school level, and the showcases. */
@IntegrationTest
class PortfolioFeaturedTest extends PortfolioFullTestSupport {

	private String classShowcase(Pf p) {
		return p.classApi() + "/portfolio/featured";
	}

	private String schoolShowcase(Pf p) {
		return p.api() + "/portfolio/featured";
	}

	private String featured(Pf p, UUID item) {
		return p.item(item) + "/featured";
	}

	@Test
	void classTeachersFeatureForTheClassAndOnlyTheSchoolsReviewersFeatureForTheWholeSchool() throws Exception {
		Pf p = pff("ft1");
		cap(p, "SCHOOL");
		UUID item = approved(p, p.student1(), "poem", "SCHOOL");
		assertThat(code(call(HttpMethod.PUT, featured(p, item) + "?scope=SCHOOL", p.lead(), null, 403))).isEqualTo("portfolio.feature_school_not_allowed");
		assertThat(get(p.item(item), p.lead()).path("featuredScope").isMissingNode()).isTrue();
		JsonNode classLevel = call(HttpMethod.PUT, featured(p, item), p.lead(), null, 200);
		assertThat(classLevel.get("featured").asBoolean()).isTrue();
		assertThat(classLevel.get("featuredScope").asString()).isEqualTo("CLASS");
		JsonNode schoolLevel = call(HttpMethod.PUT, featured(p, item) + "?scope=SCHOOL", p.admin(), null, 200);
		assertThat(schoolLevel.get("featuredScope").asString()).isEqualTo("SCHOOL");
		// a class teacher can neither take a school feature back nor lower it to the class
		assertThat(code(call(HttpMethod.DELETE, featured(p, item), p.lead(), null, 403))).isEqualTo("portfolio.feature_school_not_allowed");
		assertThat(code(call(HttpMethod.PUT, featured(p, item), p.lead(), null, 403))).isEqualTo("portfolio.feature_school_not_allowed");
		assertThat(get(p.item(item), p.student1()).get("featuredScope").asString()).isEqualTo("SCHOOL");
		call(HttpMethod.PUT, featured(p, item) + "?scope=CLASS", p.admin(), null, 200);
		assertThat(get(p.item(item), p.lead()).get("featuredScope").asString()).isEqualTo("CLASS");
		call(HttpMethod.DELETE, featured(p, item), p.lead(), null, 200);
		assertThat(get(p.item(item), p.lead()).path("featuredScope").isMissingNode()).isTrue();
		// the history says what happened, with the scope as a code
		assertThat(this.jdbc.queryForList("select action || ':' || coalesce(note, '') from portfolio_approvals where item_id = ? and action like '%FEATURED' order by id",
				String.class, item)).containsExactly("FEATURED:CLASS", "FEATURED:SCHOOL", "FEATURED:CLASS", "UNFEATURED:");
		// who may do what shows in the item
		assertThat(get(p.item(item), p.admin()).get("capabilities").get("canFeatureForSchool").asBoolean()).isTrue();
		assertThat(get(p.item(item), p.lead()).get("capabilities").get("canFeatureForSchool").asBoolean()).isFalse();
		assertThat(get(p.item(item), p.student1()).get("capabilities").get("canFeatureForSchool").asBoolean()).isFalse();
		// students, guardians and non-reviewers cannot feature at all
		for (Persona who : List.of(p.student1(), p.guardian1())) {
			assertThat(statusOf(HttpMethod.PUT, featured(p, item), who, null)).as(who.name()).isIn(403, 404);
		}
	}

	@Test
	void aSchoolFeatureNeedsTheFullPortfolioButTheClassMarkKeepsWorking() throws Exception {
		Pf p = pf("ft2");
		UUID item = approved(p, p.student1(), "poem", "GUARDIANS");
		assertThat(code(call(HttpMethod.PUT, featured(p, item) + "?scope=SCHOOL", p.admin(), null, 403))).isEqualTo("portfolio.full_disabled");
		call(HttpMethod.PUT, featured(p, item), p.lead(), null, 200);
		call(HttpMethod.DELETE, featured(p, item), p.lead(), null, 200);
		assertThat(code(call(HttpMethod.GET, classShowcase(p), p.lead(), null, 403))).isEqualTo("portfolio.full_disabled");
		assertThat(code(call(HttpMethod.GET, schoolShowcase(p), p.lead(), null, 403))).isEqualTo("portfolio.full_disabled");
		assertThat(statusOf(HttpMethod.GET, schoolShowcase(p), p.adminB(), null)).isEqualTo(404);
	}

	@Test
	void theClassShowcaseListsFeaturedWorkTheClassMaySeeAndNothingElse() throws Exception {
		Pf p = pff("ft3");
		cap(p, "CLASS");
		UUID forClass = approved(p, p.student1(), "class work", "CLASS");
		UUID forFamily = approved(p, p.student1(), "family work", "GUARDIANS");
		UUID notFeatured = approved(p, p.student1(), "plain", "CLASS");
		for (UUID id : List.of(forClass, forFamily)) {
			call(HttpMethod.PUT, featured(p, id), p.lead(), null, 200);
		}
		assertThat(ids(get(classShowcase(p), p.student2()))).containsExactly(forClass.toString());
		assertThat(ids(get(classShowcase(p), p.student1()))).containsExactly(forClass.toString());
		assertThat(ids(get(classShowcase(p), p.artTeacher()))).containsExactly(forClass.toString());
		// a feature never widens an audience: the guardians' item stays out of the class's showcase even for reviewers
		assertThat(ids(get(classShowcase(p), p.lead()))).doesNotContain(forFamily.toString(), notFeatured.toString());
		// outsiders
		assertThat(statusOf(HttpMethod.GET, classShowcase(p), p.otherStudent(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, classShowcase(p), p.studentB(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, classShowcase(p), null, null)).isEqualTo(401);
		// the school's cap lowers it live and raising it brings it back
		cap(p, "GUARDIANS");
		assertThat(ids(get(classShowcase(p), p.student2()))).isEmpty();
		cap(p, "CLASS");
		assertThat(ids(get(classShowcase(p), p.student2()))).containsExactly(forClass.toString());
		// taking the mark away, archiving and deleting remove it
		call(HttpMethod.DELETE, featured(p, forClass), p.lead(), null, 200);
		assertThat(ids(get(classShowcase(p), p.student2()))).isEmpty();
		call(HttpMethod.PUT, featured(p, forClass), p.lead(), null, 200);
		post(p.item(forClass) + "/archive", p.lead(), body(), 200);
		assertThat(ids(get(classShowcase(p), p.student2()))).isEmpty();
	}

	@Test
	void theSchoolShowcaseListsSchoolFeaturedWorkForTheSchoolsStudentsAndStaffNotGuardians() throws Exception {
		Pf p = pff("ft4");
		cap(p, "SCHOOL");
		UUID wide = approved(p, p.student1(), "for everybody", "SCHOOL");
		UUID classOnly = approved(p, p.student1(), "for the class", "CLASS");
		call(HttpMethod.PUT, featured(p, wide) + "?scope=SCHOOL", p.admin(), null, 200);
		call(HttpMethod.PUT, featured(p, classOnly) + "?scope=SCHOOL", p.admin(), null, 200);
		for (Persona member : List.of(p.student2(), p.otherStudent(), p.otherTeacher(), p.artTeacher(), p.admin(), p.student1())) {
			assertThat(ids(get(schoolShowcase(p), member))).as(member.name()).containsExactly(wide.toString());
		}
		for (Persona guardian : List.of(p.guardian1(), p.guardian2(), p.otherGuardian())) {
			assertThat(code(call(HttpMethod.GET, schoolShowcase(p), guardian, null, 403))).as(guardian.name()).isEqualTo("portfolio.access_denied");
		}
		assertThat(statusOf(HttpMethod.GET, schoolShowcase(p), p.studentB(), null)).isEqualTo(404);
		// the class showcase lists both (a school feature is also a class feature for the class's members)
		assertThat(ids(get(classShowcase(p), p.student2()))).containsExactlyInAnyOrder(wide.toString(), classOnly.toString());
		// the cap lowers the school showcase live
		cap(p, "CLASS");
		assertThat(ids(get(schoolShowcase(p), p.otherStudent()))).isEmpty();
		assertThat(ids(get(schoolShowcase(p), p.student2()))).isEmpty();
		cap(p, "SCHOOL");
		assertThat(ids(get(schoolShowcase(p), p.otherStudent()))).containsExactly(wide.toString());
	}

	@Test
	void theShowcaseWithholdsFilesWhoseConsentIsMissing() throws Exception {
		Pf p = pff("ft5");
		cap(p, "SCHOOL");
		grant(p.guardian1(), p.s1());
		UUID item = approvedPhoto(p, p.student1(), "photo", "SCHOOL");
		call(HttpMethod.PUT, featured(p, item) + "?scope=SCHOOL", p.admin(), null, 200);
		JsonNode shown = get(schoolShowcase(p), p.otherStudent()).get("items").get(0);
		assertThat(shown.get("media")).hasSize(1);
		withdraw(p.guardian1(), p.s1());
		JsonNode withheld = get(schoolShowcase(p), p.otherStudent()).get("items").get(0);
		assertThat(withheld.get("mediaWithheld").asBoolean()).isTrue();
		assertThat(withheld.get("media")).isEmpty();
	}

	@Test
	void featuredListsAreKeysetPaged() throws Exception {
		Pf p = pff("ft6");
		cap(p, "CLASS");
		List<UUID> ids = new java.util.ArrayList<>();
		for (int n = 0; n < 3; n++) {
			UUID id = approved(p, p.student1(), "work " + n, "CLASS");
			call(HttpMethod.PUT, featured(p, id), p.lead(), null, 200);
			ids.add(id);
		}
		JsonNode first = get(classShowcase(p) + "?limit=2", p.student2());
		assertThat(first.get("items")).hasSize(2);
		JsonNode second = get(classShowcase(p) + "?limit=2&cursor=" + first.get("nextCursor").asString(), p.student2());
		assertThat(ids(second)).containsExactly(ids.getFirst().toString());
		assertThat(statusOf(HttpMethod.GET, classShowcase(p) + "?cursor=garbage", p.student2(), null)).isEqualTo(400);
	}

}
