package com.nemaz.school.sms.application;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Deployment-level settings of SMS delivery ({@code school.sms.*}; {@code provider} and {@code allow-console} belong to
 * {@code system.SchoolProperties}). What a platform administrator changes at run time (providers, countries, budgets) is in the
 * database; these are the few things only the operator may decide.
 *
 * @param retryBackoff the first pause between two attempts at one provider (doubled for the next one)
 * @param allowInsecureUrls local and test only: provider URLs may be plain http and point at this machine. Deployed profiles
 * refuse it ({@code DeploymentConfigValidator})
 * @param gatewayAllowedHosts the host names a generic gateway provider may call (and nothing else); a deployed gateway whose host
 * is not listed here is refused when it is saved and when it is used. The Africa's Talking hosts are built in.
 * @param deferConfigCheck first start of a new deployment: do not stop the start when no country is ready for sign-in yet (the
 * administrator configures providers through the database or the console afterwards; an alert stays open until a country is ready)
 * @param ledgerRetention how long delivery attempts are kept
 */
@ConfigurationProperties("school.sms")
public record SmsProperties(@DefaultValue("PT0.3S") Duration retryBackoff, @DefaultValue("false") boolean allowInsecureUrls,
		@DefaultValue List<String> gatewayAllowedHosts, @DefaultValue("false") boolean deferConfigCheck,
		@DefaultValue("P180D") Duration ledgerRetention) {
}
