package com.nemaz.school.curriculum.api;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.ObjectiveRef;
import com.nemaz.school.curriculum.application.ContentEditor;
import com.nemaz.school.curriculum.application.CurriculumBrowser;
import com.nemaz.school.curriculum.application.CurriculumEditor;
import com.nemaz.school.curriculum.application.CurriculumModels.LevelView;
import com.nemaz.school.curriculum.application.CurriculumModels.PlatformVersionView;
import com.nemaz.school.curriculum.application.CurriculumModels.SubjectView;
import com.nemaz.school.curriculum.application.CurriculumModels.TopicView;
import com.nemaz.school.curriculum.application.EditorModels.CloneVersion;
import com.nemaz.school.curriculum.application.EditorModels.CreateLevel;
import com.nemaz.school.curriculum.application.EditorModels.CreateObjective;
import com.nemaz.school.curriculum.application.EditorModels.CreateSubject;
import com.nemaz.school.curriculum.application.EditorModels.CreateSystem;
import com.nemaz.school.curriculum.application.EditorModels.CreateTopic;
import com.nemaz.school.curriculum.application.EditorModels.CreateVersion;
import com.nemaz.school.curriculum.application.EditorModels.Created;
import com.nemaz.school.curriculum.application.EditorModels.ImportReport;
import com.nemaz.school.curriculum.application.EditorModels.ImportRun;
import com.nemaz.school.curriculum.application.EditorModels.RetireVersion;
import com.nemaz.school.curriculum.application.EditorModels.SystemDetail;
import com.nemaz.school.curriculum.application.EditorModels.UpdateLevel;
import com.nemaz.school.curriculum.application.EditorModels.UpdateObjective;
import com.nemaz.school.curriculum.application.EditorModels.UpdateSubject;
import com.nemaz.school.curriculum.application.EditorModels.UpdateSystem;
import com.nemaz.school.curriculum.application.EditorModels.UpdateTopic;
import com.nemaz.school.curriculum.application.EditorModels.UpdateVersion;
import com.nemaz.school.curriculum.application.VersionImport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The platform's curriculum editor and CSV import (M16b, {@code platform.curriculum.manage}: platform administrators). Education
 * systems and versions, the lifecycle of a version (DRAFT, ACTIVE, RETIRED), the content of a DRAFT version and the import of a
 * file into it. An ACTIVE or RETIRED version's content never changes (409 {@code curriculum.version_not_editable}); a new syllabus
 * is a clone. Platform reference data: it does not depend on a school's {@code curriculum} feature (a school sees nothing of it
 * until it has the feature on, adopts a version and maps its grades).
 */
@RestController
@Tag(name = "curriculum")
@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_CURRICULUM_MANAGE + "')")
public class CurriculumEditorController {

	private static final String BASE = "/api/v1/platform/curriculum";

	private final CurriculumEditor editor;

	private final ContentEditor content;

	private final VersionImport imports;

	private final CurriculumBrowser browser;

	CurriculumEditorController(CurriculumEditor editor, ContentEditor content, VersionImport imports, CurriculumBrowser browser) {
		this.editor = editor;
		this.content = content;
		this.imports = imports;
		this.browser = browser;
	}

	// ---- education systems -----------------------------------------------------------------------------------------

	@GetMapping(BASE + "/systems")
	@Operation(operationId = "listCurriculumEducationSystems", summary = "Every education system (active or not), newest first, with its country (absent: international) and its number of versions")
	public ResponseEntity<CursorPage<SystemDetail>> systems(@RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return noStore(this.editor.systems(cursor, limit));
	}

	@PostMapping(BASE + "/systems")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createCurriculumEducationSystem", summary = """
			Creates an education system (the code is unique; countryCode absent for an international one). \
			422 curriculum.country_unknown, 409 curriculum.system_code_taken""")
	public SystemDetail createSystem(@Valid @RequestBody CreateSystem request) {
		return this.editor.createSystem(request);
	}

	@PatchMapping(BASE + "/systems/{systemId}")
	@Operation(operationId = "updateCurriculumEducationSystem", summary = """
			Changes the name, the description or whether the system is active (an inactive one is offered to no school). \
			expectedVersion: 409 curriculum.version_conflict when the system changed meanwhile""")
	public SystemDetail updateSystem(@PathVariable UUID systemId, @Valid @RequestBody UpdateSystem request) {
		return this.editor.updateSystem(systemId, request);
	}

	// ---- versions --------------------------------------------------------------------------------------------------

	@GetMapping(BASE + "/versions/{versionId}")
	@Operation(operationId = "getPlatformCurriculumVersion", summary = "One version whatever its status, with source, owner, licence and the counts of its content")
	public ResponseEntity<PlatformVersionView> version(@PathVariable UUID versionId) {
		return noStore(this.browser.platformVersion(versionId));
	}

	@PostMapping(BASE + "/versions")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createCurriculumVersion", summary = """
			Creates an empty DRAFT version of an active education system (nothing is visible to a school until it is activated). \
			409 curriculum.version_label_taken, 422 curriculum.system_inactive|dates_invalid""")
	public PlatformVersionView createVersion(@Valid @RequestBody CreateVersion request) {
		return this.editor.createVersion(request);
	}

	@PostMapping(BASE + "/versions/{versionId}/clone")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "cloneCurriculumVersion", summary = """
			Creates a new DRAFT with a copy of every level, subject, topic and objective of this version (any status): how a syllabus \
			changes, because an ACTIVE version's content is immutable""")
	public PlatformVersionView cloneVersion(@PathVariable UUID versionId, @Valid @RequestBody CloneVersion request) {
		return this.editor.cloneVersion(versionId, request);
	}

	@PatchMapping(BASE + "/versions/{versionId}")
	@Operation(operationId = "updateCurriculumVersion", summary = """
			Changes a version's details. A DRAFT: everything. An ACTIVE version: only name, source, owner, licence and effectiveTo \
			(409 curriculum.version_not_editable for its label or start date). A RETIRED one: nothing. expectedVersion: 409 \
			curriculum.version_conflict""")
	public PlatformVersionView updateVersion(@PathVariable UUID versionId, @Valid @RequestBody UpdateVersion request) {
		return this.editor.updateVersion(versionId, request);
	}

	@PostMapping(BASE + "/versions/{versionId}/activate")
	@Operation(operationId = "activateCurriculumVersion", summary = """
			DRAFT to ACTIVE: schools may adopt it and tag against it from its effective-from date, and its content is fixed. \
			409 curriculum.version_not_draft, 422 curriculum.version_empty (it needs a level, a subject and an objective)""")
	public PlatformVersionView activate(@PathVariable UUID versionId) {
		return this.editor.activate(versionId);
	}

	@PostMapping(BASE + "/versions/{versionId}/retire")
	@Operation(operationId = "retireCurriculumVersion", summary = """
			ACTIVE to RETIRED: no new tags or adoptions; existing tags, evidence, mastery and adoptions keep their meaning. The \
			effective end is the given date, else today (UTC). 409 curriculum.version_not_active""")
	public PlatformVersionView retire(@PathVariable UUID versionId, @RequestBody(required = false) @Valid RetireVersion request) {
		return this.editor.retire(versionId, request);
	}

	@DeleteMapping(BASE + "/versions/{versionId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteCurriculumVersion", summary = "Deletes a DRAFT version with its content. An ACTIVE or RETIRED version is never deleted (409 curriculum.version_not_editable)")
	public void deleteVersion(@PathVariable UUID versionId) {
		this.editor.deleteVersion(versionId);
	}

	// ---- reading the content of any version ------------------------------------------------------------------------

	@GetMapping(BASE + "/versions/{versionId}/levels")
	@Operation(operationId = "listPlatformCurriculumLevels", summary = "The levels of a version whatever its status (at most 200)")
	public ResponseEntity<List<LevelView>> levels(@PathVariable UUID versionId) {
		this.browser.platformVersion(versionId);
		return noStore(this.browser.levels(versionId));
	}

	@GetMapping(BASE + "/versions/{versionId}/subjects")
	@Operation(operationId = "listPlatformCurriculumSubjects", summary = "The subjects of a version whatever its status (at most 200)")
	public ResponseEntity<List<SubjectView>> subjects(@PathVariable UUID versionId) {
		this.browser.platformVersion(versionId);
		return noStore(this.browser.subjects(versionId));
	}

	@GetMapping(BASE + "/versions/{versionId}/topics")
	@Operation(operationId = "listPlatformCurriculumTopics", summary = "Topics of a version whatever its status, in teaching order, a page at a time (parentTopicId, subjectId, levelId narrow it)")
	public ResponseEntity<CursorPage<TopicView>> topics(@PathVariable UUID versionId, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID levelId, @RequestParam(required = false) UUID parentTopicId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		this.browser.platformVersion(versionId);
		return noStore(this.browser.topics(versionId, subjectId, levelId, parentTopicId, cursor, limit));
	}

	@GetMapping(BASE + "/versions/{versionId}/objectives")
	@Operation(operationId = "listPlatformCurriculumObjectives", summary = "The objectives directly under one topic of a version whatever its status, a page at a time")
	public ResponseEntity<CursorPage<ObjectiveRef>> objectives(@PathVariable UUID versionId, @RequestParam UUID topicId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		this.browser.platformVersion(versionId);
		return noStore(this.browser.objectivesOf(versionId, topicId, cursor, limit));
	}

	// ---- editing the content of a DRAFT ----------------------------------------------------------------------------

	@PostMapping(BASE + "/versions/{versionId}/levels")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createCurriculumLevel", summary = "Adds a level to a DRAFT version. 409 curriculum.version_not_editable|code_taken")
	public Created createLevel(@PathVariable UUID versionId, @Valid @RequestBody CreateLevel request) {
		return new Created(this.content.createLevel(versionId, request));
	}

	@PatchMapping(BASE + "/levels/{levelId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "updateCurriculumLevel", summary = "Changes a level of a DRAFT version (not its code)")
	public void updateLevel(@PathVariable UUID levelId, @Valid @RequestBody UpdateLevel request) {
		this.content.updateLevel(levelId, request);
	}

	@DeleteMapping(BASE + "/levels/{levelId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteCurriculumLevel", summary = "Deletes a level of a DRAFT version that no topic uses (409 curriculum.in_use)")
	public void deleteLevel(@PathVariable UUID levelId) {
		this.content.deleteLevel(levelId);
	}

	@PostMapping(BASE + "/versions/{versionId}/subjects")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createCurriculumSubject", summary = "Adds a subject to a DRAFT version")
	public Created createSubject(@PathVariable UUID versionId, @Valid @RequestBody CreateSubject request) {
		return new Created(this.content.createSubject(versionId, request));
	}

	@PatchMapping(BASE + "/subjects/{subjectId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "updateCurriculumSubject", summary = "Changes the name of a subject of a DRAFT version")
	public void updateSubject(@PathVariable UUID subjectId, @Valid @RequestBody UpdateSubject request) {
		this.content.updateSubject(subjectId, request);
	}

	@DeleteMapping(BASE + "/subjects/{subjectId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteCurriculumSubject", summary = "Deletes a subject of a DRAFT version that no topic uses (409 curriculum.in_use)")
	public void deleteSubject(@PathVariable UUID subjectId) {
		this.content.deleteSubject(subjectId);
	}

	@PostMapping(BASE + "/versions/{versionId}/topics")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createCurriculumTopic", summary = "Adds a topic (a subject at a level, optionally under a parent topic of the same subject and level, at most 8 deep) to a DRAFT version")
	public Created createTopic(@PathVariable UUID versionId, @Valid @RequestBody CreateTopic request) {
		return new Created(this.content.createTopic(versionId, request));
	}

	@PatchMapping(BASE + "/topics/{topicId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "updateCurriculumTopic", summary = "Changes the code, title or position of a topic of a DRAFT version")
	public void updateTopic(@PathVariable UUID topicId, @Valid @RequestBody UpdateTopic request) {
		this.content.updateTopic(topicId, request);
	}

	@DeleteMapping(BASE + "/topics/{topicId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteCurriculumTopic", summary = "Deletes a topic of a DRAFT version that has no sub-topics and no objectives (409 curriculum.in_use)")
	public void deleteTopic(@PathVariable UUID topicId) {
		this.content.deleteTopic(topicId);
	}

	@PostMapping(BASE + "/versions/{versionId}/objectives")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createCurriculumObjective", summary = "Adds a learning objective under a topic of a DRAFT version")
	public Created createObjective(@PathVariable UUID versionId, @Valid @RequestBody CreateObjective request) {
		return new Created(this.content.createObjective(versionId, request));
	}

	@PatchMapping(BASE + "/objectives/{objectiveId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "updateCurriculumObjective", summary = "Changes a learning objective of a DRAFT version (not its topic)")
	public void updateObjective(@PathVariable UUID objectiveId, @Valid @RequestBody UpdateObjective request) {
		this.content.updateObjective(objectiveId, request);
	}

	@DeleteMapping(BASE + "/objectives/{objectiveId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteCurriculumObjective", summary = "Deletes a learning objective of a DRAFT version")
	public void deleteObjective(@PathVariable UUID objectiveId) {
		this.content.deleteObjective(objectiveId);
	}

	// ---- CSV import ------------------------------------------------------------------------------------------------

	@PostMapping(value = BASE + "/versions/{versionId}/import", consumes = { "text/csv", "text/plain" })
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
			content = @Content(mediaType = "text/csv", schema = @Schema(type = "string")))
	@Operation(operationId = "importCurriculumVersion", summary = """
			Imports a CSV file (UTF-8, at most 10 MB, columns type, code, parent_code, subject_code, level_code, sequence, \
			label_<language>, objective_type, standard_reference, age_min, age_max; type is LEVEL, SUBJECT, TOPIC or OBJECTIVE) into a \
			DRAFT version. dryRun=true (the default) only reports what a commit would create, update and leave alone; dryRun=false \
			writes everything in one transaction when not one row has a problem (committed tells). Importing the same file again \
			changes nothing; rows absent from the file are never deleted. Row problems are codes with a message in the reader's \
			language. 409 curriculum.version_not_editable (not a DRAFT), 400 curriculum.import_empty|import_too_large""")
	public ResponseEntity<ImportReport> importFile(@PathVariable UUID versionId, @RequestParam(defaultValue = "true") boolean dryRun,
			HttpServletRequest request) throws IOException {
		long declared = request.getContentLengthLong();
		if (declared > VersionImport.MAX_BYTES) {
			throw ApiException.badRequest("curriculum.import_too_large", VersionImport.MAX_BYTES / (1024 * 1024));
		}
		byte[] bytes = request.getInputStream().readNBytes(VersionImport.MAX_BYTES + 1);
		return noStore(this.imports.run(versionId, bytes, dryRun));
	}

	@GetMapping(BASE + "/versions/{versionId}/imports")
	@Operation(operationId = "listCurriculumImportRuns", summary = "The committed imports of a version, newest first: when, by whom, the file's SHA-256 and the counts (never the file)")
	public ResponseEntity<List<ImportRun>> importRuns(@PathVariable UUID versionId) {
		return noStore(this.imports.runs(versionId));
	}

	private static <T> ResponseEntity<T> noStore(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).body(body);
	}

}
