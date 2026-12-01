package com.nemaz.school.media.domain;

import java.util.regex.Pattern;

/**
 * The answer of a {@link MalwareScanner}: CLEAN, INFECTED with the signature as a short code (never the scanner's raw text), or
 * ERROR (the scanner was unreachable, too slow, refused the size or answered something unexpected). ERROR is never a pass: the
 * media module keeps the file unreadable and retries or quarantines it.
 *
 * @param signature for INFECTED, a code of at most 64 characters from {@code [A-Za-z0-9._-]}
 * @param errorCode for ERROR, a short snake_case code (for logs and audit; never scanner output)
 * @param retryable for ERROR, whether trying again can help (a size limit or a content mismatch cannot)
 */
public record ScanResult(Verdict verdict, String signature, String errorCode, boolean retryable) {

	public enum Verdict {

		CLEAN, INFECTED, ERROR

	}

	static final int MAX_SIGNATURE = 64;

	private static final Pattern UNSAFE = Pattern.compile("[^A-Za-z0-9._-]");

	public static ScanResult clean() {
		return new ScanResult(Verdict.CLEAN, null, null, false);
	}

	/** The signature is reduced to the allowed characters and length; a blank one becomes {@code unknown}. */
	public static ScanResult infected(String signature) {
		return new ScanResult(Verdict.INFECTED, signatureCode(signature), null, false);
	}

	public static ScanResult error(String errorCode, boolean retryable) {
		return new ScanResult(Verdict.ERROR, null, errorCode, retryable);
	}

	/** Turns whatever the scanner called the malware into a short code that is safe to store, log and audit. */
	static String signatureCode(String raw) {
		String code = (raw == null) ? "" : UNSAFE.matcher(raw.strip()).replaceAll("_");
		if (code.length() > MAX_SIGNATURE) {
			code = code.substring(0, MAX_SIGNATURE);
		}
		return code.isBlank() ? "unknown" : code;
	}

	public boolean isClean() {
		return this.verdict == Verdict.CLEAN;
	}

}
