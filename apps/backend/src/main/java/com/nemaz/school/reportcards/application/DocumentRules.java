package com.nemaz.school.reportcards.application;

import java.util.UUID;

import com.nemaz.school.reportcards.application.DocumentModels.DocumentStatus;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentType;

/**
 * What a document's own state allows, used both by the actions ({@link DocumentService}) and by the {@code can} flags of the
 * registry ({@link DocumentQueries}), so that they cannot disagree. Permissions are {@link DocumentAccess}'s.
 */
final class DocumentRules {

	private DocumentRules() {
	}

	static boolean signable(DocumentStatus status) {
		return status == DocumentStatus.PENDING_SIGNATURE;
	}

	/** The second person is neither the preparer nor the student. */
	static boolean secondPerson(UUID userId, UUID preparedBy, UUID studentId) {
		return !userId.equals(preparedBy) && !userId.equals(studentId);
	}

	static boolean cancellable(DocumentStatus status) {
		return status == DocumentStatus.PENDING_SIGNATURE;
	}

	static boolean revocable(DocumentStatus status) {
		return status == DocumentStatus.ISSUED || status == DocumentStatus.SUPERSEDED;
	}

	static boolean previewable(DocumentStatus status) {
		return status == DocumentStatus.PENDING_SIGNATURE || status == DocumentStatus.ISSUED;
	}

	static boolean printable(DocumentStatus status) {
		return status == DocumentStatus.ISSUED;
	}

	/** A new document may take its place: a class run with {@code replace} also drops a waiting card, a transcript only an issued one. */
	static boolean replaceable(DocumentType type, DocumentStatus status) {
		return status == DocumentStatus.ISSUED || (type == DocumentType.REPORT_CARD && status == DocumentStatus.PENDING_SIGNATURE);
	}

}
