package com.nemaz.school.media.application;

import com.nemaz.school.media.MediaKind;

/**
 * Object keys of an upload. A document (anything that is not an image) is uploaded by the client to {@code .../upload}, a key only
 * the presigned URL could write to, and the malware scan first copies it to {@code .../original}, the key the platform serves from
 * and that no client URL can overwrite, then scans the copy. Without that copy an uploader could replace the file through the
 * still valid PUT URL after the scan said clean (the URL lives ten minutes and can be used again). Images are always re-encoded
 * from the bytes read at processing time, so their original is never served and keeps the single key.
 */
final class MediaKeys {

	private static final String ORIGINAL = "/original";

	private static final String UPLOAD = "/upload";

	private MediaKeys() {
	}

	/** The key the client writes to: the final key for images, {@code .../upload} for everything else. */
	static String clientKey(MediaKind kind, String objectKey) {
		return (kind == MediaKind.IMAGE) ? objectKey : uploadKey(objectKey);
	}

	/** {@code .../{mediaId}/original} becomes {@code .../{mediaId}/upload}; a key without that ending is returned unchanged. */
	static String uploadKey(String objectKey) {
		return objectKey.endsWith(ORIGINAL)
				? objectKey.substring(0, objectKey.length() - ORIGINAL.length()) + UPLOAD : objectKey;
	}

}
