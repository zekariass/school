package com.nemaz.school.analytics.api;

import java.time.LocalDate;
import java.util.UUID;

import com.nemaz.school.analytics.application.ReleaseGateService;
import com.nemaz.school.analytics.application.ReleaseGateService.Report;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The release-gate figures of spec section 133 (M14a, D44): school-level aggregates only (no person, no child, no text exists
 * in the store). The platform console reads all schools or one; a school administrator reads their own school.
 */
@RestController
@Tag(name = "analytics")
public class ReleaseGateController {

	private final ReleaseGateService service;

	private final SchoolGate gate;

	ReleaseGateController(ReleaseGateService service, SchoolGate gate) {
		this.service = service;
		this.gate = gate;
	}

	@GetMapping("/api/v1/platform/analytics/release-gates")
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_ANALYTICS_READ + "')")
	@Operation(operationId = "getReleaseGateAnalytics", summary = """
			Weekly release-gate figures (adoption, family engagement, classroom operations, learning, safety) for the whole platform or \
			one school: counts, sums and derived rates per ISO week over school-local dates. from and to default to the last eight \
			weeks and are widened to whole weeks; at most 26 weeks (422 analytics.range_too_large, analytics.range_invalid). \
			platform.analytics.read; school-level aggregates only, no personal data""")
	public ResponseEntity<Report> platform(@RequestParam(required = false) UUID schoolId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return noStore(this.service.report(schoolId, from, to));
	}

	@GetMapping("/api/v1/schools/{schoolId}/analytics/summary")
	@Operation(operationId = "getSchoolAnalyticsSummary", summary = """
			The school's own weekly figures (the same shape as the platform report, for this school only). school.settings.manage \
			(school administrators); 404 for anybody who cannot see the school, 403 for members without the permission""")
	public ResponseEntity<Report> school(@PathVariable UUID schoolId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		this.gate.require(CurrentUser.require(), schoolId, Permissions.SCHOOL_SETTINGS_MANAGE);
		return noStore(this.service.report(schoolId, from, to));
	}

	private static ResponseEntity<Report> noStore(Report report) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).body(report);
	}

}
