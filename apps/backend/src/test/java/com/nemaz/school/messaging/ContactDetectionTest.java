package com.nemaz.school.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.stream.Stream;

import com.nemaz.school.messaging.domain.ContactDetection;
import com.nemaz.school.messaging.domain.ContactDetection.Kind;
import com.nemaz.school.messaging.domain.MessageText;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Messaging_Rules R14.6: what a message of a tutor conversation looks like it contains, with the usual tricks that hide a number, an
 * address or a link (full-width characters, no-break spaces, Unicode dashes, soft hyphens and zero-width characters, spelled-out dots
 * and at signs, country domains with a path, messenger names and handles). A pure unit test.
 */
class ContactDetectionTest {

	static Stream<Arguments> cases() {
		return Stream.of(
				// phone numbers
				Arguments.of("Call me on 0911 22 33 44", Kind.PHONE),
				Arguments.of("Call me on 0911 223 344", Kind.PHONE),
				Arguments.of("Call me on 0911–223–344", Kind.PHONE),
				Arguments.of("Call me on ０９１１２２３３４４", Kind.PHONE),
				Arguments.of("Call me on 0911­22​33⁠44", Kind.PHONE),
				Arguments.of("Call +44 20 7946 0958", Kind.PHONE),
				Arguments.of("Call (020) 7946-0958", Kind.PHONE),
				// e-mail addresses
				Arguments.of("Write to tutor@example.org", Kind.EMAIL),
				Arguments.of("Write to tutor [at] example [dot] org", Kind.EMAIL),
				Arguments.of("Write to tutor(at)example(dot)org", Kind.EMAIL),
				Arguments.of("Write to tutor＠example．org", Kind.EMAIL),
				// links
				Arguments.of("See https://example.org/me", Kind.LINK),
				Arguments.of("See www.example.org", Kind.LINK),
				Arguments.of("See example．com", Kind.LINK),
				Arguments.of("See example[.]com", Kind.LINK),
				Arguments.of("See example dot com", Kind.LINK),
				Arguments.of("See exa​mple.com", Kind.LINK),
				Arguments.of("See my-school.ke/about", Kind.LINK),
				Arguments.of("See t.me/someone", Kind.LINK),
				// messenger handles and names
				Arguments.of("Find me @maths_tutor", Kind.CONTACT),
				Arguments.of("Let us talk on Telegram", Kind.CONTACT),
				Arguments.of("WhatsApp me please", Kind.CONTACT),
				Arguments.of("Viber is easier", Kind.CONTACT),
				Arguments.of("Add me on signal", Kind.CONTACT),
				Arguments.of("Send me the zoom link", Kind.CONTACT),
				Arguments.of("Follow my insta", Kind.CONTACT),
				Arguments.of("Call me on imo", Kind.CONTACT),
				Arguments.of("Use the signal app", Kind.CONTACT),
				Arguments.of("ቴሌግራም ላይ ያግኙኝ", Kind.CONTACT),
				// payment requests
				Arguments.of("Please pay in advance", Kind.PAYMENT),
				Arguments.of("Send me your bank account number", Kind.PAYMENT));
	}

	@ParameterizedTest
	@MethodSource("cases")
	void everyTrickIsDetected(String text, Kind kind) {
		assertThat(ContactDetection.detect(text)).as(text).contains(kind);
	}

	static Stream<String> ordinary() {
		return Stream.of("Hello, my child is 12 and needs help with maths.", "Lessons on Monday at 5.", "That is a good point to start.",
				"The red dot on the map is the school.", "She is in grade 7, section 2.", "Thank you, see you soon!",
				"Grade 9.Maths/Physics and Grade 10.Chemistry/Biology", "Topics: Unit 3.Fractions/Decimals", "Wait for the signal to start.",
				"Can you zoom in on the fractions?", "The messenger in the story ran fast.", "Imo, he should practise more.",
				"Insta-ready answers are not the goal.", "Chapter 2.Forces/motion is next");
	}

	@ParameterizedTest
	@MethodSource("ordinary")
	void ordinaryMessagesCarryNoNotice(String text) {
		assertThat(ContactDetection.detect(text)).as(text).isEmpty();
	}

	@Test
	void theCleanedTextHasNoFormatCharacters() {
		assertThat(MessageText.clean("Hel­lo​ wor⁠ld󠁁")).isEqualTo("Hello world");
		assertThat(ContactDetection.detect("example­.com")).isEqualTo(Set.of(Kind.LINK));
	}

}
