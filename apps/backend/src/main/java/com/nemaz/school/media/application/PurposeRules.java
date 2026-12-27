package com.nemaz.school.media.application;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.media.ContextType;
import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaPurpose;

/**
 * What each purpose accepts: the MIME types with their maximum size, and the kinds of object
 * it can belong to. This is the single table behind upload validation and
 * {@code GET /api/v1/media/policies}; adding a purpose's policy in its module is not enough
 * to use it until it has a row here.
 */
final class PurposeRules {

	static final long MB = 1024L * 1024L;

	static final long IMAGE_MAX = 10 * MB;

	static final long PDF_MAX = 25 * MB;

	static final long VIDEO_MAX = 100 * MB;

	static final long AUDIO_MAX = 50 * MB;

	/** Roster import files (CSV and XLSX); the importer enforces 20,000 rows on top. */
	static final long IMPORT_FILE_MAX = 10 * MB;

	/** Generated report exports (CSV); only the server writes them, so this is the ceiling of what a job may store. */
	static final long REPORT_EXPORT_MAX = 500 * MB;

	/** Accepted MIME types of a purpose with their size limit in bytes, and the allowed contexts. */
	record Rule(Set<ContextType> contexts, Map<String, Long> maxBytesByMimeType) {

		long maxBytes(String mimeType) {
			return this.maxBytesByMimeType.getOrDefault(mimeType, 0L);
		}

		boolean allows(String mimeType) {
			return this.maxBytesByMimeType.containsKey(mimeType);
		}

	}

	private static final Map<MediaPurpose, Rule> RULES = new EnumMap<>(MediaPurpose.class);

	static {
		Map<String, Long> images = mimeLimits(IMAGE_MAX, MimeCatalog.JPEG, MimeCatalog.PNG, MimeCatalog.WEBP);
		RULES.put(MediaPurpose.AVATAR, new Rule(Set.of(ContextType.USER), images));
		RULES.put(MediaPurpose.BRANDING, new Rule(Set.of(ContextType.SCHOOL, ContextType.ORGANIZATION), images));
		// A group class's image (M47): the tutor's own context, images only (re-encoded variants, like the listing photo).
		RULES.put(MediaPurpose.GROUP_CLASS, new Rule(Set.of(ContextType.USER), images));
		// Purposes of later milestones: limits are fixed now, their policies arrive with their modules.
		Set<ContextType> school = Set.of(ContextType.SCHOOL);
		Map<String, Long> imagesAndVideo = merge(images, mimeLimits(VIDEO_MAX, MimeCatalog.MP4, MimeCatalog.MOV, MimeCatalog.WEBM));
		Map<String, Long> imagesAndPdf = merge(images, mimeLimits(PDF_MAX, MimeCatalog.PDF));
		Map<String, Long> everything = merge(imagesAndVideo, mimeLimits(PDF_MAX, MimeCatalog.PDF));
		// Posts and stories: images only until video processing exists (Phase 3, M24); the rule is where video returns.
		Set<ContextType> schoolOrClass = Set.of(ContextType.SCHOOL, ContextType.CLASS);
		RULES.put(MediaPurpose.POST, new Rule(schoolOrClass, images));
		RULES.put(MediaPurpose.STORY, new Rule(schoolOrClass, images));
		// Messages: images only (re-encoded, never an original), uploaded into the conversation they will be sent in.
		RULES.put(MediaPurpose.MESSAGE, new Rule(Set.of(ContextType.CONVERSATION), images));
		// Portfolios (M12a): images and PDFs only. Audio and video are deferred: there is no audio type, and videos are stored
		// as uploaded (no re-encoding, no metadata stripping), which a child's portfolio must not rely on (rule book P1.3).
		RULES.put(MediaPurpose.PORTFOLIO, new Rule(school, imagesAndPdf));
		// Assignments (M17a): the policies are the assignments module's. A submission is a child's work: images and PDFs only, like a
		// portfolio (video is stored as uploaded, with its metadata, and is deferred), so SUBMISSION no longer lists video.
		RULES.put(MediaPurpose.SUBMISSION, new Rule(school, imagesAndPdf));
		RULES.put(MediaPurpose.ASSIGNMENT, new Rule(school, imagesAndPdf));
		// Digital library (M19): images, PDFs and audio. No hosted video (D33): a video is a link.
		RULES.put(MediaPurpose.LIBRARY, new Rule(school, merge(imagesAndPdf, mimeLimits(AUDIO_MAX, MimeCatalog.MP3, MimeCatalog.OGG,
				MimeCatalog.WAV))));
		RULES.put(MediaPurpose.COURSE, new Rule(school, everything));
		RULES.put(MediaPurpose.RECORDING, new Rule(school, mimeLimits(VIDEO_MAX, MimeCatalog.MP4, MimeCatalog.WEBM)));
		RULES.put(MediaPurpose.TRANSCRIPT, new Rule(school, mimeLimits(PDF_MAX, MimeCatalog.PDF)));
		RULES.put(MediaPurpose.VERIFICATION_DOC, new Rule(Set.of(ContextType.USER), imagesAndPdf));
		RULES.put(MediaPurpose.IMPORT_FILE, new Rule(school, mimeLimits(IMPORT_FILE_MAX, MimeCatalog.CSV,
				MimeCatalog.TEXT_PLAIN, MimeCatalog.MS_EXCEL, MimeCatalog.XLSX)));
		RULES.put(MediaPurpose.SAFEGUARDING, new Rule(school, imagesAndPdf));
		// ID card photos (M35): images only, re-encoded variants (never the original), uploaded for a school.
		RULES.put(MediaPurpose.ID_PHOTO, new Rule(school, images));
		// Certificate art (D75): the school's own background, emblem or signature images, re-encoded, plus a LARGE rendition for print.
		RULES.put(MediaPurpose.CERTIFICATE_ART, new Rule(school, images));
		RULES.put(MediaPurpose.REPORT, new Rule(school, mimeLimits(PDF_MAX, MimeCatalog.PDF)));
		// Report exports (U-34): CSV files the server writes itself (never uploaded), for a school or, for a platform report, a person.
		RULES.put(MediaPurpose.REPORT_EXPORT, new Rule(Set.of(ContextType.SCHOOL, ContextType.USER), mimeLimits(REPORT_EXPORT_MAX, MimeCatalog.CSV)));
	}

	private PurposeRules() {
	}

	/**
	 * Whether the file name fits the declared type. Only import files are checked: a CSV (any of its three types)
	 * must be named {@code .csv} and a workbook {@code .xlsx}, so {@code .xls} and {@code .xlsm} are refused even
	 * when sent as the Excel type.
	 */
	static boolean acceptsFilename(MediaPurpose purpose, String mimeType, String filename) {
		if (purpose != MediaPurpose.IMPORT_FILE) {
			return true;
		}
		String name = (filename == null) ? "" : filename.toLowerCase(java.util.Locale.ROOT).strip();
		return MimeCatalog.XLSX.equals(mimeType) ? name.endsWith(".xlsx") : name.endsWith(".csv");
	}

	static Rule of(MediaPurpose purpose) {
		return RULES.get(purpose);
	}

	static MediaKind kindOf(String mimeType) {
		return MimeCatalog.kind(mimeType);
	}

	private static Map<String, Long> mimeLimits(long max, String... mimeTypes) {
		Map<String, Long> map = new LinkedHashMap<>();
		for (String mime : mimeTypes) {
			map.put(mime, max);
		}
		return map;
	}

	private static Map<String, Long> merge(Map<String, Long> a, Map<String, Long> b) {
		Map<String, Long> map = new LinkedHashMap<>(a);
		map.putAll(b);
		return map;
	}

}
