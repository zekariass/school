package com.nemaz.school.engagement.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The request and answer records of the certificate API (D75, rule book {@code docs/Certificate_Rules.md}). */
public final class CertificateModels {

	private CertificateModels() {
	}

	// --- the school's art (C5) --------------------------------------------------------------------

	@Schema(description = "What the image is for: BACKGROUND (the whole page), EMBLEM (a seal or crest at the bottom middle) or SIGNATURE (a scanned signature)")
	public enum ArtKind {

		BACKGROUND, EMBLEM, SIGNATURE

	}

	@Schema(description = "A registered image of the school's certificate art (media purpose CERTIFICATE_ART). Show it with the media variants; LARGE exists for this purpose only")
	public record CertificateArtView(@NotNull UUID id, @NotNull ArtKind kind, @NotNull String name, @NotNull UUID mediaId, @NotNull boolean active,
			@NotNull @Schema(description = "True while a template (active or not) uses it as background, emblem or signature: it cannot be deleted then") boolean inUse,
			@NotNull Instant createdAt) {
	}

	public record CreateCertificateArt(@NotNull(message = "validation.required") ArtKind kind,
			@NotNull(message = "validation.required") @Size(min = 1, max = 80, message = "validation.tooLong") String name,
			@NotNull(message = "validation.required") @Schema(description = "A READY upload of purpose CERTIFICATE_ART for this school, made by the caller") UUID mediaId) {
	}

	public record UpdateCertificateArt(@Size(min = 1, max = 80, message = "validation.tooLong") String name, Boolean active) {
	}

	// --- templates (C4) ---------------------------------------------------------------------------

	@Schema(description = "One signature block of a template: a typed name (not linked to an account), a title per language and an optional scanned signature (art of kind SIGNATURE)")
	public record SignatureInput(@NotNull(message = "validation.required") @Size(min = 1, max = 80, message = "validation.tooLong") String name,
			@Schema(description = "language code to title (at most 80 characters), languages of the school only") Map<String, String> titles, UUID artId) {
	}

	@Schema(description = "A certificate template as the managers see it")
	public record CertificateTemplateView(@NotNull UUID id, @NotNull String name, @NotNull String design, @NotNull String palette,
			@NotNull String pageSize, @NotNull String orientation,
			@Schema(description = "language code to {headline, presented, closing}; an absent text is replaced by the catalog's sentence at print time") @NotNull Map<String, Map<String, String>> texts,
			@NotNull Map<String, Boolean> options, UUID backgroundArtId, UUID emblemArtId, @NotNull boolean isDefault, @NotNull boolean active,
			@Schema(description = "The badges that print with this template") @NotNull List<UUID> badgeIds,
			@NotNull List<SignatureView> signatures, @NotNull Instant createdAt, @NotNull Instant updatedAt) {
	}

	public record SignatureView(@NotNull int position, @NotNull String name, @NotNull Map<String, String> titles, UUID artId) {
	}

	@Schema(description = "A new template. design: CLASSIC, RIBBON, STARS, MODERN or PLAIN (default CLASSIC); palette: GRAPE, SKY, MEADOW, SUNSHINE, CORAL or SLATE (default GRAPE); pageSize A4 or LETTER; orientation LANDSCAPE or PORTRAIT. Anything outside the vocabulary (an unknown key in texts, options or the signatures, a value outside a list), a language the school does not offer or art of another school, of the wrong kind or inactive is 400 certificate.template_invalid")
	public record CreateCertificateTemplate(@NotNull(message = "validation.required") @Size(min = 1, max = 80, message = "validation.tooLong") String name,
			String design, String palette, String pageSize, String orientation,
			@Schema(description = "language code to {headline (80), presented (120), closing (240)}, all optional, plain text") Map<String, Map<String, String>> texts,
			@Schema(description = "showLogo, showSchoolName, showBadgeIcon, showBadgeDescription, showDate (booleans; all true except showBadgeDescription)") Map<String, Boolean> options,
			UUID backgroundArtId, UUID emblemArtId,
			@Size(max = 2, message = "validation.tooLong") List<@NotNull SignatureInput> signatures,
			@Schema(description = "Make this the school's default template (the previous default stops being one)") Boolean isDefault,
			@Schema(description = "The badges that print with this template; a badge has one template, so listing it here moves it") @Size(max = 500, message = "validation.tooLong") List<@NotNull UUID> badgeIds) {
	}

	@Schema(description = "A partial change: only the fields present change. texts, options, signatures and badgeIds, when present, replace the whole value; backgroundArtId and emblemArtId cannot be cleared by omission, send 'clearBackground' / 'clearEmblem'")
	public record UpdateCertificateTemplate(@Size(min = 1, max = 80, message = "validation.tooLong") String name, String design, String palette,
			String pageSize, String orientation, Map<String, Map<String, String>> texts, Map<String, Boolean> options, UUID backgroundArtId,
			UUID emblemArtId, Boolean clearBackground, Boolean clearEmblem,
			@Size(max = 2, message = "validation.tooLong") List<@NotNull SignatureInput> signatures, Boolean isDefault, Boolean active,
			@Size(max = 500, message = "validation.tooLong") List<@NotNull UUID> badgeIds) {
	}

	// --- the certificate to print (C6) ------------------------------------------------------------

	@Schema(description = "The badge on the certificate, in the language asked for (falling back like the badge list does)")
	public record CertificateBadge(@NotNull UUID id, @NotNull String name, String description, String icon,
			@NotNull Map<String, String> names, @NotNull Map<String, String> descriptions) {
	}

	@Schema(description = "The school on the certificate: the logo is absent when the school has none; the date is shown in timeZone and calendarCode (the school's own, never the browser's)")
	public record CertificateSchool(@NotNull UUID id, @NotNull String name, UUID logoMediaId, @NotNull String timeZone, @NotNull String calendarCode) {
	}

	@Schema(description = "The texts of the template in the language asked for: raw and absent (null) when the school wrote none; the client then uses its catalog's sentence")
	public record CertificateTexts(String headline, String presented, String closing) {
	}

	public record CertificateOptions(@NotNull boolean showLogo, @NotNull boolean showSchoolName, @NotNull boolean showBadgeIcon, @NotNull boolean showBadgeDescription,
			@NotNull boolean showDate) {
	}

	@Schema(description = "A signature block: the typed name, the title in the language asked for (absent when none) and the scanned signature's media id (art, purpose CERTIFICATE_ART; absent when none or no longer active)")
	public record CertificateSignature(@NotNull String name, String title, UUID artMediaId) {
	}

	@Schema(description = "The template that applies to this badge: its own when active, else the school's default, else the built-in one (id null: CLASSIC, GRAPE, A4 landscape, no art, logo and date on)")
	public record CertificateTemplateData(UUID id, @NotNull String design, @NotNull String palette, @NotNull String pageSize,
			@NotNull String orientation, @NotNull CertificateTexts texts, @NotNull CertificateOptions options,
			@Schema(description = "Media id of the background art (absent when none or inactive); ask for the LARGE variant when printing") UUID backgroundMediaId,
			@Schema(description = "Media id of the emblem art (absent when none or inactive); ask for the LARGE variant when printing") UUID emblemMediaId,
			@NotNull List<CertificateSignature> signatures) {
	}

	@Schema(description = "Everything the web needs to draw one certificate of an earned badge (no other call is needed)")
	public record CertificateView(@NotNull UUID studentId, @NotNull String studentName, @NotNull CertificateBadge badge,
			@NotNull Instant awardedAt, @NotNull CertificateSchool school,
			@Schema(description = "The language of the texts: the one asked for, else the viewer's when the school offers it, else the school's default") @NotNull String language,
			@Schema(description = "The school's content languages (the school's default first)") @NotNull List<String> languages,
			@NotNull CertificateTemplateData template) {
	}

	@Schema(description = "The certificates of every active student of a class who holds one badge (at most 200, by name)")
	public record ClassCertificates(@NotNull UUID classId, @NotNull UUID badgeId, @NotNull String language, @NotNull List<String> languages,
			@NotNull List<CertificateView> certificates, @NotNull @Schema(description = "True when the class has more holders than the 200 shown") boolean truncated) {
	}

}
