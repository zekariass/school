package com.nemaz.school.platformadmin.api;

import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.platformadmin.application.PlatformHealthService;
import com.nemaz.school.platformadmin.application.PlatformHealthService.HealthOverview;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** System health for platform administrators (M13d, docs/Safeguarding_Rules.md S7.5): statuses and counts only. */
@RestController
@Tag(name = "platform-health")
public class PlatformHealthController {

	private final PlatformHealthService health;

	PlatformHealthController(PlatformHealthService health) {
		this.health = health;
	}

	@GetMapping("/api/v1/platform/health/overview")
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_HEALTH_READ + "')")
	@Operation(operationId = "getPlatformHealthOverview", summary = """
			Readiness (database, Redis, object storage: UP or DOWN), the last run and result of every scheduled job, incomplete \
			event publications, failed notification deliveries per channel (24 hours and 7 days) and failed imports (7 days). \
			platform.health.read; no personal data""")
	public HealthOverview overview() {
		return this.health.overview();
	}

}
