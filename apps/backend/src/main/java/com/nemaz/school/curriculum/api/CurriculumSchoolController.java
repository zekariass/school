package com.nemaz.school.curriculum.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.application.Adoptions;
import com.nemaz.school.curriculum.application.CurriculumAccess;
import com.nemaz.school.curriculum.application.CurriculumSchools.SchoolInfo;
import com.nemaz.school.curriculum.application.Mastery;
import com.nemaz.school.curriculum.application.SchoolModels.AdoptRequest;
import com.nemaz.school.curriculum.application.SchoolModels.AdoptionView;
import com.nemaz.school.curriculum.application.SchoolModels.EndAdoptionRequest;
import com.nemaz.school.curriculum.application.SchoolModels.EvidenceView;
import com.nemaz.school.curriculum.application.SchoolModels.Mappings;
import com.nemaz.school.curriculum.application.SchoolModels.MasteryView;
import com.nemaz.school.curriculum.application.SchoolModels.ProgressAvailability;
import com.nemaz.school.curriculum.application.SchoolModels.RecordMastery;
import com.nemaz.school.curriculum.application.SchoolModels.SetGradeLevel;
import com.nemaz.school.curriculum.application.SchoolModels.SetSubject;
import com.nemaz.school.curriculum.application.SchoolModels.SetSystemRequest;
import com.nemaz.school.curriculum.application.SchoolModels.SystemChoice;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A school's curriculum choices and its students' mastery (M16b). Adoption and mapping are for {@code school.curriculum.manage}
 * (404 for somebody who cannot see the school, 403 while the school has the {@code curriculum} feature off); reading them is for
 * the school's staff like the picker. <b>Mastery</b> is written only by a teacher of the student for that subject and read only by
 * the student, their teachers and their guardians (404 for everybody else, classmates included): see
 * {@link Mastery}.
 */
@RestController
@Tag(name = "curriculum")
public class CurriculumSchoolController {

	private static final String BASE = "/api/v1/schools/{schoolId}/curriculum";

	private final CurriculumAccess access;

	private final Adoptions adoptions;

	private final Mastery mastery;

	CurriculumSchoolController(CurriculumAccess access, Adoptions adoptions, Mastery mastery) {
		this.access = access;
		this.adoptions = adoptions;
		this.mastery = mastery;
	}

	// ---- adoption --------------------------------------------------------------------------------------------------

	@GetMapping(BASE + "/adoptions")
	@Operation(operationId = "listCurriculumAdoptions", summary = "The curriculum versions this school follows or followed, newest first (at most 200). School staff of a school with the feature on")
	public ResponseEntity<List<AdoptionView>> adoptions(@PathVariable UUID schoolId) {
		SchoolInfo school = this.access.requireBrowse(CurrentUser.require(), schoolId);
		return noStore(this.adoptions.list(school));
	}

	@PostMapping(BASE + "/adoptions")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "adoptCurriculumVersion", summary = """
			The school adopts an ACTIVE version of an education system available to it (from adoptedFrom, default today in the school's \
			zone). 404 curriculum.version_not_found for a draft, a retired version or a system the school may not use, 409 \
			curriculum.adoption_overlaps. school.curriculum.manage""")
	public AdoptionView adopt(@PathVariable UUID schoolId, @Valid @RequestBody AdoptRequest request) {
		CurrentUser user = CurrentUser.require();
		return this.adoptions.adopt(user, this.access.requireManage(user, schoolId), request);
	}

	@PostMapping(BASE + "/adoptions/{adoptionId}/end")
	@Operation(operationId = "endCurriculumAdoption", summary = """
			The school stops following the version after adoptedTo (default today in the school's zone). The row stays as history; \
			grades and subjects already mapped keep their mapping. 409 curriculum.adoption_ended. school.curriculum.manage""")
	public AdoptionView end(@PathVariable UUID schoolId, @PathVariable UUID adoptionId,
			@RequestBody(required = false) @Valid EndAdoptionRequest request) {
		CurrentUser user = CurrentUser.require();
		return this.adoptions.end(user, this.access.requireManage(user, schoolId), adoptionId, request);
	}

	@GetMapping(BASE + "/education-systems")
	@Operation(operationId = "listSchoolCurriculumEducationSystems", summary = "The education systems this school may choose from (active ones that are international or of its country), with the chosen one marked. School staff")
	public ResponseEntity<List<SystemChoice>> systems(@PathVariable UUID schoolId) {
		SchoolInfo school = this.access.requireBrowse(CurrentUser.require(), schoolId);
		return noStore(this.adoptions.systems(school));
	}

	@PutMapping(BASE + "/education-system")
	@Operation(operationId = "setSchoolCurriculumEducationSystem", summary = """
			Chooses the education system the school follows (absent: none, so the international systems and those of its country are \
			offered). 404 curriculum.system_not_found for a system the school may not use. school.curriculum.manage""")
	public List<SystemChoice> setSystem(@PathVariable UUID schoolId, @Valid @RequestBody SetSystemRequest request) {
		CurrentUser user = CurrentUser.require();
		return this.adoptions.setSystem(this.access.requireManage(user, schoolId), request.educationSystemId());
	}

	// ---- mapping ---------------------------------------------------------------------------------------------------

	@GetMapping(BASE + "/mappings")
	@Operation(operationId = "getCurriculumMappings", summary = "The school's grades and subjects with the curriculum level and subject each is mapped to. School staff")
	public ResponseEntity<Mappings> mappings(@PathVariable UUID schoolId) {
		SchoolInfo school = this.access.requireBrowse(CurrentUser.require(), schoolId);
		return noStore(this.adoptions.mappings(school));
	}

	@PutMapping(BASE + "/mappings/grade-levels/{gradeLevelId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "mapGradeLevelToCurriculum", summary = """
			Maps a grade of the school to a level of a version the school follows today (absent: removes the mapping). 404 \
			curriculum.mapping_target_not_found, 422 curriculum.version_not_adopted. school.curriculum.manage""")
	public void mapGradeLevel(@PathVariable UUID schoolId, @PathVariable UUID gradeLevelId, @Valid @RequestBody SetGradeLevel request) {
		CurrentUser user = CurrentUser.require();
		this.adoptions.mapGradeLevel(this.access.requireManage(user, schoolId), gradeLevelId, request.academicLevelId());
	}

	@PutMapping(BASE + "/mappings/subjects/{subjectId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "mapSubjectToCurriculum", summary = """
			Maps a subject of the school to a subject of a version the school follows today (absent: removes the mapping). Teachers \
			can record mastery only for subjects that are mapped. 404 curriculum.mapping_target_not_found, 422 \
			curriculum.version_not_adopted. school.curriculum.manage""")
	public void mapSubject(@PathVariable UUID schoolId, @PathVariable UUID subjectId, @Valid @RequestBody SetSubject request) {
		CurrentUser user = CurrentUser.require();
		this.adoptions.mapSubject(this.access.requireManage(user, schoolId), subjectId, request.curriculumSubjectId());
	}

	// ---- mastery and evidence --------------------------------------------------------------------------------------

	@PostMapping(BASE + "/mastery")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "recordCurriculumMastery", summary = """
			A teacher records where a student stands on an objective (spec 127: only a teacher decides mastery, never automatic; \
			evidence is not mastery). Only an ACTIVE LEAD, CO_TEACHER or SUBJECT_TEACHER (of that subject) of an active class the \
			student is in, for a school subject mapped to the objective's subject. 403 curriculum.mastery_denied for everybody else \
			(administrators, assistants, other teachers, students, guardians), 422 curriculum.subject_not_mapped|objective_unavailable""")
	public MasteryView record(@PathVariable UUID schoolId, @Valid @RequestBody RecordMastery request) {
		CurrentUser user = CurrentUser.require();
		return this.mastery.record(user, this.access.requireBrowse(user, schoolId), request);
	}

	@GetMapping(BASE + "/students/{studentId}/progress-availability")
	@Operation(operationId = "getStudentCurriculumProgressAvailability", summary = """
			Whether this school shows curriculum progress for the child: progressAvailable is true while the school has the \
			curriculum feature on. For the child's guardians only (an ACTIVE, unrestricted link with view_academics, read per \
			request); 404 curriculum.student_not_found for everybody else, the same as for an unknown student. Says nothing about \
			the child's levels""")
	public ResponseEntity<ProgressAvailability> progressAvailability(@PathVariable UUID schoolId, @PathVariable UUID studentId) {
		return noStore(this.mastery.progressAvailability(CurrentUser.require(), schoolId, studentId));
	}

	@GetMapping(BASE + "/students/{studentId}/mastery")
	@Operation(operationId = "getStudentCurriculumMastery", summary = """
			The student's current level on each objective (the newest decision), a page at a time; subjectId narrows it. The student, \
			their teachers and their guardians (an active, unrestricted link with view_academics) only: 404 \
			curriculum.student_not_found for everybody else, classmates and administrators included. The teacher's basis note and who \
			decided are given to staff only""")
	public ResponseEntity<CursorPage<MasteryView>> studentMastery(@PathVariable UUID schoolId, @PathVariable UUID studentId,
			@RequestParam(required = false) UUID subjectId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return noStore(this.mastery.read(CurrentUser.require(), schoolId, studentId, subjectId, cursor, limit));
	}

	@GetMapping(BASE + "/students/{studentId}/evidence")
	@Operation(operationId = "getStudentCurriculumEvidence", summary = """
			The results, quiz attempts and portfolio items that touched an objective for this student, newest first; subjectId narrows \
			it. Evidence is not mastery. Same readers as the mastery: the student, their teachers and their guardians; 404 \
			curriculum.student_not_found for everybody else""")
	public ResponseEntity<CursorPage<EvidenceView>> studentEvidence(@PathVariable UUID schoolId, @PathVariable UUID studentId,
			@RequestParam(required = false) UUID subjectId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return noStore(this.mastery.evidence(CurrentUser.require(), schoolId, studentId, subjectId, cursor, limit));
	}

	private static <T> ResponseEntity<T> noStore(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).body(body);
	}

}
