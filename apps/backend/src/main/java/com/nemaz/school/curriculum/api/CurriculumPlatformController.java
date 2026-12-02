package com.nemaz.school.curriculum.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.curriculum.application.CurriculumBrowser;
import com.nemaz.school.curriculum.application.CurriculumModels.PlatformVersionView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The platform's own read of the curriculum catalogue (M16a). The editor, the import and adoption are M16b. */
@RestController
@Tag(name = "curriculum")
public class CurriculumPlatformController {

	private final CurriculumBrowser browser;

	CurriculumPlatformController(CurriculumBrowser browser) {
		this.browser = browser;
	}

	@GetMapping("/api/v1/platform/curriculum/versions")
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_CURRICULUM_MANAGE + "')")
	@Operation(operationId = "listPlatformCurriculumVersions", summary = """
			Every curriculum version whatever its status (DRAFT, ACTIVE, RETIRED), newest first, with its source, owner, licence and \
			the number of levels, subjects, topics and objectives. Optional educationSystemId and status filters. \
			platform.curriculum.manage (platform administrators)""")
	public ResponseEntity<CursorPage<PlatformVersionView>> versions(@RequestParam(required = false) UUID educationSystemId,
			@RequestParam(required = false) String status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(this.browser.platformVersions(educationSystemId, status, cursor, limit));
	}

}
