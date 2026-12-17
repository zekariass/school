package com.nemaz.school.tutors.application;

import java.time.Clock;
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
import com.nemaz.school.billing.PlatformInvoices;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.subscriptions.TutorSubscriptions;
import com.nemaz.school.tutors.TutorListingChanged;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The tutors module's part of data governance (M21a rules, registered in M25).
 * <ul>
 * <li><b>Export</b> (the person as a tutor): their own profile (with delivery, rate and learners), subjects with their curriculum link,
 * languages, places (area ids and the neighbourhood names they typed), the weekly pattern, qualifications, and the state of each of their
 * verification requests with the status and reason code of each document (a reason code is what the tutor was told). Never the
 * reviewer's notes or identity, and never another person's data. The files themselves are not part of the archive; their ids are.</li>
 * <li><b>Erasure:</b> the profile, its subjects, languages, places, weekly pattern, qualifications, verification requests and documents are deleted, and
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

	private final TutorSubscriptions subscriptions;

	private final PlatformInvoices invoices;

	private final ListingEvents events;

	private final Clock clock;

	private final TutorContactService contacts;

	TutorDataSubject(JdbcClient jdbc, MediaService media, TutorSubscriptions subscriptions, PlatformInvoices invoices, ListingEvents events, Clock clock,
			TutorContactService contacts) {
		this.contacts = contacts;
		this.jdbc = jdbc;
		this.media = media;
		this.subscriptions = subscriptions;
		this.invoices = invoices;
		this.events = events;
		this.clock = clock;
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
				       listed_at, created_at, teaches_online, teaches_in_person, service_radius_km, age_groups, rate_from_minor, rate_unit, currency_code,
				       accepting_learners from tutor_profiles where user_id = :id""")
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
				row.put("teachesOnline", rs.getBoolean("teaches_online"));
				row.put("teachesInPerson", rs.getBoolean("teaches_in_person"));
				put(row, "serviceRadiusKm", rs.getObject("service_radius_km"));
				if (rs.getArray("age_groups") != null) {
					row.put("ageGroups", java.util.Arrays.asList((Object[]) rs.getArray("age_groups").getArray()));
				}
				put(row, "rateFromMinor", rs.getObject("rate_from_minor"));
				put(row, "rateUnit", rs.getString("rate_unit"));
				put(row, "rateCurrency", (rs.getString("currency_code") == null) ? null : rs.getString("currency_code").trim());
				row.put("acceptingLearners", rs.getBoolean("accepting_learners"));
				return row;
			})
			.optional()
			.orElse(null);
		// the tutors this person saved (as a family): ids and when, nothing about the tutor
		List<Map<String, Object>> saved = this.jdbc.sql("select tutor_id, created_at from tutor_saves where user_id = :id order by created_at, tutor_id")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("tutorId", rs.getObject("tutor_id").toString());
				row.put("savedAt", instant(rs, "created_at"));
				return row;
			})
			.list();
		if (profile == null) {
			return saved.isEmpty() ? ExportSection.empty(module()) : new ExportSection(module(), Map.of("savedTutors", saved));
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("profile", profile);
		if (!saved.isEmpty()) {
			data.put("savedTutors", saved);
		}
		// M44: the services (what the tutor wrote and priced) and the days off
		data.put("services", this.jdbc.sql("""
				select s.id, s.delivery_mode, s.media_format, s.description, s.status, s.age_groups, s.min_notice_hours, s.booking_horizon_days,
				       s.buffer_minutes, s.travel_note from tutor_services s where s.tutor_id = :id order by s.delivery_mode, s.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				UUID serviceId = (UUID) rs.getObject("id");
				row.put("deliveryMode", rs.getString("delivery_mode"));
				put(row, "mediaFormat", rs.getString("media_format"));
				put(row, "description", rs.getString("description"));
				row.put("status", rs.getString("status"));
				if (rs.getArray("age_groups") != null) {
					row.put("ageGroups", java.util.Arrays.asList((Object[]) rs.getArray("age_groups").getArray()));
				}
				row.put("minNoticeHours", rs.getInt("min_notice_hours"));
				row.put("bookingHorizonDays", rs.getInt("booking_horizon_days"));
				row.put("bufferMinutes", rs.getInt("buffer_minutes"));
				put(row, "travelDescription", rs.getString("travel_note"));
				row.put("prices", this.jdbc.sql("select duration_minutes, price_minor, currency_code from tutor_service_prices where service_id = :s order by duration_minutes")
					.param("s", serviceId)
					.query((r, n) -> {
						Map<String, Object> price = new LinkedHashMap<>();
						price.put("durationMinutes", r.getInt("duration_minutes"));
						price.put("priceMinor", r.getLong("price_minor"));
						price.put("currency", r.getString("currency_code").trim());
						return price;
					})
					.list());
				return row;
			})
			.list());
		data.put("timeOff", this.jdbc.sql("select starts_on, ends_on, start_time, end_time, time_zone from tutor_availability_exceptions where tutor_id = :id order by starts_on, id")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("startsOn", rs.getString("starts_on"));
				row.put("endsOn", rs.getString("ends_on"));
				put(row, "startTime", rs.getString("start_time"));
				put(row, "endTime", rs.getString("end_time"));
				row.put("timeZone", rs.getString("time_zone"));
				return row;
			})
			.list());
		data.put("subjects", this.jdbc.sql("select subject_name from tutor_subjects where tutor_id = :id order by lower(subject_name)")
			.param("id", id)
			.query(String.class)
			.list());
		// the curriculum link and level range of each subject (ids), the places (area ids and the neighbourhood the tutor typed) and the weekly pattern
		data.put("subjectLinks", this.jdbc.sql("""
				select subject_name, curriculum_subject_id, level_from_id, level_to_id from tutor_subjects
				 where tutor_id = :id and curriculum_version_id is not null order by lower(subject_name)""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("subject", rs.getString("subject_name"));
				put(row, "curriculumSubjectId", rs.getObject("curriculum_subject_id"));
				put(row, "levelFromId", rs.getObject("level_from_id"));
				put(row, "levelToId", rs.getObject("level_to_id"));
				return row;
			})
			.list());
		data.put("locations", this.jdbc.sql("select administrative_area_id, neighbourhood, is_primary from tutor_locations where tutor_id = :id order by is_primary desc, created_at, id")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("areaId", rs.getObject("administrative_area_id").toString());
				put(row, "neighbourhood", rs.getString("neighbourhood"));
				row.put("primary", rs.getBoolean("is_primary"));
				return row;
			})
			.list());
		data.put("availability", this.jdbc.sql("select day_of_week, start_time, end_time, timezone, is_active from tutor_availability where tutor_id = :id order by day_of_week, start_time")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("dayOfWeek", rs.getInt("day_of_week"));
				row.put("start", rs.getString("start_time"));
				row.put("end", rs.getString("end_time"));
				row.put("timeZone", rs.getString("timezone"));
				row.put("active", rs.getBoolean("is_active"));
				return row;
			})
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
					select q.code, d.media_id, d.status, d.reason_code, d.issued_on, d.expires_on from tutor_verification_documents d
					  join verification_requirements q on q.id = d.requirement_id where d.request_id = :id order by q.code""")
				.param("id", request)
				.query((rs, i) -> {
					Map<String, Object> d = new LinkedHashMap<>();
					d.put("requirement", rs.getString("code"));
					d.put("mediaId", rs.getObject("media_id").toString());
					d.put("status", rs.getString("status"));
					put(d, "reasonCode", rs.getString("reason_code"));
					put(d, "issuedOn", (rs.getDate("issued_on") != null) ? rs.getDate("issued_on").toLocalDate().toString() : null);
					put(d, "expiresOn", (rs.getDate("expires_on") != null) ? rs.getDate("expires_on").toLocalDate().toString() : null);
					return d;
				})
				.list());
			requests.add(row);
		}
		data.put("verificationRequests", requests);
		data.put("listingSubscriptions", this.jdbc.sql("""
				select s.status, s.current_period_start, s.current_period_end, s.trial_ends_at, s.grace_ends_at, s.created_at, p.code as plan
				  from subscriptions s join subscription_plans p on p.id = s.plan_id
				 where s.subscriber_type = 'TUTOR' and s.tutor_id = :id order by s.created_at, s.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("plan", rs.getString("plan"));
				row.put("status", rs.getString("status"));
				put(row, "periodStart", instant(rs, "current_period_start"));
				put(row, "periodEnd", instant(rs, "current_period_end"));
				put(row, "trialEndsAt", instant(rs, "trial_ends_at"));
				put(row, "shownUntil", instant(rs, "grace_ends_at"));
				row.put("startedAt", instant(rs, "created_at"));
				return row;
			})
			.list());
		data.put("listingInvoices", this.jdbc.sql("""
				select i.invoice_no, i.status, i.period_start, i.period_end, i.currency_code, i.amount_minor, i.promotional, i.issued_at, i.due_date, i.paid_at,
				       i.paid_payment_id, i.void_reason_code
				  from platform_invoices i where i.subscriber_type = 'TUTOR' and i.tutor_id = :id order by i.issued_at, i.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("invoiceNo", rs.getString("invoice_no"));
				row.put("status", rs.getString("status"));
				row.put("periodStart", rs.getDate("period_start").toString());
				row.put("periodEnd", rs.getDate("period_end").toString());
				row.put("currency", rs.getString("currency_code").trim());
				row.put("amountMinor", rs.getLong("amount_minor"));
				row.put("promotional", rs.getBoolean("promotional"));
				row.put("issuedAt", instant(rs, "issued_at"));
				row.put("dueDate", rs.getDate("due_date").toString());
				put(row, "paidAt", instant(rs, "paid_at"));
				put(row, "paymentId", rs.getObject("paid_payment_id"));
				put(row, "voidReason", rs.getString("void_reason_code"));
				return row;
			})
			.list());
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		// the tutors this person saved as a family go first, with or without a profile (the tutor's own side cascades with the profile)
		boolean savedRemoved = this.jdbc.sql("delete from tutor_saves where user_id = :id").param("id", id).update() > 0;
		String status = this.jdbc.sql("select verification_status from tutor_profiles where user_id = :id for update")
			.param("id", id)
			.query(String.class)
			.optional()
			.orElse(null);
		if (status == null) {
			// no profile: only loose uploads can be left (a file uploaded and never attached)
			return ErasureResult.of(discardFiles(id, Set.of()) || savedRemoved, Set.of());
		}
		// M27a: evidence of a moderation case about the tutor (a listing suspended by a case, a case still held or standing) is kept
		if (this.contacts.evidenceHeld(id)) {
			return ErasureResult.retained(Set.of(RetainedReason.MODERATION_EVIDENCE));
		}
		if ("SUSPENDED".equals(status)) {
			return ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD));
		}
		Set<UUID> files = new LinkedHashSet<>();
		files.addAll(this.jdbc.sql("select photo_media_id from tutor_profiles where user_id = :id and photo_media_id is not null").param("id", id).query(UUID.class).list());
		// the listing subscription: the live run ends and an open invoice is void; paid invoices and the runs stay as accounting records,
		// with no link to the person (the foreign keys set the tutor to null with the profile)
		this.subscriptions.cancelLive(id, this.clock.instant());
		this.invoices.voidOpen("TUTOR", id, "ERASED");
		// M49: what operations did to the tutor's runs stays as a record without the person or the operator's words about them
		this.jdbc.sql("update tutor_listing_actions set tutor_id = null, note = null where tutor_id = :id").param("id", id).update();
		this.jdbc.sql("delete from tutor_verification_requests where tutor_id = :id").param("id", id).update();
		this.jdbc.sql("delete from tutor_qualifications where tutor_id = :id returning document_media_id").param("id", id).query(UUID.class).list().stream()
			.filter(java.util.Objects::nonNull).forEach(files::add);
		this.jdbc.sql("delete from tutor_profiles where user_id = :id").param("id", id).update();
		this.events.changed(id, TutorListingChanged.Reason.ERASED);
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

	private static String instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
		return (rs.getTimestamp(column) != null) ? rs.getTimestamp(column).toInstant().toString() : null;
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, (value instanceof UUID) ? value.toString() : value);
		}
	}

}
