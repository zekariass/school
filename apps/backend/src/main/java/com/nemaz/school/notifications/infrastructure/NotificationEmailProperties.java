package com.nemaz.school.notifications.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The e-mail channel's own reading of {@code school.mail.*} (the provider settings belong to the {@code system} module):
 * {@code appUrl}, the web app origin that the "open it in the app" link points to, and {@code notificationDailyCap}, the most
 * notification e-mails one person gets in 24 hours (account-security notices are exempt; 0 = no cap).
 */
@ConfigurationProperties("school.mail")
public record NotificationEmailProperties(@DefaultValue("") String appUrl, @DefaultValue("10") int notificationDailyCap) {
}
