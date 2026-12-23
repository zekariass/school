package com.nemaz.school.tutoring.api;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tutoring.application.MarketplaceReports;
import com.nemaz.school.tutoring.application.PlatformHomeRequests;
import com.nemaz.school.tutoring.application.PlatformHomeRequests.PlatformHomeRequestView;
import com.nemaz.school.tutoring.application.ReportModels.DeliveryMode;
import com.nemaz.school.tutoring.application.ReportModels.Report;
import com.nemaz.school.tutoring.application.ReportModels.TeachingType;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The marketplace console's reports and operations lists (M49): the finance report and its CSV ({@code platform.tutoring.finance}) and
 * the home tutorial requests as ids and states ({@code platform.tutoring.manage}). Platform scope only.
 */
@RestController
@RequestMapping("/api/v1/platform/tutoring")
@Tag(name = "tutoring")
public class PlatformMarketplaceController {

	private static final String MANAGE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_MANAGE + "')";

	private static final String FINANCE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_FINANCE + "')";

	private final MarketplaceReports reports;

	private final PlatformHomeRequests homeRequests;

	PlatformMarketplaceController(MarketplaceReports reports, PlatformHomeRequests homeRequests) {
		this.reports = reports;
		this.homeRequests = homeRequests;
	}

	@GetMapping("/reports")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "getPlatformTutoringReport", summary = """
			The marketplace report for a range of dates (from, to: dates of the country's zone, UTC without a country; at most 366 days), a \\
			country, a teaching type and a delivery mode: counts from the nightly aggregates, money summed live from the ledgers per currency. \\
			Audited, rate limited. 400 tutoring.report_range_invalid, tutoring.country_unknown""")
	public Report report(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String countryCode,
			@RequestParam(required = false) TeachingType teachingType, @RequestParam(required = false) DeliveryMode deliveryMode) {
		return this.reports.read(CurrentUser.require(), new MarketplaceReports.Filter(from, to, countryCode, teachingType, deliveryMode));
	}

	@GetMapping(value = "/reports.csv", produces = "text/csv")
	@RequiresStepUp
	@PreAuthorize(FINANCE)
	@Operation(operationId = "exportPlatformTutoringReport", summary = "The same report as CSV (section, metric, dimension, currency, value). Audited, rate limited")
	public ResponseEntity<byte[]> csv(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String countryCode,
			@RequestParam(required = false) TeachingType teachingType, @RequestParam(required = false) DeliveryMode deliveryMode) {
		String body = this.reports.csv(CurrentUser.require(), new MarketplaceReports.Filter(from, to, countryCode, teachingType, deliveryMode));
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"marketplace-report-" + from + "-" + to + ".csv\"")
			.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
			.body(body.getBytes(StandardCharsets.UTF_8));
	}

	@GetMapping("/home-requests")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "listPlatformTutoringHomeRequests", summary = """
			Home tutorial requests by status, tutor and country: ids, codes and times only (never an address, the requirements, a name or the \\
			lesson times); newest first, keyset paging""")
	public CursorPage<PlatformHomeRequestView> homeRequests(@RequestParam(required = false) String status, @RequestParam(required = false) UUID tutorId,
			@RequestParam(required = false) String countryCode, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.homeRequests.list(status, tutorId, countryCode, cursor, limit);
	}

}
