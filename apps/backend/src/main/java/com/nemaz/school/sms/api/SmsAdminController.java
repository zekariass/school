package com.nemaz.school.sms.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.sms.application.SmsAdminService;
import com.nemaz.school.sms.application.SmsAdminService.AlertView;
import com.nemaz.school.sms.application.SmsAdminService.CountryView;
import com.nemaz.school.sms.application.SmsAdminService.LimitView;
import com.nemaz.school.sms.application.SmsAdminService.Overview;
import com.nemaz.school.sms.application.SmsAdminService.ProviderView;
import com.nemaz.school.sms.application.SmsAdminService.Summary;
import com.nemaz.school.sms.application.SmsTestSendService;
import com.nemaz.school.sms.domain.SmsProviderConfig.Kind;
import com.nemaz.school.sms.domain.SmsProviderConfig.WebhookMode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * SMS delivery administration for platform administrators: providers, per-country routing and limits, the delivery summary,
 * the alerts and a test message to one's own number. Credentials are never accepted or returned as values: a provider names the
 * environment variable that holds each one. Reads need {@code platform.sms.read}, writes {@code platform.sms.manage}.
 */
@RestController
@RequestMapping("/api/v1/platform/sms")
@Tag(name = "platform-sms")
public class SmsAdminController {

	private static final String READ = "@authz.platform('" + Permissions.PLATFORM_SMS_READ + "')";

	private static final String MANAGE = "@authz.platform('" + Permissions.PLATFORM_SMS_MANAGE + "')";

	private final SmsAdminService admin;

	private final SmsTestSendService testSend;

	SmsAdminController(SmsAdminService admin, SmsTestSendService testSend) {
		this.admin = admin;
		this.testSend = testSend;
	}

	@Schema(name = "SaveSmsProviderRequest")
	public record SaveProviderRequest(@NotNull Kind kind, @NotNull @Size(min = 1, max = 80) String displayName, @NotNull Boolean enabled,
			@NotNull JsonNode config, WebhookMode webhookMode, @Size(max = 64) String webhookHeader,
			@Size(max = 64) String webhookSecretRef) {
	}

	@Schema(name = "SaveSmsCountryRequest")
	public record SaveCountryRequest(@NotNull Boolean signinEnabled, @NotNull @Size(max = 5) List<String> providerIds,
			@Size(max = 15) String senderId,
			@Schema(description = "Limit key to value; null removes the country's own value") Map<String, Integer> limits) {
	}

	@Schema(name = "SaveSmsLimitsRequest")
	public record SaveLimitsRequest(@NotNull Map<String, Integer> values) {
	}

	@Schema(name = "SaveSmsDenyPrefixesRequest")
	public record SaveDenyPrefixesRequest(@NotNull @Size(max = 200) List<String> prefixes) {
	}

	@GetMapping("/overview")
	@PreAuthorize(READ)
	@Operation(operationId = "getSmsOverview", summary = """
			Providers (credential names only, with the names that are not set in this environment), the enabled countries with their \
			routing, readiness and limits, the platform limits with their safe bounds and the deny list. platform.sms.read""")
	public Overview overview() {
		return this.admin.overview(LocaleContextHolder.getLocale().getLanguage());
	}

	@PutMapping("/providers/{id}")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "putSmsProvider", summary = """
			Creates or replaces a provider (HTTP_GATEWAY or AFRICASTALKING). The configuration holds names of environment variables \
			(SCHOOL_SMS_SECRET_...) for every credential, never a value. platform.sms.manage; audited""")
	public ProviderView putProvider(@PathVariable String id, @Valid @RequestBody SaveProviderRequest r) {
		return this.admin.saveProvider(id, r.kind(), r.displayName(), r.enabled(), r.config(), r.webhookMode(), r.webhookHeader(),
				r.webhookSecretRef(), CurrentUser.currentId());
	}

	@PutMapping("/countries/{code}")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "putSmsCountry", summary = """
			Sets whether sign-in codes are sent to a country, its providers in order, its sender id and its own limits (budgets, \
			rates). Refused when a listed provider is not ready or a limit is weaker than its safe bound. platform.sms.manage; audited""")
	public CountryView putCountry(@PathVariable String code, @Valid @RequestBody SaveCountryRequest r) {
		return this.admin.saveCountry(code, r.signinEnabled(), r.providerIds(), r.senderId(), r.limits(), CurrentUser.currentId(),
				LocaleContextHolder.getLocale().getLanguage());
	}

	@PutMapping("/limits")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "putSmsLimits", summary = """
			Sets platform-wide limits (caps per phone and address, resend cooldown, budgets, breaker). A value weaker than its safe \
			bound is refused. platform.sms.manage; audited""")
	public List<LimitView> putLimits(@Valid @RequestBody SaveLimitsRequest r) {
		return this.admin.savePlatformLimits(r.values(), CurrentUser.currentId());
	}

	@PutMapping("/deny-prefixes")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "putSmsDenyPrefixes", summary = """
			Replaces the deny list of number prefixes that never get an SMS. The baseline (premium, shared-cost and satellite ranges) \
			must stay in it. platform.sms.manage; audited""")
	public List<String> putDenyPrefixes(@Valid @RequestBody SaveDenyPrefixesRequest r) {
		return this.admin.saveDenyPrefixes(r.prefixes(), CurrentUser.currentId());
	}

	@GetMapping("/summary")
	@PreAuthorize(READ)
	@Operation(operationId = "getSmsSummary", summary = """
			Counts of delivery attempts and receipts per provider, country and status over the last hours (1 to 168), the most common \
			error codes and the open alerts. Counts and codes only: no number, no code, no text. platform.sms.read""")
	public Summary summary(@RequestParam(defaultValue = "24") int hours) {
		return this.admin.summary(hours);
	}

	@GetMapping("/alerts")
	@PreAuthorize(READ)
	@Operation(operationId = "listSmsAlerts", summary = "Open SMS alerts (or all of the last ones). platform.sms.read")
	public List<AlertView> alerts(@RequestParam(defaultValue = "true") boolean openOnly) {
		return this.admin.alertViews(openOnly, 100);
	}

	@PostMapping("/alerts/{id}/acknowledge")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize(MANAGE)
	@Operation(operationId = "acknowledgeSmsAlert", summary = "Acknowledges an alert. platform.sms.manage; audited")
	public void acknowledge(@PathVariable UUID id) {
		this.admin.acknowledgeAlert(id, CurrentUser.currentId());
	}

	@PostMapping("/test-send")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "sendSmsTest", summary = """
			Sends a fixed test message to the caller's own verified phone through the full delivery path (limits, budgets, providers). \
			Three per hour. The answer is the outcome and a code, never the text. platform.sms.manage; audited""")
	public SmsTestSendService.Result testSend() {
		return this.testSend.send(CurrentUser.require().userId(), LocaleContextHolder.getLocale());
	}

}
