package com.nemaz.school.system.email;

import java.util.List;
import java.util.Locale;

import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailTemplate;
import org.junit.jupiter.api.Test;

import org.springframework.context.support.ResourceBundleMessageSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Templates, both languages, escaping and the layout (no remote images, no tracking, links only from http(s) addresses). */
class EmailComposerTest {

	private static final Locale AMHARIC = Locale.forLanguageTag("am");

	private final DefaultEmailComposer composer;

	EmailComposerTest() {
		ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
		messages.setBasename("messages");
		messages.setDefaultEncoding("UTF-8");
		messages.setFallbackToSystemLocale(false);
		this.composer = new DefaultEmailComposer(messages);
	}

	private EmailMessage compose(EmailTemplate template, List<String> args, Locale locale) {
		return this.composer.compose(template, "to@example.org", args, locale);
	}

	private static List<String> sampleArgs(EmailTemplate template) {
		return switch (template) {
			case SIGN_IN_CODE, INVITATION_CODE -> List.of("123456", "5");
			case GUARDIAN_INVITATION -> List.of("Hope School", "https://app.example.org/en/invite/tok", "7");
			case GUARDIAN_WELCOME, STAFF_WELCOME -> List.of("Hope School");
			case ANNOUNCEMENT -> List.of("Hope School", "Trip on Friday");
			case ANNOUNCEMENT_WITH_TEXT -> List.of("Hope School", "Trip on Friday", "Bring lunch.");
			case NOTIFICATION -> List.of("New post", "A new post is waiting.", "https://app.example.org/en/notifications");
		};
	}

	@Test
	void everyTemplateRendersInBothLanguagesWithATextPartAHtmlPartAndAFooter() {
		for (EmailTemplate template : EmailTemplate.values()) {
			for (Locale locale : List.of(Locale.ENGLISH, AMHARIC)) {
				EmailMessage message = compose(template, sampleArgs(template), locale);
				assertThat(message.subject()).as("%s %s subject", template, locale).isNotBlank().doesNotContain("{");
				assertThat(message.text()).as("%s %s text", template, locale).isNotBlank().doesNotContain("{0}").doesNotContain("{1}")
					.contains("\n--\n");
				assertThat(message.html()).as("%s %s html", template, locale).startsWith("<!doctype html>")
					.contains("lang=\"" + locale.toLanguageTag() + "\"");
				assertThat(message.to()).isEqualTo("to@example.org");
			}
		}
	}

	@Test
	void theAmharicMessageIsNotTheEnglishOne() {
		EmailMessage english = compose(EmailTemplate.GUARDIAN_WELCOME, List.of("Hope School"), Locale.ENGLISH);
		EmailMessage amharic = compose(EmailTemplate.GUARDIAN_WELCOME, List.of("Hope School"), AMHARIC);

		assertThat(amharic.subject()).isNotEqualTo(english.subject());
		assertThat(amharic.text()).isNotEqualTo(english.text()).contains("Hope School");
	}

	@Test
	void everyValueIsEscapedInTheHtmlPartAndOnlyHttpAddressesBecomeLinks() {
		String title = "<script>alert(1)</script> & \"quotes\" 'x'";
		EmailMessage message = compose(EmailTemplate.NOTIFICATION,
				List.of(title, "see <b>this</b> javascript:alert(1) and https://app.example.org/en/notifications?a=1&b=2.", "ignored"),
				Locale.ENGLISH);

		assertThat(message.html()).doesNotContain("<script>").doesNotContain("<b>").doesNotContain("href=\"javascript");
		assertThat(message.html()).contains("&lt;b&gt;this&lt;/b&gt;")
			.contains("<a href=\"https://app.example.org/en/notifications?a=1&amp;b=2\"");
		// the text part is the text: nothing is escaped there
		assertThat(message.text()).contains("<b>this</b>");
	}

	@Test
	void aTitleCannotAddAHeaderOrHideBehindABidirectionalControl() {
		EmailMessage message = compose(EmailTemplate.NOTIFICATION, List.of("Hello\r\nBcc: victim@example.org‮", "body", ""),
				Locale.ENGLISH);

		assertThat(message.subject()).doesNotContain("\r").doesNotContain("\n").doesNotContain("‮");
		assertThat(message.subject()).startsWith("Hello Bcc:");
	}

	@Test
	void aVeryLongSubjectIsBounded() {
		assertThat(compose(EmailTemplate.NOTIFICATION, List.of("x".repeat(5000), "b", ""), Locale.ENGLISH).subject().length())
			.isLessThanOrEqualTo(200);
	}

	@Test
	void theLayoutLoadsNothingFromTheInternetAndTracksNothing() {
		for (EmailTemplate template : EmailTemplate.values()) {
			String html = compose(template, sampleArgs(template), Locale.ENGLISH).html().toLowerCase(Locale.ROOT);
			assertThat(html).doesNotContain("<img").doesNotContain("<script").doesNotContain("<link").doesNotContain("@import")
				.doesNotContain("url(").doesNotContain("<iframe").doesNotContain("<form");
		}
	}

	@Test
	void theSecretTemplatesAreExactlyTheOnesThatHoldACodeOrALink() {
		assertThat(List.of(EmailTemplate.values()).stream().filter(EmailTemplate::secret).toList())
			.containsExactlyInAnyOrder(EmailTemplate.SIGN_IN_CODE, EmailTemplate.INVITATION_CODE, EmailTemplate.GUARDIAN_INVITATION);
	}

	@Test
	void theSenderAddressIsParsedFromBothForms() {
		assertThat(EmailAddresses.parseSender("School <No-Reply@Mail.Example.org>")).get()
			.extracting(EmailAddresses.Sender::address, EmailAddresses.Sender::name)
			.containsExactly("no-reply@mail.example.org", "School");
		assertThat(EmailAddresses.parseSender("no-reply@mail.example.org")).get()
			.extracting(EmailAddresses.Sender::address, EmailAddresses.Sender::name)
			.containsExactly("no-reply@mail.example.org", "");
		assertThat(EmailAddresses.parseSender("not an address")).isEmpty();
	}

}
