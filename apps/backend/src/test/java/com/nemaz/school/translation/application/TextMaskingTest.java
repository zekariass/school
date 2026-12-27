package com.nemaz.school.translation.application;

import java.util.List;
import java.util.Set;

import com.nemaz.school.translation.application.TextMasking.Masked;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** What leaves the platform: names of the item's students, e-mail addresses and phone-like numbers become placeholders. */
class TextMaskingTest {

	private static final Set<String> NAMES = TextMasking.nameTokens(List.of("Abel Tesfaye", "Bethlehem"));

	@Test
	void namesAddressesAndNumbersAreMaskedAndPutBack() {
		String text = "Abel and bethlehem read aloud. Call +251 911 234 567 or write to abel.t@school.example. Well done, ABEL!";
		Masked masked = TextMasking.mask(text, NAMES);
		assertThat(masked.text()).doesNotContainIgnoringCase("abel").doesNotContainIgnoringCase("bethlehem")
			.doesNotContain("911").doesNotContain("school.example").contains("read aloud").contains("[[0]]");
		// the address goes first (it contains a name), then the number, then the names
		assertThat(masked.originals().get(0)).isEqualTo("abel.t@school.example");
		assertThat(masked.restore(masked.text())).isEqualTo(text);
	}

	@Test
	void nameTokensAreWholeWordsLongestFirst() {
		assertThat(NAMES).containsExactly("Abel Tesfaye", "Bethlehem", "Tesfaye", "Abel");
		Masked masked = TextMasking.mask("Abelard met Abel Tesfaye", NAMES);
		assertThat(masked.text()).isEqualTo("Abelard met [[0]]");
		assertThat(TextMasking.nameTokens(List.of("A", " "))).isEmpty();
	}

	@Test
	void theRoundTripAcceptsSpacesAProviderAddedAndRefusesALostPlaceholder() {
		Masked masked = TextMasking.mask("Abel wrote to Bethlehem", NAMES);
		// Names are masked longest first, so the numbers follow that order, not the text's.
		assertThat(masked.text()).isEqualTo("[[1]] wrote to [[0]]");
		assertThat(masked.restore("[[0]] a reçu un mot de [ [1] ]")).isEqualTo("Bethlehem a reçu un mot de Abel");
		assertThat(masked.restore("[[1]] a écrit")).isNull();
		assertThat(masked.restore("[[0]] [[1]] [[7]]")).isNull();
		assertThat(masked.restore(null)).isNull();
	}

	@Test
	void aTextThatAlreadyLooksLikeAPlaceholderIsKeptAsItIs() {
		Masked masked = TextMasking.mask("Fill in [[3]] for Abel", NAMES);
		assertThat(masked.text()).isEqualTo("Fill in [[0]] for [[1]]");
		assertThat(masked.restore("Remplis [[0]] pour [[1]]")).isEqualTo("Remplis [[3]] pour Abel");
	}

}
