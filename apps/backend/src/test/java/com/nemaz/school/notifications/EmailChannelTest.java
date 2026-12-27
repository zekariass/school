package com.nemaz.school.notifications;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.EmailMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The EMAIL channel of notifications (D77): off by default for every type, the person's own choice per type, the two account-security
 * types that always go, the types that are never offered, the daily cap, undeliverable and missing addresses, and what an e-mail
 * may carry.
 */
@IntegrationTest
class EmailChannelTest extends NotificationTestSupport {

	@BeforeEach
	void clean() {
		this.messages.resetEmail();
	}

	@AfterEach
	void restore() {
		this.messages.resetEmail();
		this.jdbc.update("delete from email_suppressions where address like 'chan-%'");
	}

	/** An ACTIVE user with a verified e-mail address (lower case, unique) and a language. */
	private UUID userWithEmail(String language, boolean verified) {
		UUID id = user(language, null);
		String email = "chan-" + Ids.newId().toString().substring(24) + "@example.org";
		this.jdbc.update("update users set email = ?, email_verified_at = case when ? then now() else null end where id = ?", email,
				verified, id);
		return id;
	}

	private String emailOf(UUID id) {
		return this.jdbc.queryForObject("select email from users where id = ?", String.class, id);
	}

	private void optIn(UUID userId, String type) {
		this.jdbc.update("insert into notification_preferences (user_id, type_code, channel, enabled) values (?, ?, 'EMAIL', true)",
				userId, type);
	}

	private List<EmailMessage> mailsOf(UUID id) {
		return this.messages.emailsTo(emailOf(id));
	}

	private void awaitMails(UUID id, int count) {
		await().atMost(Duration.ofSeconds(10)).until(() -> mailsOf(id).size() >= count);
	}

	private List<Map<String, Object>> emailDeliveries(UUID notificationId) {
		return this.jdbc.queryForList("select * from notification_deliveries where notification_id = ? and channel = 'EMAIL'",
				notificationId);
	}

	/** Waits until the e-mail fan-out of the notification has either queued a message or written a suppression. */
	private void awaitEmailOutcome(UUID notificationId) {
		await().atMost(Duration.ofSeconds(10)).until(() -> !emailDeliveries(notificationId).isEmpty() || this.jdbc
			.queryForObject("select count(*) from email_outbox where source_id = ?", Integer.class, notificationId) > 0);
	}

	private void awaitSuppressed(UUID notificationId, String reason) {
		await().atMost(Duration.ofSeconds(10)).until(() -> emailDeliveries(notificationId).stream()
			.anyMatch((r) -> reason.equals(r.get("suppressed_reason"))));
	}

	@Test
	void everyOrdinaryTypeIsOffUntilThePersonSwitchesItOn() {
		UUID user = userWithEmail("en", true);
		UUID id = notifyOne("NEW_POST", user, "Sara", "Teacher");
		awaitDeliveries(id);

		assertThat(this.messages.nothingDelivered(emailOf(user), Duration.ofMillis(700))).isTrue();
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where user_id = ?", Integer.class, user)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from notification_types where default_channels @> '{EMAIL}'", Integer.class))
			.as("only the account-security types are e-mailed by default").isEqualTo(2);
		assertThat(this.jdbc.queryForList("select code from notification_types where default_channels @> '{EMAIL}' order by code", String.class))
			.containsExactly("SIGN_IN_CHANGED", "SIGN_IN_NEW_DEVICE");
	}

	@Test
	void aPersonWhoSwitchedItOnGetsOneEmailWithTheRenderedTitleAndBodyALinkAndAFooter() {
		UUID user = userWithEmail("en", true);
		optIn(user, "NEW_POST");

		UUID id = this.notifications.notify(NotificationRequest.to("NEW_POST", user)
			.args("Sara", "Teacher")
			.path("/children/abc")
			.data("studentId", UUID.randomUUID().toString())
			.build()).getFirst();

		awaitMails(user, 1);
		EmailMessage mail = mailsOf(user).getFirst();
		String title = this.jdbc.queryForObject("select title from notifications where id = ?", String.class, id);
		String body = this.jdbc.queryForObject("select body from notifications where id = ?", String.class, id);
		assertThat(mail.subject()).isEqualTo(title);
		assertThat(mail.text()).contains(body)
			.contains("http://localhost:3100/en/notifications")
			.contains("Settings, Notifications");
		// the item's data (its path, the child's id) is not in the e-mail: only the title, the body and the link to the list
		assertThat(mail.text()).doesNotContain("/children/abc").doesNotContain("studentId");
		assertThat(mail.html()).doesNotContain("/children/abc").doesNotContain("<img");
		assertThat(mail.reference()).isNotBlank();
		// the choice is the person's: switching it off again stops it
		this.messages.awaitMessage(emailOf(user));
		this.jdbc.update("update notification_preferences set enabled = false where user_id = ?", user);
		UUID second = notifyOne("NEW_POST", user, "Sara", "Teacher");
		awaitDeliveries(second);
		assertThat(this.messages.nothingDelivered(emailOf(user), Duration.ofMillis(700))).isTrue();
	}

	@Test
	void theEmailIsInTheRecipientsLanguage() {
		UUID user = userWithEmail("am", true);
		optIn(user, "NEW_POST");

		notifyOne("NEW_POST", user, "Abebe", "Sara");

		awaitMails(user, 1);
		assertThat(mailsOf(user).getFirst().subject()).isEqualTo("በAbebe አዲስ ልጥፍ");
		assertThat(mailsOf(user).getFirst().html()).contains("lang=\"am\"");
		assertThat(mailsOf(user).getFirst().text()).contains("http://localhost:3100/am/notifications");
	}

	@Test
	void theAccountSecurityNoticesAlwaysGoToTheVerifiedAddressAndCannotBeSwitchedOff() throws Exception {
		UUID user = userWithEmail("en", true);
		Persona persona = this.personas.personaFor("sec-" + user, user);

		this.mvc.perform(put("/api/v1/me/notification-preferences").with(persona.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"changes\":[{\"typeCode\":\"SIGN_IN_CHANGED\",\"channel\":\"EMAIL\",\"enabled\":false}]}"))
			.andExpect(status().isBadRequest());
		notifyOne("SIGN_IN_CHANGED", user);
		notifyOne("SIGN_IN_NEW_DEVICE", user);

		awaitMails(user, 2);
		assertThat(mailsOf(user)).extracting(EmailMessage::subject)
			.containsExactlyInAnyOrder("Your sign-in details changed", "New sign-in to your account");
	}

	@Test
	void aSecurityNoticeWithoutAVerifiedAddressIsRecordedAsSuppressedNotLost() {
		UUID unverified = userWithEmail("en", false);
		UUID noEmail = user("en", null);

		UUID first = notifyOne("SIGN_IN_CHANGED", unverified);
		UUID second = notifyOne("SIGN_IN_CHANGED", noEmail);

		awaitSuppressed(first, "NO_EMAIL");
		awaitSuppressed(second, "NO_EMAIL");
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where user_id in (?, ?)", Integer.class, unverified, noEmail)).isZero();
	}

	@Test
	void anAddressTheProviderReportedUndeliverableIsNotMailedAndIsRecorded() {
		UUID user = userWithEmail("en", true);
		optIn(user, "NEW_POST");
		this.jdbc.update("insert into email_suppressions (address, reason, source) values (?, 'HARD_BOUNCE', 'WEBHOOK')", emailOf(user));

		UUID id = notifyOne("NEW_POST", user, "Sara", "Teacher");

		awaitSuppressed(id, "UNDELIVERABLE");
		assertThat(this.messages.nothingDelivered(emailOf(user), Duration.ofMillis(500))).isTrue();
	}

	@Test
	void theDailyCapStopsAFloodButNeverAnAccountSecurityNotice() {
		UUID user = userWithEmail("en", true);
		optIn(user, "NEW_POST");
		UUID last = null;
		for (int i = 0; i < 12; i++) {
			last = notifyOne("NEW_POST", user, "Sara", "Teacher " + i);
			// one at a time: the fan-out of each is its own event, and the count must see the earlier ones
			awaitEmailOutcome(last);
		}
		awaitSuppressed(last, "RATE_CAP");

		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where user_id = ? and template = 'NOTIFICATION'", Integer.class, user))
			.isEqualTo(10);
		UUID security = notifyOne("SIGN_IN_NEW_DEVICE", user);
		awaitEmailOutcome(security);
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where source_id = ?", Integer.class, security)).isEqualTo(1);
	}

	@Test
	void theTypesThatNeverGoByEmailAreNotOfferedAndRefuseTheChoice() throws Exception {
		UUID user = userWithEmail("en", true);
		Persona persona = this.personas.personaFor("noemail-" + user, user);
		List<String> never = List.of("ANNOUNCEMENT_PUBLISHED", "ANNOUNCEMENT_UPDATED", "ANNOUNCEMENT_REMINDER", "ACK_REQUESTED",
				"NEW_MESSAGE", "SAFEGUARDING_ALERT", "REPORT_REVIEWED", "CASE_ASSIGNED", "ACCOUNT_WARNING");

		for (String type : never) {
			this.mvc.perform(get("/api/v1/me/notification-preferences").with(persona.bearer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.categories[*].types[?(@.code=='" + type + "')].channels[?(@.channel=='EMAIL')]").isEmpty());
			this.mvc.perform(put("/api/v1/me/notification-preferences").with(persona.bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"changes\":[{\"typeCode\":\"" + type + "\",\"channel\":\"EMAIL\",\"enabled\":true}]}"))
				.andExpect(status().isBadRequest());
		}
		// and even a stored choice (an old row) does nothing for them
		optIn(user, "ANNOUNCEMENT_PUBLISHED");
		notifyOne("ANNOUNCEMENT_PUBLISHED", user, "Hope School", "Trip");
		assertThat(this.messages.nothingDelivered(emailOf(user), Duration.ofMillis(700))).isTrue();
	}

	@Test
	void thePreferencesListShowsEmailOffByDefaultAndLockedOnForTheSecurityNotices() throws Exception {
		UUID user = userWithEmail("en", true);
		Persona persona = this.personas.personaFor("list-" + user, user);

		this.mvc.perform(get("/api/v1/me/notification-preferences").with(persona.bearer()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.categories[*].types[?(@.code=='NEW_POST')].channels[?(@.channel=='EMAIL')].enabled").value(false))
			.andExpect(jsonPath("$.categories[*].types[?(@.code=='NEW_POST')].channels[?(@.channel=='EMAIL')].locked").value(false))
			.andExpect(jsonPath("$.categories[*].types[?(@.code=='SIGN_IN_CHANGED')].channels[?(@.channel=='EMAIL')].enabled").value(true))
			.andExpect(jsonPath("$.categories[*].types[?(@.code=='SIGN_IN_CHANGED')].channels[?(@.channel=='EMAIL')].locked").value(true))
			// a type that cannot be disabled but is not e-mailed by default: the person may still choose it
			.andExpect(jsonPath("$.categories[*].types[?(@.code=='POST_PUBLISH_BLOCKED')].channels[?(@.channel=='EMAIL')].enabled").value(false))
			.andExpect(jsonPath("$.categories[*].types[?(@.code=='POST_PUBLISH_BLOCKED')].channels[?(@.channel=='EMAIL')].locked").value(false));
		this.mvc.perform(put("/api/v1/me/notification-preferences").with(persona.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"changes\":[{\"typeCode\":\"NEW_POST\",\"channel\":\"EMAIL\",\"enabled\":true}]}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.categories[*].types[?(@.code=='NEW_POST')].channels[?(@.channel=='EMAIL')].enabled").value(true));
	}

	@Test
	void anEmailIsNotHeldBackByQuietHoursBecauseItWakesNobody() {
		UUID user = userWithEmail("en", true);
		optIn(user, "NEW_POST");
		// quiet hours covering the whole day
		this.jdbc.update("""
				insert into user_notification_settings (user_id, quiet_hours_start, quiet_hours_end) values (?, '00:00', '23:59')
				on conflict (user_id) do update set quiet_hours_start = '00:00', quiet_hours_end = '23:59'""", user);

		notifyOne("NEW_POST", user, "Sara", "Teacher");

		awaitMails(user, 1);
	}

}
