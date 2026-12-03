package com.nemaz.school.reportcards.application;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentType;
import com.nemaz.school.reportcards.application.DocumentModels.Verification;
import com.nemaz.school.reportcards.application.DocumentModels.VerificationStatus;
import com.nemaz.school.system.RateLimiter;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The public check of a printed document. It never looks at who asks. It answers the kind of document, the school's name, the
 * date of issue and whether the document is still valid, and nothing about the student. An unknown token and a malformed one get
 * the same answer. Limits (all failing closed): per client address, per start of a token, and per address for answers that found
 * nothing, so that guessing is stopped long before 128 random bits could matter.
 */
@Service
public class VerificationService {

	private static final String LIMITED = "reportcards.verify_rate_limited";

	private static final Verification UNKNOWN = new Verification(VerificationStatus.UNKNOWN, null, null, null);

	/** Hashed in place of anything that is not shaped like a token, so that both take the same path. */
	private static final String PLACEHOLDER = "----------------------";

	private final JdbcClient jdbc;

	private final DocumentKeys keys;

	private final RateLimiter limiter;

	private final DocumentsProperties properties;

	VerificationService(JdbcClient jdbc, DocumentKeys keys, RateLimiter limiter, DocumentsProperties properties) {
		this.jdbc = jdbc;
		this.keys = keys;
		this.limiter = limiter;
		this.properties = properties;
	}

	private record Found(String hash, String status, DocumentType type, String school, java.time.LocalDate issuedOn) {
	}

	@Transactional(readOnly = true)
	public Verification verify(String token) {
		String ip = ClientRequests.addressBucket(ClientRequests.ip());
		String address = (ip != null) ? ip : "unknown";
		DocumentsProperties.Verify limits = this.properties.verify();
		this.limiter.consume("document-verify-address", address, limits.perMinute(), Duration.ofMinutes(1), LIMITED, RateLimiter.FailureMode.CLOSED);
		this.limiter.check("document-verify-failures", address, limits.failuresPerMinute(), Duration.ofMinutes(1), LIMITED,
				RateLimiter.FailureMode.CLOSED);
		boolean wellFormed = DocumentKeys.wellFormed(token);
		String candidate = wellFormed ? token : PLACEHOLDER;
		// only for token-shaped values: malformed ones must not share one bucket, or they would be answered differently once it is full
		if (wellFormed) {
			this.limiter.consume("document-verify-prefix", token.substring(0, 6), limits.perPrefix(), Duration.ofMinutes(10), LIMITED,
					RateLimiter.FailureMode.CLOSED);
		}

		Map<String, String> hashes = this.keys.candidates(candidate);
		Found found = null;
		if (!hashes.isEmpty()) {
			List<Found> rows = this.jdbc.sql("""
					select d.verification_hash, d.status, d.document_type, s.name, d.issued_on from school_documents d
					join schools s on s.id = d.school_id where d.verification_hash in (:hashes)""")
				.param("hashes", hashes.keySet())
				.query((rs, i) -> new Found(rs.getString("verification_hash"), rs.getString("status"),
						DocumentType.valueOf(rs.getString("document_type")), rs.getString("name"), rs.getDate("issued_on").toLocalDate()))
				.list();
			for (Found row : rows) {
				if (wellFormed && hashes.keySet().stream().anyMatch((hash) -> DocumentKeys.same(hash, row.hash()))) {
					found = row;
				}
			}
		}
		if (found == null) {
			this.limiter.consume("document-verify-failures", address, limits.failuresPerMinute(), Duration.ofMinutes(1), LIMITED,
				RateLimiter.FailureMode.CLOSED);
			return UNKNOWN;
		}
		VerificationStatus status = switch (found.status()) {
			case "ISSUED" -> VerificationStatus.VALID;
			case "SUPERSEDED" -> VerificationStatus.SUPERSEDED;
			default -> VerificationStatus.REVOKED;
		};
		return new Verification(status, found.type(), found.school(), found.issuedOn());
	}

}
