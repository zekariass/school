package com.nemaz.school.engagement.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The closed vocabulary of a certificate template (rule book C4), as pure functions. */
class CertificateTemplatesTest {

	private static final Set<String> LANGUAGES = Set.of("am", "en");

	private static void invalid(Runnable call) {
		assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class, (e) -> {
			assertThat(e.code()).isEqualTo("certificate.template_invalid");
			assertThat(e.status().value()).isEqualTo(400);
		});
	}

	@Test
	void c4DesignPalettePageAndOrientationAreClosedLists() {
		assertThat(CertificateTemplates.choice(null, CertificateTemplates.DESIGNS, "CLASSIC")).isEqualTo("CLASSIC");
		for (String design : List.of("CLASSIC", "RIBBON", "STARS", "MODERN", "PLAIN")) {
			assertThat(CertificateTemplates.choice(design, CertificateTemplates.DESIGNS, "CLASSIC")).isEqualTo(design);
		}
		for (String palette : List.of("GRAPE", "SKY", "MEADOW", "SUNSHINE", "CORAL", "SLATE")) {
			assertThat(CertificateTemplates.choice(palette, CertificateTemplates.PALETTES, "GRAPE")).isEqualTo(palette);
		}
		invalid(() -> CertificateTemplates.choice("classic", CertificateTemplates.DESIGNS, "CLASSIC"));
		invalid(() -> CertificateTemplates.choice("#ff0000", CertificateTemplates.PALETTES, "GRAPE"));
		invalid(() -> CertificateTemplates.choice("A3", CertificateTemplates.PAGE_SIZES, "A4"));
		invalid(() -> CertificateTemplates.choice("SQUARE", CertificateTemplates.ORIENTATIONS, "LANDSCAPE"));
	}

	@Test
	void c4TheNameIsPlainTextOfOneToEightyCharacters() {
		assertThat(CertificateTemplates.name("  Gold ‮ star\n ")).isEqualTo("Gold star");
		invalid(() -> CertificateTemplates.name("   "));
		invalid(() -> CertificateTemplates.name(null));
		invalid(() -> CertificateTemplates.name("x".repeat(81)));
		assertThat(CertificateTemplates.name("x".repeat(80))).hasSize(80);
	}

	@Test
	void c4TextsAreOptionalPlainTextWithinTheirLimitsAndOnlyInTheSchoolsLanguages() {
		Map<String, Map<String, String>> texts = new LinkedHashMap<>();
		texts.put("en", Map.of("headline", " Certificate ‮ of <b>Merit</b> ", "presented", "Presented to\nthe pupil", "closing", "Well done.\nKeep going."));
		Map<String, Map<String, String>> clean = CertificateTemplates.normalizeTexts(texts, LANGUAGES);
		assertThat(clean.get("en")).containsEntry("headline", "Certificate of <b>Merit</b>") // markup is only characters: shown as text
			.containsEntry("presented", "Presented to the pupil")
			.containsEntry("closing", "Well done.\nKeep going.");
		// an empty text is left out, and a language with nothing left is too
		assertThat(CertificateTemplates.normalizeTexts(Map.of("am", Map.of("headline", "  ")), LANGUAGES)).isEmpty();
		assertThat(CertificateTemplates.normalizeTexts(null, LANGUAGES)).isEmpty();
		// limits: 80, 120, 240
		assertThat(CertificateTemplates.normalizeTexts(Map.of("en", Map.of("headline", "h".repeat(80), "presented", "p".repeat(120), "closing", "c".repeat(240))), LANGUAGES))
			.hasSize(1);
		invalid(() -> CertificateTemplates.normalizeTexts(Map.of("en", Map.of("headline", "h".repeat(81))), LANGUAGES));
		invalid(() -> CertificateTemplates.normalizeTexts(Map.of("en", Map.of("presented", "p".repeat(121))), LANGUAGES));
		invalid(() -> CertificateTemplates.normalizeTexts(Map.of("en", Map.of("closing", "c".repeat(241))), LANGUAGES));
		// unknown field, a language the school does not offer
		invalid(() -> CertificateTemplates.normalizeTexts(Map.of("en", Map.of("footer", "x")), LANGUAGES));
		invalid(() -> CertificateTemplates.normalizeTexts(Map.of("fr", Map.of("headline", "x")), LANGUAGES));
	}

	@Test
	void c4OptionsHaveDefaultsAndNoUnknownKeys() {
		assertThat(CertificateTemplates.normalizeOptions(null)).containsExactly(Map.entry("showLogo", true), Map.entry("showSchoolName", true),
				Map.entry("showBadgeIcon", true), Map.entry("showBadgeDescription", false), Map.entry("showDate", true));
		assertThat(CertificateTemplates.normalizeOptions(Map.of("showDate", false, "showBadgeDescription", true)))
			.containsEntry("showDate", false).containsEntry("showBadgeDescription", true).containsEntry("showLogo", true);
		invalid(() -> CertificateTemplates.normalizeOptions(Map.of("showBorder", true)));
		Map<String, Boolean> nullValue = new LinkedHashMap<>();
		nullValue.put("showLogo", null);
		invalid(() -> CertificateTemplates.normalizeOptions(nullValue));
	}

	@Test
	void c4SignatureTitlesAreShortPlainTextInTheSchoolsLanguagesAndAtMostTwoBlocksExist() {
		assertThat(CertificateTemplates.normalizeTitles(Map.of("en", " Principal "), LANGUAGES)).containsExactly(Map.entry("en", "Principal"));
		invalid(() -> CertificateTemplates.normalizeTitles(Map.of("en", "t".repeat(81)), LANGUAGES));
		invalid(() -> CertificateTemplates.normalizeTitles(Map.of("de", "Direktor"), LANGUAGES));
		CertificateTemplates.checkSignatureCount(List.of(1, 2));
		invalid(() -> CertificateTemplates.checkSignatureCount(List.of(1, 2, 3)));
	}

}
