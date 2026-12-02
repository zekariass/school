package com.nemaz.school.tutors.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.media.MediaService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The tutors module's part of data governance (M21a rules, registered in M25).
 * <ul>
 * <li><b>Export</b> (the person as a tutor): their own profile, subjects, languages, qualifications, and the state of each of their
 * verification requests with the status and reason code of each document (a reason code is what the tutor was told). Never the
 * reviewer's notes or identity, and never another person's data. The files themselves are not part of the archive; their ids are.</li>
 * <li><b>Erasure:</b> the profile, its subjects, languages, qualifications, verification requests and documents are deleted, and
 * every file of purpose {@code VERIFICATION_DOC} of the account and the listing photo are discarded (a file under a media legal
 * hold is never discarded by {@link MediaService#discard}). <b>A SUSPENDED tutor's records are kept</b> (LEGAL_RECORD): the
 * suspension is the platform's decision about the person, and erasing it would let the account list again; an operator decides
 * (the request ends PARTIALLY_COMPLETED). Legal holds on the person are checked by governance before any hook runs.</li>
 * </ul>
 */
@Component
class TutorDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final MediaService media;

	TutorDataSubject(JdbcClient jdbc, MediaService media) {
		this.jdbc = jdbc;
		this.media = media;
	}

	@Override
	public String module() {
		return "tutors";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		Map<String, Object> profile = this.jdbc.sql("""
				select country_code, headline, bio, years_experience, photo_media_id, adult_confirmed_at, verification_status, verified_at, listing_status,
				       listed_at, created_at from tutor_profiles where user_id = :id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("countryCode", rs.getString("country_code").trim());
				put(row, "headline", rs.getString("headline"));
				put(row, "bio", rs.getString("bio"));
				put(row, "yearsExperience", rs.getObject("years_experience"));
				put(row, "photoMediaId", rs.getObject("photo_media_id"));
				put(row, "adultConfirmedAt", rs.getTimestamp("adult_confirmed_at").toInstant().toString());
				row.put("verificationStatus", rs.getString("verification_status"));
				put(row, "verifiedAt", (rs.getTimestamp("verified_at") != null) ? rs.getTimestamp("verified_at").toInstant().toString() : null);
				row.put("listingStatus", rs.getString("listing_status"));
				put(row, "listedAt", (rs.getTimestamp("listed_at") != null) ? rs.getTimestamp("listed_at").toInstant().toString() : null);
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.optional()
			.orElse(null);
		if (profile == null) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("profile", profile);
		data.put("subjects", this.jdbc.sql("select subject_name from tutor_subjects where tutor_id = :id order by lower(subject_name)")
			.param("id", id)
			.query(String.class)
			.list());
		data.put("languages", this.jdbc.sql("select language_code, proficiency from tutor_languages where tutor_id = :id order by language_code")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("languageCode", rs.getString("language_code"));
				row.put("proficiency", rs.getString("proficiency"));
				return row;
			})
			.list());
		data.put("qualifications", this.jdbc.sql("""
				select id, qualification_type, title, institution, year_awarded, document_media_id, verification_status, reason_code
				  from tutor_qualifications where tutor_id = :id order by created_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("type", rs.getString("qualification_type"));
				row.put("title", rs.getString("title"));
				put(row, "institution", rs.getString("institution"));
				put(row, "yearAwarded", rs.getObject("year_awarded"));
				put(row, "documentMediaId", rs.getObject("document_media_id"));
				row.put("status", rs.getString("verification_status"));
				put(row, "reasonCode", rs.getString("reason_code"));
				return row;
			})
			.list());
		List<Map<String, Object>> requests = new ArrayList<>();
		for (UUID request : this.jdbc.sql("select id from tutor_verification_requests where tutor_id = :id order by created_at, id").param("id", id).query(UUID.class)
			.list()) {
			Map<String, Object> row = this.jdbc.sql("select status, origin, submitted_at, reviewed_at, reason_code from tutor_verification_requests where id = :id")
				.param("id", request)
				.query((rs, i) -> {
					Map<String, Object> r = new LinkedHashMap<>();
					r.put("requestId", request.toString());
					r.put("status", rs.getString("status"));
					r.put("origin", rs.getString("origin"));
					put(r, "submittedAt", (rs.getTimestamp("submitted_at") != null) ? rs.getTimestamp("submitted_at").toInstant().toString() : null);
					put(r, "reviewedAt", (rs.getTimestamp("reviewed_at") != null) ? rs.getTimestamp("reviewed_at").toInstant().toString() : null);
					put(r, "reasonCode", rs.getString("reason_code"));
					return r;
				})
				.single();
			row.put("documents", this.jdbc.sql("""
					select q.code, d.media_id, d.status, d.reason_code from tutor_verification_documents d
					  join verification_requirements q on q.id = d.requirement_id where d.request_id = :id order by q.code""")
				.param("id", request)
				.query((rs, i) -> {
					Map<String, Object> d = new LinkedHashMap<>();
					d.put("requirement", rs.getString("code"));
					d.put("mediaId", rs.getObject("media_id").toString());
					d.put("status", rs.getString("status"));
					put(d, "reasonCode", rs.getString("reason_code"));
					return d;
				})
				.list());
			requests.add(row);
		}
		data.put("verificationRequests", requests);
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		String status = this.jdbc.sql("select verification_status from tutor_profiles where user_id = :id for update")
			.param("id", id)
			.query(String.class)
			.optional()
			.orElse(null);
		if (status == null) {
			// no profile: only loose uploads can be left (a file uploaded and never attached)
			return ErasureResult.of(discardFiles(id, Set.of()), Set.of());
		}
		if ("SUSPENDED".equals(status)) {
			return ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD));
		}
		Set<UUID> files = new LinkedHashSet<>();
		files.addAll(this.jdbc.sql("select photo_media_id from tutor_profiles where user_id = :id and photo_media_id is not null").param("id", id).query(UUID.class).list());
		this.jdbc.sql("delete from tutor_verification_requests where tutor_id = :id").param("id", id).update();
		this.jdbc.sql("delete from tutor_qualifications where tutor_id = :id returning document_media_id").param("id", id).query(UUID.class).list().stream()
			.filter(java.util.Objects::nonNull).forEach(files::add);
		this.jdbc.sql("delete from tutor_profiles where user_id = :id").param("id", id).update();
		discardFiles(id, files);
		return ErasureResult.erased();
	}

	/** Discards the given files and every other file of the person's verification uploads; whether there was anything. */
	private boolean discardFiles(UUID userId, Set<UUID> known) {
		Set<UUID> files = new LinkedHashSet<>(known);
		files.addAll(this.jdbc.sql("select id from media where owner_id = :id and purpose = 'VERIFICATION_DOC' and status <> 'DELETED'").param("id", userId)
			.query(UUID.class).list());
		files.forEach(this.media::discard);
		return !files.isEmpty();
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, (value instanceof UUID) ? value.toString() : value);
		}
	}

}
