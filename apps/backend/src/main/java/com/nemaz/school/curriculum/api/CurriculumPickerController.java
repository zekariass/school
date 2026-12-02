package com.nemaz.school.curriculum.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.ObjectiveRef;
import com.nemaz.school.curriculum.application.CurriculumAccess;
import com.nemaz.school.curriculum.application.CurriculumBrowser;
import com.nemaz.school.curriculum.application.CurriculumModels.Capabilities;
import com.nemaz.school.curriculum.application.CurriculumModels.LevelView;
import com.nemaz.school.curriculum.application.CurriculumModels.SubjectView;
import com.nemaz.school.curriculum.application.CurriculumModels.TopicView;
import com.nemaz.school.curriculum.application.CurriculumModels.VersionView;
import com.nemaz.school.curriculum.application.CurriculumSchools.SchoolInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The objective picker (M16a): browse a curriculum version of a school (levels, subjects, topics, objectives) and search its
 * objectives. Read-only. For the staff of a school that has the {@code curriculum} feature on (and holders of
 * {@code school.curriculum.manage}); 404 for somebody who cannot see the school, 403 while the feature is off or for a member
 * who is not staff. Tagging itself is not an endpoint here: the module that owns the object calls the
 * {@code curriculum.CurriculumTagging} port from its own endpoint.
 */
@RestController
@Tag(name = "curriculum")
public class CurriculumPickerController {

	private static final String BASE = "/api/v1/schools/{schoolId}/curriculum";

	private final CurriculumAccess access;

	private final CurriculumBrowser browser;

	CurriculumPickerController(CurriculumAccess access, CurriculumBrowser browser) {
		this.access = access;
		this.browser = browser;
	}

	@GetMapping(BASE + "/capabilities")
	@Operation(operationId = "getCurriculumCapabilities", summary = """
			What the signed-in person may do with the curriculum of this school: enabled is false while the school has the feature \
			off. 404 for somebody who cannot see the school""")
	public ResponseEntity<Capabilities> capabilities(@PathVariable UUID schoolId) {
		return noStore(this.access.capabilities(CurrentUser.require(), schoolId));
	}

	@GetMapping(BASE + "/versions")
	@Operation(operationId = "listCurriculumVersions", summary = """
			The curriculum versions this school may browse, newest first: ACTIVE ones, plus RETIRED ones with includeRetired=true. \
			A version is available when it belongs to the school's education system, or (when the school has none) to an \
			international system or one of its country; effectiveToday tells which accept new tags. School staff and \
			school.curriculum.manage holders of a school with the feature on; 404 unseen school, 403 feature off or not staff""")
	public ResponseEntity<List<VersionView>> versions(@PathVariable UUID schoolId,
			@RequestParam(defaultValue = "false") boolean includeRetired) {
		SchoolInfo school = this.access.requireBrowse(CurrentUser.require(), schoolId);
		return noStore(this.browser.versions(school, includeRetired));
	}

	@GetMapping(BASE + "/versions/{versionId}/levels")
	@Operation(operationId = "listCurriculumLevels", summary = """
			The academic levels (national grades) of a version in teaching order (at most 200). 404 curriculum.version_not_found \
			for a version the school may not browse""")
	public ResponseEntity<List<LevelView>> levels(@PathVariable UUID schoolId, @PathVariable UUID versionId) {
		SchoolInfo school = this.access.requireBrowse(CurrentUser.require(), schoolId);
		this.browser.requireVersion(school, versionId);
		return noStore(this.browser.levels(versionId));
	}

	@GetMapping(BASE + "/versions/{versionId}/subjects")
	@Operation(operationId = "listCurriculumSubjects", summary = "The subjects of a version (at most 200). 404 curriculum.version_not_found")
	public ResponseEntity<List<SubjectView>> subjects(@PathVariable UUID schoolId, @PathVariable UUID versionId) {
		SchoolInfo school = this.access.requireBrowse(CurrentUser.require(), schoolId);
		this.browser.requireVersion(school, versionId);
		return noStore(this.browser.subjects(versionId));
	}

	@GetMapping(BASE + "/versions/{versionId}/topics")
	@Operation(operationId = "listCurriculumTopics", summary = """
			Topics of a version in teaching order, a page at a time. Without parentTopicId the top-level topics, with it the \
			children of that topic; subjectId and levelId narrow it. hasChildren and objectiveCount let a tree picker decide what \
			to open next""")
	public ResponseEntity<CursorPage<TopicView>> topics(@PathVariable UUID schoolId, @PathVariable UUID versionId,
			@RequestParam(required = false) UUID subjectId, @RequestParam(required = false) UUID levelId,
			@RequestParam(required = false) UUID parentTopicId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		SchoolInfo school = this.access.requireBrowse(CurrentUser.require(), schoolId);
		this.browser.requireVersion(school, versionId);
		return noStore(this.browser.topics(versionId, subjectId, levelId, parentTopicId, cursor, limit));
	}

	@GetMapping(BASE + "/versions/{versionId}/objectives")
	@Operation(operationId = "listCurriculumObjectives", summary = """
			The learning objectives directly under one topic, in teaching order, a page at a time""")
	public ResponseEntity<CursorPage<ObjectiveRef>> objectives(@PathVariable UUID schoolId, @PathVariable UUID versionId,
			@RequestParam UUID topicId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		SchoolInfo school = this.access.requireBrowse(CurrentUser.require(), schoolId);
		this.browser.requireVersion(school, versionId);
		return noStore(this.browser.objectivesOf(versionId, topicId, cursor, limit));
	}

	@GetMapping(BASE + "/objectives/search")
	@Operation(operationId = "searchCurriculumObjectives", summary = """
			Search objectives by text (2 to 100 characters, matched against the code, the standard reference and every language of \
			the description) in the versions that are in force today, so every hit can be used for a tag. Optional versionId, \
			subjectId and levelId narrow it. 422 curriculum.search_invalid for a query that is too short or too long""")
	public ResponseEntity<CursorPage<ObjectiveRef>> search(@PathVariable UUID schoolId, @RequestParam String q,
			@RequestParam(required = false) UUID versionId, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID levelId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		SchoolInfo school = this.access.requireBrowse(CurrentUser.require(), schoolId);
		return noStore(this.browser.search(school, q, versionId, subjectId, levelId, cursor, limit));
	}

	private static <T> ResponseEntity<T> noStore(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).body(body);
	}

}
