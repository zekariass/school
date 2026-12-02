package com.nemaz.school.idcards.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The request and answer records of the ID card API (M35). */
public final class IdCardModels {

	private IdCardModels() {
	}

	public enum SubjectType {

		STUDENT, STAFF

	}

	/** Why a card was ended (the credential's reason follows: LOST, REPLACED, LEFT_SCHOOL, SUSPECTED_COPY, OTHER). */
	public enum CardReason {

		LOST, DAMAGED, REPLACED, LEFT_SCHOOL, TRANSFERRED, SUSPECTED_COPY, OTHER

	}

	// --- templates ------------------------------------------------------------------------------

	@Schema(description = "A card template. The layout is a closed vocabulary (no free text): size, the fields shown, an accent from the theme tokens and whether the school's logo is shown")
	public record IdCardTemplateView(@NotNull UUID id, @NotNull SubjectType subjectType, @NotNull String name,
			@NotNull Map<String, Object> layout, @NotNull boolean showsPhoto, @NotNull boolean showsQr, @NotNull int validityMonths,
			@NotNull boolean active, @NotNull Instant createdAt) {
	}

	public record CreateIdCardTemplate(SubjectType subjectType,
			@Size(min = 1, max = 100, message = "validation.tooLong") String name,
			@Schema(description = "size (CR80), fields (NAME, CLASS, STUDENT_NUMBER, CARD_NO, VALID_UNTIL, SCHOOL_NAME, JOB_TITLE), accent (PRIMARY, ACCENT, NEUTRAL), showLogo; unknown keys are refused (400 idcard.template_invalid)") Map<String, Object> layout,
			Boolean showsPhoto, Boolean showsQr,
			@Schema(description = "Months a card is valid, 1 to 36 (default 12)") Integer validityMonths) {
	}

	public record UpdateIdCardTemplate(@Size(min = 1, max = 100, message = "validation.tooLong") String name, Map<String, Object> layout,
			Boolean showsPhoto, Boolean showsQr, Integer validityMonths, Boolean active) {
	}

	// --- cards ----------------------------------------------------------------------------------

	@Schema(description = "A card as the school, the student or a guardian sees it. Never the QR (it is in the answer of the issue only)")
	public record IdCardView(@NotNull UUID id, @NotNull SubjectType subjectType, UUID studentId, UUID staffId,
			@NotNull UUID schoolId, @NotNull String schoolName, @NotNull UUID templateId, @NotNull String cardNo,
			@NotNull String displayName, @Schema(description = "A student card: the school's student number, when the student has one") String studentNumber,
			@NotNull @Schema(description = "A student card: the names of the student's active classes") List<String> classNames,
			@Schema(description = "A staff card: the job title") String jobTitle,
			@Schema(description = "The photo (media purpose ID_PHOTO): show it with the media variants, never as a feed image") UUID photoMediaId,
			@NotNull @Schema(description = "ACTIVE, EXPIRED (past valid_until), REPLACED or REVOKED") String state,
			@NotNull @Schema(description = "True when the card carries a QR (its credential is checked at the scanner)") boolean hasQr,
			@NotNull Instant issuedAt, LocalDate validUntil, Instant printedAt, Instant revokedAt, String revokedReason) {
	}

	@Schema(description = "A new card. qrPayload is the bare token printed as the QR: it is in this answer ONLY (Cache-Control: no-store) and can never be read again. Null when the template shows no QR")
	public record IssuedIdCard(@NotNull IdCardView card, String qrPayload) {

		@Override
		public String toString() {
			return "IssuedIdCard[redacted]";
		}

	}

	public record IssueIdCardRequest(@Schema(description = "A template of the right subject type; default: the school's newest active one") UUID templateId,
			@Schema(description = "A READY media of purpose ID_PHOTO uploaded for this school; default: the person's previous photo") UUID photoMediaId) {
	}

	public record ReissueIdCardRequest(@Schema(description = "LOST, DAMAGED, REPLACED (default), SUSPECTED_COPY or OTHER") CardReason reason,
			UUID templateId, UUID photoMediaId) {
	}

	public record RevokeIdCardRequest(@NotNull(message = "validation.required") CardReason reason) {
	}

	public record SetIdCardPhotoRequest(@Schema(description = "A READY media of purpose ID_PHOTO; null removes the photo") UUID mediaId) {
	}

	@Schema(description = "Cards for a batch: the ACTIVE students of classId (and/or the listed studentIds, at most 500) without a live card get one; with replaceExisting the others get a new one and the old is revoked as REPLACED")
	public record IdCardSheetRequest(UUID classId, @Size(max = 500, message = "validation.tooLong") List<@NotNull UUID> studentIds,
			UUID templateId, Boolean replaceExisting) {
	}

	public record IdCardSheetItem(@NotNull UUID studentId, @NotNull IdCardView card, String qrPayload) {

		@Override
		public String toString() {
			return "IdCardSheetItem[redacted]";
		}

	}

	public record IdCardSheetSkip(@NotNull UUID studentId, @NotNull String reason) {
	}

	@Schema(description = "The cards of a batch with every qrPayload, once (Cache-Control: no-store). Print them together with the card data and keep nothing")
	public record IdCardSheet(@NotNull List<IdCardSheetItem> items, @NotNull List<IdCardSheetSkip> skipped) {

		@Override
		public String toString() {
			return "IdCardSheet[redacted]";
		}

	}

	public record IdCardPrintedRequest(@NotEmpty(message = "validation.required") @Size(max = 500, message = "validation.tooLong") List<@NotNull UUID> cardIds) {
	}

	public record IdCardPrintedResult(@NotNull int marked) {
	}

	// --- template layout ------------------------------------------------------------------------

	static final Set<String> SIZES = Set.of("CR80");

	static final Set<String> FIELDS = Set.of("NAME", "CLASS", "STUDENT_NUMBER", "CARD_NO", "VALID_UNTIL", "SCHOOL_NAME", "JOB_TITLE");

	static final Set<String> ACCENTS = Set.of("PRIMARY", "ACCENT", "NEUTRAL");

	/**
	 * Checks a layout against the closed vocabulary and fills in the defaults: no unknown key, no free text, no colour or URL (the
	 * accent is a theme token, the logo is the school's own branding). 400 {@code idcard.template_invalid}.
	 */
	static Map<String, Object> normalizeLayout(Map<String, Object> layout, SubjectType type) {
		Map<String, Object> given = (layout == null) ? Map.of() : layout;
		for (String key : given.keySet()) {
			if (!Set.of("size", "fields", "accent", "showLogo").contains(key)) {
				throw ApiException.badRequest("idcard.template_invalid");
			}
		}
		Map<String, Object> result = new LinkedHashMap<>();
		Object size = given.getOrDefault("size", "CR80");
		if (!(size instanceof String s) || !SIZES.contains(s)) {
			throw ApiException.badRequest("idcard.template_invalid");
		}
		result.put("size", size);
		Object fields = given.get("fields");
		List<String> list = new ArrayList<>();
		if (fields == null) {
			list.addAll((type == SubjectType.STAFF) ? List.of("NAME", "JOB_TITLE", "VALID_UNTIL")
					: List.of("NAME", "CLASS", "STUDENT_NUMBER", "VALID_UNTIL"));
		}
		else if (fields instanceof List<?> items && items.size() <= FIELDS.size()) {
			for (Object item : items) {
				if (!(item instanceof String f) || !FIELDS.contains(f) || list.contains(f)) {
					throw ApiException.badRequest("idcard.template_invalid");
				}
				list.add(f);
			}
		}
		else {
			throw ApiException.badRequest("idcard.template_invalid");
		}
		result.put("fields", list);
		Object accent = given.getOrDefault("accent", "PRIMARY");
		if (!(accent instanceof String a) || !ACCENTS.contains(a)) {
			throw ApiException.badRequest("idcard.template_invalid");
		}
		result.put("accent", accent);
		Object logo = given.getOrDefault("showLogo", Boolean.TRUE);
		if (!(logo instanceof Boolean)) {
			throw ApiException.badRequest("idcard.template_invalid");
		}
		result.put("showLogo", logo);
		return result;
	}

}
