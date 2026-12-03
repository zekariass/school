package com.nemaz.school.portfolio;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rule book P4.9: the class and school work of a student who is no longer enrolled is hidden from classmates, other students and
 * non-reviewing staff by default, and no gallery or showcase lists it to anybody; {@code portfolio.showcase.include_withdrawn} is the
 * school's own switch to keep it.
 */
@IntegrationTest
class PortfolioWithdrawnStudentTest extends PortfolioFullTestSupport {

	private static final String INCLUDE = "portfolio.showcase.include_withdrawn";

	/** An approved CLASS photo and an approved SCHOOL photo of student 1, each featured at its level. */
	private record Work(Pf p, UUID classItem, UUID schoolItem, UUID classMedia, UUID schoolMedia) {

		List<String> both() {
			return List.of(this.classItem.toString(), this.schoolItem.toString());
		}

	}

	private Work work(String label) throws Exception {
		Pf p = pff(label);
		cap(p, "SCHOOL");
		grant(p.guardian1(), p.s1());
		UUID classItem = approvedPhoto(p, p.student1(), "class work", "CLASS");
		UUID schoolItem = approvedPhoto(p, p.student1(), "school work", "SCHOOL");
		call(HttpMethod.PUT, p.item(classItem) + "/featured", p.lead(), null, 200);
		call(HttpMethod.PUT, p.item(schoolItem) + "/featured?scope=SCHOOL", p.admin(), null, 200);
		return new Work(p, classItem, schoolItem, mediaOf(get(p.item(classItem), p.lead())), mediaOf(get(p.item(schoolItem), p.lead())));
	}

	private void withdrawStudent1(Pf p) throws Exception {
		call(HttpMethod.POST, p.api() + "/students/" + p.s1() + "/withdraw", p.admin(), body("reason", "moved away"), 200);
	}

	private List<Persona> schoolAudience(Pf p) {
		// no reviewer of the (subject-less) items among them: classmates, a student of another class, and staff who only see
		return List.of(p.student2(), p.student3(), p.otherStudent(), p.otherTeacher(), p.artTeacher(), p.assistant());
	}

	private List<Persona> reviewers(Pf p) {
		return List.of(p.lead(), p.co(), p.admin());
	}

	private List<String> schoolGallery(Pf p, Persona who) throws Exception {
		return ids(get(p.api() + "/portfolio/gallery", who));
	}

	private List<String> schoolShowcase(Pf p, Persona who) throws Exception {
		return ids(get(p.api() + "/portfolio/featured", who));
	}

	private List<String> classGallery(Pf p, Persona who) throws Exception {
		return ids(get(p.classApi() + "/portfolio/gallery", who));
	}

	private List<String> classShowcase(Pf p, Persona who) throws Exception {
		return ids(get(p.classApi() + "/portfolio/featured", who));
	}

	private int itemStatus(Pf p, UUID item, Persona who) throws Exception {
		return statusOf(HttpMethod.GET, p.item(item), who, null);
	}

	@Test
	void aWithdrawnStudentsWorkIsHiddenFromOtherStudentsAndStaffByDefault() throws Exception {
		Work w = work("wd1");
		Pf p = w.p();
		for (Persona who : schoolAudience(p)) {
			assertThat(itemStatus(p, w.schoolItem(), who)).as("before: " + who.name()).isEqualTo(200);
			assertThat(schoolGallery(p, who)).as("before: " + who.name()).containsExactly(w.schoolItem().toString());
			assertThat(schoolShowcase(p, who)).as("before: " + who.name()).containsExactly(w.schoolItem().toString());
			assertThat(mediaUrlStatus(who, w.schoolMedia())).as("before: " + who.name()).isEqualTo(200);
		}
		withdrawStudent1(p);
		for (Persona who : schoolAudience(p)) {
			for (UUID item : List.of(w.classItem(), w.schoolItem())) {
				assertThat(code(call(HttpMethod.GET, p.item(item), who, null, 404))).as(who.name()).isEqualTo("portfolio.item_not_found");
			}
			assertThat(schoolGallery(p, who)).as(who.name()).isEmpty();
			assertThat(schoolShowcase(p, who)).as(who.name()).isEmpty();
			assertThat(mediaUrlStatus(who, w.schoolMedia())).as(who.name()).isEqualTo(404);
			assertThat(mediaUrlStatus(who, w.classMedia())).as(who.name()).isEqualTo(404);
		}
		for (Persona classmate : List.of(p.student2(), p.artTeacher())) {
			assertThat(classGallery(p, classmate)).as(classmate.name()).isEmpty();
			assertThat(classShowcase(p, classmate)).as(classmate.name()).isEmpty();
		}
		// nor does it come back to the family or to another school
		for (Persona who : List.of(p.guardian1(), p.guardian2(), p.studentB(), p.adminB())) {
			assertThat(itemStatus(p, w.schoolItem(), who)).as(who.name()).isIn(403, 404);
			assertThat(mediaUrlStatus(who, w.schoolMedia())).as(who.name()).isEqualTo(404);
		}
	}

	@Test
	void reviewersKeepTheirAccessButNoGalleryOrShowcaseListsTheWorkToThem() throws Exception {
		Work w = work("wd2");
		Pf p = w.p();
		withdrawStudent1(p);
		for (Persona reviewer : reviewers(p)) {
			for (UUID item : List.of(w.classItem(), w.schoolItem())) {
				assertThat(itemStatus(p, item, reviewer)).as(reviewer.name()).isEqualTo(200);
			}
			assertThat(mediaUrlStatus(reviewer, w.classMedia())).as(reviewer.name()).isEqualTo(200);
			assertThat(mediaUrlStatus(reviewer, w.schoolMedia())).as(reviewer.name()).isEqualTo(200);
			assertThat(schoolGallery(p, reviewer)).as(reviewer.name()).isEmpty();
			assertThat(schoolShowcase(p, reviewer)).as(reviewer.name()).isEmpty();
			assertThat(classGallery(p, reviewer)).as(reviewer.name()).isEmpty();
			assertThat(classShowcase(p, reviewer)).as(reviewer.name()).isEmpty();
		}
		// the school's reviewers still open the student's portfolio, and may archive what is there
		assertThat(ids(get(p.api() + "/students/" + p.s1() + "/portfolio", p.admin()))).containsExactlyInAnyOrderElementsOf(w.both());
		post(p.item(w.schoolItem()) + "/archive", p.lead(), body(), 200);
	}

	@Test
	void theSchoolMayKeepTheWorkAndSwitchingItOffHidesItAtOnce() throws Exception {
		Work w = work("wd3");
		Pf p = w.p();
		withdrawStudent1(p);
		setting(p.schoolId(), INCLUDE, true);
		for (Persona who : schoolAudience(p)) {
			assertThat(itemStatus(p, w.schoolItem(), who)).as(who.name()).isEqualTo(200);
			assertThat(schoolGallery(p, who)).as(who.name()).containsExactly(w.schoolItem().toString());
			assertThat(schoolShowcase(p, who)).as(who.name()).containsExactly(w.schoolItem().toString());
			assertThat(mediaUrlStatus(who, w.schoolMedia())).as(who.name()).isEqualTo(200);
		}
		// the class audience is unchanged: leaving the school ended the class membership, so classmates do not get the class work back
		assertThat(itemStatus(p, w.classItem(), p.student2())).isEqualTo(404);
		assertThat(mediaUrlStatus(p.student2(), w.classMedia())).isEqualTo(404);
		assertThat(classGallery(p, p.student2())).containsExactly(w.schoolItem().toString());
		// the families of other children and other schools gain nothing
		assertThat(itemStatus(p, w.schoolItem(), p.guardian2())).isIn(403, 404);
		assertThat(itemStatus(p, w.schoolItem(), p.studentB())).isEqualTo(404);
		setting(p.schoolId(), INCLUDE, false);
		assertThat(itemStatus(p, w.schoolItem(), p.otherStudent())).isEqualTo(404);
		assertThat(schoolGallery(p, p.otherStudent())).isEmpty();
		assertThat(schoolShowcase(p, p.otherStudent())).isEmpty();
	}

	@Test
	void keepingTheWorkNeverLiftsTheMediaConsentGate() throws Exception {
		Work w = work("wd8");
		Pf p = w.p();
		withdraw(p.guardian1(), p.s1());
		withdrawStudent1(p);
		setting(p.schoolId(), INCLUDE, true);
		assertThat(get(p.item(w.schoolItem()), p.otherStudent()).get("mediaWithheld").asBoolean()).isTrue();
		assertThat(mediaUrlStatus(p.otherStudent(), w.schoolMedia())).isEqualTo(404);
	}

	@Test
	void everyStatusOtherThanActiveCountsAsNoLongerEnrolledForTheClassToo() throws Exception {
		Work w = work("wd4");
		Pf p = w.p();
		// the class membership is deliberately left ACTIVE: the enrollment alone must decide
		for (String status : List.of("SUSPENDED", "TRANSFERRED", "GRADUATED", "WITHDRAWN", "PENDING")) {
			this.jdbc.update("update school_students set status = ? where school_id = ? and student_id = ?", status, p.schoolId(), p.s1());
			for (Persona who : List.of(p.student2(), p.artTeacher())) {
				assertThat(itemStatus(p, w.classItem(), who)).as(status + " " + who.name()).isEqualTo(404);
				assertThat(itemStatus(p, w.schoolItem(), who)).as(status + " " + who.name()).isEqualTo(404);
				assertThat(classGallery(p, who)).as(status).isEmpty();
				assertThat(classShowcase(p, who)).as(status).isEmpty();
				assertThat(schoolGallery(p, who)).as(status).isEmpty();
				assertThat(schoolShowcase(p, who)).as(status).isEmpty();
				assertThat(mediaUrlStatus(who, w.classMedia())).as(status).isEqualTo(404);
			}
		}
		setting(p.schoolId(), INCLUDE, true);
		assertThat(itemStatus(p, w.classItem(), p.student2())).isEqualTo(200);
		assertThat(classGallery(p, p.student2())).containsExactlyInAnyOrderElementsOf(w.both());
		assertThat(classShowcase(p, p.student2())).containsExactlyInAnyOrderElementsOf(w.both());
		setting(p.schoolId(), INCLUDE, false);
		this.jdbc.update("update school_students set status = 'ACTIVE' where school_id = ? and student_id = ?", p.schoolId(), p.s1());
		assertThat(classGallery(p, p.student2())).containsExactlyInAnyOrderElementsOf(w.both());
		assertThat(schoolGallery(p, p.otherStudent())).containsExactly(w.schoolItem().toString());
	}

	@Test
	void aReinstatedStudentsWorkIsShownAgain() throws Exception {
		Work w = work("wd5");
		Pf p = w.p();
		call(HttpMethod.POST, p.api() + "/students/" + p.s1() + "/mark-transferred", p.admin(), body(), 200);
		assertThat(schoolGallery(p, p.otherStudent())).isEmpty();
		assertThat(itemStatus(p, w.schoolItem(), p.otherStudent())).isEqualTo(404);
		call(HttpMethod.POST, p.api() + "/students/" + p.s1() + "/reinstate", p.admin(), null, 200);
		assertThat(schoolGallery(p, p.otherStudent())).containsExactly(w.schoolItem().toString());
		assertThat(schoolShowcase(p, p.otherStudent())).containsExactly(w.schoolItem().toString());
	}

	@Test
	void leavingOnlyTheClassDoesNotCountAsLeavingTheSchool() throws Exception {
		Work w = work("wd6");
		Pf p = w.p();
		this.jdbc.update("update class_students set status = 'FORMER', left_at = now(), left_reason = 'TRANSFERRED_CLASS' where student_id = ? and class_id = ?",
				p.s1(), p.classId());
		assertThat(schoolGallery(p, p.otherStudent())).containsExactly(w.schoolItem().toString());
		assertThat(schoolShowcase(p, p.otherStudent())).containsExactly(w.schoolItem().toString());
		assertThat(itemStatus(p, w.classItem(), p.student2())).as("as before: the class audience needs the membership").isEqualTo(404);
	}

	@Test
	void theSwitchIsPerSchoolAndOnlyTheSchoolsSettingsManagersTurnIt() throws Exception {
		Work w = work("wd7");
		Pf p = w.p();
		withdrawStudent1(p);
		Object change = body("key", INCLUDE, "scope", body("type", "SCHOOL", "schoolId", p.schoolId()), "value", true);
		for (Persona who : List.of(p.lead(), p.student2(), p.guardian2(), p.adminB())) {
			assertThat(statusOf(HttpMethod.PUT, "/api/v1/platform/settings", who, change)).as(who.name()).isIn(403, 404);
		}
		setting(p.schoolB(), INCLUDE, true);
		assertThat(schoolGallery(p, p.otherStudent())).isEmpty();
		call(HttpMethod.PUT, "/api/v1/platform/settings", p.admin(), change, 200);
		assertThat(schoolGallery(p, p.otherStudent())).containsExactly(w.schoolItem().toString());
	}

}
