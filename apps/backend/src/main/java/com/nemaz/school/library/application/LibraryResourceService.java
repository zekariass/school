package com.nemaz.school.library.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.library.application.LibraryModels.AccessRequest;
import com.nemaz.school.library.application.LibraryModels.ObjectivesRequest;
import com.nemaz.school.library.application.LibraryModels.ResourceRequest;
import com.nemaz.school.library.application.LibraryModels.ResourceUpdate;
import com.nemaz.school.library.application.LibraryModels.ResourceView;
import com.nemaz.school.library.application.LibraryModels.RuleRequest;
import com.nemaz.school.library.application.LibraryModels.RuleView;
import com.nemaz.school.library.application.LibraryModels.TakedownRequest;
import com.nemaz.school.library.application.LibraryRows.ResourceRow;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaInfo;
import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes of the library: resources, their access rules, the status moves and the curriculum tags. Rules every change keeps:
 * <ul>
 * <li><b>Rights and licence (spec section 35):</b> a resource is published only with a known licence and the attestation of the
 * person who may share it (who and when are stored); changing the file, the link or the licence of a published resource needs the
 * attestation again. Only an open licence (OWNED, CC_*, PUBLIC_DOMAIN) can make a file downloadable or give it a PUBLIC rule.</li>
 * <li><b>No hosted video (D33):</b> a VIDEO or LINK resource is a link; files are images, PDFs and audio of purpose LIBRARY,
 * READY (so scanned) at the moment they are attached, and a file belongs to one resource. An audio file is streamed from its
 * original, so it needs a licence that allows copies.</li>
 * <li><b>Who may address what:</b> staff share with the classes they teach and the grades of those classes; the school's library
 * managers also share with the whole school, individual people and the public. A school's manager-only rules are not changed by a
 * teacher.</li>
 * <li><b>A resource held by a moderation case</b> is not editable by its creator, and deleting one keeps its file and tags
 * (evidence hold).</li>
 * </ul>
 * Titles, descriptions and links are never put in audit rows, events or logs.
 */
@Service
public class LibraryResourceService {

	private final JdbcClient jdbc;

	private final Clock clock;

	private final AuditLog audit;

	private final MediaService media;

	private final LibraryAccess access;

	private final LibraryVisibility visibility;

	private final LibraryResourceQueries queries;

	private final ClassAccess classes;

	private final CurriculumTagging tagging;

	LibraryResourceService(JdbcClient jdbc, Clock clock, AuditLog audit, MediaService media, LibraryAccess access, LibraryVisibility visibility,
			LibraryResourceQueries queries, ClassAccess classes, CurriculumTagging tagging) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.audit = audit;
		this.media = media;
		this.access = access;
		this.visibility = visibility;
		this.queries = queries;
		this.classes = classes;
		this.tagging = tagging;
	}

	/** The editable fields of a resource while a change is validated. */
	private static final class Draft {

		String title;

		String description;

		String resourceType;

		UUID mediaId;

		String externalUrl;

		String languageCode;

		UUID gradeLevelId;

		UUID subjectId;

		UUID categoryId;

		String authorName;

		String publisher;

		String isbn;

		String licenseType = "UNKNOWN";

		String licenseDetails;

		boolean downloadable;

		static Draft of(ResourceRow row) {
			Draft d = new Draft();
			d.title = row.title();
			d.description = row.description();
			d.resourceType = row.resourceType();
			d.mediaId = row.mediaId();
			d.externalUrl = row.externalUrl();
			d.languageCode = row.languageCode();
			d.gradeLevelId = row.gradeLevelId();
			d.subjectId = row.subjectId();
			d.categoryId = row.categoryId();
			d.authorName = row.authorName();
			d.publisher = row.publisher();
			d.isbn = row.isbn();
			d.licenseType = row.licenseType();
			d.licenseDetails = row.licenseDetails();
			d.downloadable = row.downloadable();
			return d;
		}

	}

	// ---------------------------------------------------------------------------------------------------------------
	// create and update

	@Transactional
	public ResourceView create(CurrentUser user, UUID schoolId, ResourceRequest r) {
		this.access.requireContributor(user, schoolId);
		boolean manager = this.access.manager(user, schoolId);
		String ownerType = (r.ownerType() == null) ? (manager ? "SCHOOL" : "TEACHER") : r.ownerType().trim().toUpperCase(Locale.ROOT);
		if (!Set.of("SCHOOL", "TEACHER").contains(ownerType)) {
			throw ApiException.unprocessable("library.owner_type_invalid");
		}
		if ("SCHOOL".equals(ownerType) && !manager) {
			throw ApiException.forbidden("library.owner_type_denied");
		}
		Draft d = new Draft();
		d.title = LibraryRules.title(r.title());
		d.description = LibraryRules.description(r.description());
		d.resourceType = LibraryRules.resourceType(r.resourceType());
		d.mediaId = r.mediaId();
		d.externalUrl = (r.externalUrl() == null) ? null : LibraryRules.externalUrl(r.externalUrl());
		d.languageCode = (r.languageCode() == null || r.languageCode().isBlank()) ? null : r.languageCode().trim();
		d.gradeLevelId = r.gradeLevelId();
		d.subjectId = r.subjectId();
		d.categoryId = r.categoryId();
		d.authorName = LibraryRules.shortText(r.authorName());
		d.publisher = LibraryRules.shortText(r.publisher());
		d.isbn = LibraryRules.isbn(r.isbn());
		d.licenseType = LibraryRules.licenseType(r.licenseType());
		d.licenseDetails = LibraryRules.licenseDetails(r.licenseDetails());
		d.downloadable = Boolean.TRUE.equals(r.downloadable());
		UUID id = Ids.newId();
		MediaKind kind = attach(user, schoolId, id, d.mediaId);
		validate(d, schoolId, kind);
		boolean attest = Boolean.TRUE.equals(r.rightsConfirmed());
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				insert into library_resources (id, school_id, owner_type, title, description, resource_type, media_id, external_url,
				       language_code, grade_level_id, subject_id, category_id, author_name, publisher, isbn, license_type,
				       license_details, rights_confirmed_by, rights_confirmed_at, is_downloadable, status, created_by,
				       created_at, updated_at)
				values (:id, :school, :owner, :title, :description, :type, :media, :url, :language, :grade, :subject, :category,
				        :author, :publisher, :isbn, :license, :details, :by, :at, :downloadable, 'DRAFT', :user, :now, :now)""")
			.param("id", id)
			.param("school", schoolId)
			.param("owner", ownerType)
			.param("title", d.title)
			.param("description", d.description)
			.param("type", d.resourceType)
			.param("media", d.mediaId)
			.param("url", d.externalUrl)
			.param("language", d.languageCode)
			.param("grade", d.gradeLevelId)
			.param("subject", d.subjectId)
			.param("category", d.categoryId)
			.param("author", d.authorName)
			.param("publisher", d.publisher)
			.param("isbn", d.isbn)
			.param("license", d.licenseType)
			.param("details", d.licenseDetails)
			.param("by", attest ? user.userId() : null)
			.param("at", attest ? now : null)
			.param("downloadable", d.downloadable)
			.param("user", user.userId())
			.param("now", now)
			.update();
		this.audit.record(AuditEntry.of("library.resource.create", AuditOutcome.SUCCESS)
			.target("library_resource", id)
			.school(schoolId)
			.metadata("resourceType", d.resourceType)
			.metadata("ownerType", ownerType)
			.metadata("hasFile", d.mediaId != null)
			.metadata("license", d.licenseType));
		return this.queries.viewOf(user, require(id));
	}

	@Transactional
	public ResourceView update(CurrentUser user, UUID schoolId, UUID resourceId, ResourceUpdate u) {
		ResourceRow row = loadEditable(user, schoolId, resourceId);
		if (u.expectedVersion() != null && u.expectedVersion() != row.version()) {
			throw ApiException.conflict("library.version_conflict");
		}
		Set<String> clear = LibraryRules.clearSet(u.clear());
		Draft d = Draft.of(row);
		if (u.title() != null) {
			d.title = LibraryRules.title(u.title());
		}
		if (u.resourceType() != null) {
			d.resourceType = LibraryRules.resourceType(u.resourceType());
		}
		if (u.description() != null) {
			d.description = LibraryRules.description(u.description());
		}
		if (u.languageCode() != null) {
			d.languageCode = u.languageCode().isBlank() ? null : u.languageCode().trim();
		}
		if (u.gradeLevelId() != null) {
			d.gradeLevelId = u.gradeLevelId();
		}
		if (u.subjectId() != null) {
			d.subjectId = u.subjectId();
		}
		if (u.categoryId() != null) {
			d.categoryId = u.categoryId();
		}
		if (u.authorName() != null) {
			d.authorName = LibraryRules.shortText(u.authorName());
		}
		if (u.publisher() != null) {
			d.publisher = LibraryRules.shortText(u.publisher());
		}
		if (u.isbn() != null) {
			d.isbn = LibraryRules.isbn(u.isbn());
		}
		if (u.licenseType() != null) {
			d.licenseType = LibraryRules.licenseType(u.licenseType());
		}
		if (u.licenseDetails() != null) {
			d.licenseDetails = LibraryRules.licenseDetails(u.licenseDetails());
		}
		if (u.downloadable() != null) {
			d.downloadable = u.downloadable();
		}
		if (u.mediaId() != null && u.externalUrl() != null) {
			throw ApiException.unprocessable("library.content_conflict");
		}
		if (u.mediaId() != null) {
			d.mediaId = u.mediaId();
			d.externalUrl = null;
		}
		if (u.externalUrl() != null) {
			d.externalUrl = LibraryRules.externalUrl(u.externalUrl());
			d.mediaId = null;
		}
		for (String field : clear) {
			switch (field) {
				case "gradeLevelId" -> d.gradeLevelId = null;
				case "subjectId" -> d.subjectId = null;
				case "categoryId" -> d.categoryId = null;
				case "languageCode" -> d.languageCode = null;
				case "description" -> d.description = null;
				case "authorName" -> d.authorName = null;
				case "publisher" -> d.publisher = null;
				case "isbn" -> d.isbn = null;
				case "licenseDetails" -> d.licenseDetails = null;
				default -> throw ApiException.unprocessable("library.clear_invalid");
			}
		}
		boolean newFile = d.mediaId != null && !d.mediaId.equals(row.mediaId());
		MediaKind kind = newFile ? attach(user, schoolId, resourceId, d.mediaId) : kindOf(d.mediaId);
		validate(d, schoolId, kind);
		boolean material = newFile || !java.util.Objects.equals(d.externalUrl, row.externalUrl())
				|| !java.util.Objects.equals(d.mediaId, row.mediaId()) || !d.licenseType.equals(row.licenseType());
		boolean attest = Boolean.TRUE.equals(u.rightsConfirmed());
		UUID attestedBy = row.rightsConfirmedBy();
		Timestamp attestedAt = (row.rightsConfirmedAt() == null) ? null : Timestamp.from(row.rightsConfirmedAt());
		Timestamp now = Timestamp.from(this.clock.instant());
		if (attest) {
			attestedBy = user.userId();
			attestedAt = now;
		}
		else if (material) {
			if (row.published()) {
				throw ApiException.unprocessable("library.rights_required");
			}
			attestedBy = null;
			attestedAt = null;
		}
		if (!LibraryRules.openLicense(d.licenseType) && hasPublicRule(resourceId)) {
			throw ApiException.unprocessable("library.public_needs_open_license");
		}
		if (row.published()) {
			requirePublishable(d, attestedAt != null);
		}
		int updated = this.jdbc.sql("""
				update library_resources set title = :title, description = :description, resource_type = :type, media_id = :media,
				       external_url = :url, language_code = :language, grade_level_id = :grade, subject_id = :subject,
				       category_id = :category, author_name = :author, publisher = :publisher, isbn = :isbn,
				       license_type = :license, license_details = :details, rights_confirmed_by = :by, rights_confirmed_at = :at,
				       is_downloadable = :downloadable, updated_at = :now, version = version + 1
				where id = :id and version = :version""")
			.param("title", d.title)
			.param("description", d.description)
			.param("type", d.resourceType)
			.param("media", d.mediaId)
			.param("url", d.externalUrl)
			.param("language", d.languageCode)
			.param("grade", d.gradeLevelId)
			.param("subject", d.subjectId)
			.param("category", d.categoryId)
			.param("author", d.authorName)
			.param("publisher", d.publisher)
			.param("isbn", d.isbn)
			.param("license", d.licenseType)
			.param("details", d.licenseDetails)
			.param("by", attestedBy)
			.param("at", attestedAt)
			.param("downloadable", d.downloadable)
			.param("now", now)
			.param("id", resourceId)
			.param("version", row.version())
			.update();
		if (updated != 1) {
			throw ApiException.conflict("library.version_conflict");
		}
		if (row.mediaId() != null && !row.mediaId().equals(d.mediaId) && row.moderationCaseId() == null) {
			this.media.discard(row.mediaId());
		}
		this.audit.record(AuditEntry.of("library.resource.update", AuditOutcome.SUCCESS)
			.target("library_resource", resourceId)
			.school(schoolId)
			.metadata("materialChange", material)
			.metadata("license", d.licenseType));
		return this.queries.viewOf(user, require(resourceId));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// status moves

	@Transactional
	public ResourceView publish(CurrentUser user, UUID schoolId, UUID resourceId, Boolean rightsConfirmed) {
		ResourceRow row = loadEditable(user, schoolId, resourceId);
		if (!"DRAFT".equals(row.status()) && !"ARCHIVED".equals(row.status())) {
			throw ApiException.conflict("library.status_conflict");
		}
		Draft d = Draft.of(row);
		boolean attested = row.rightsConfirmedAt() != null || Boolean.TRUE.equals(rightsConfirmed);
		requirePublishable(d, attested);
		if (d.mediaId != null && this.media.summary(d.mediaId).isEmpty()) {
			throw ApiException.conflict("library.file_not_ready");
		}
		if (!LibraryRules.openLicense(d.licenseType) && hasPublicRule(resourceId)) {
			throw ApiException.unprocessable("library.public_needs_open_license");
		}
		Timestamp now = Timestamp.from(this.clock.instant());
		boolean attestNow = Boolean.TRUE.equals(rightsConfirmed) && row.rightsConfirmedAt() == null;
		this.jdbc.sql("""
				update library_resources set status = 'PUBLISHED', published_at = :now, updated_at = :now, version = version + 1,
				       rights_confirmed_by = case when :attest then :user else rights_confirmed_by end,
				       rights_confirmed_at = case when :attest then :now else rights_confirmed_at end
				where id = :id""")
			.param("attest", attestNow)
			.param("user", user.userId())
			.param("now", now)
			.param("id", resourceId)
			.update();
		this.audit.record(AuditEntry.of("library.resource.publish", AuditOutcome.SUCCESS).target("library_resource", resourceId).school(schoolId));
		return this.queries.viewOf(user, require(resourceId));
	}

	@Transactional
	public ResourceView unpublish(CurrentUser user, UUID schoolId, UUID resourceId) {
		ResourceRow row = loadEditable(user, schoolId, resourceId);
		if (!row.published()) {
			throw ApiException.conflict("library.status_conflict");
		}
		return move(user, schoolId, resourceId, "DRAFT", "library.resource.unpublish");
	}

	@Transactional
	public ResourceView archive(CurrentUser user, UUID schoolId, UUID resourceId) {
		ResourceRow row = loadEditable(user, schoolId, resourceId);
		if ("ARCHIVED".equals(row.status()) || "TAKEN_DOWN".equals(row.status())) {
			throw ApiException.conflict("library.status_conflict");
		}
		return move(user, schoolId, resourceId, "ARCHIVED", "library.resource.archive");
	}

	private ResourceView move(CurrentUser user, UUID schoolId, UUID resourceId, String status, String action) {
		this.jdbc.sql("update library_resources set status = :status, updated_at = :now, version = version + 1 where id = :id")
			.param("status", status)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", resourceId)
			.update();
		this.audit.record(AuditEntry.of(action, AuditOutcome.SUCCESS).target("library_resource", resourceId).school(schoolId));
		return this.queries.viewOf(user, require(resourceId));
	}

	/** A school manager takes a resource down (copyright, a mistake, a complaint): hidden from every audience, kept for the owner. */
	@Transactional
	public ResourceView takeDown(CurrentUser user, UUID schoolId, UUID resourceId, TakedownRequest request) {
		this.access.requireManager(user, schoolId);
		ResourceRow row = lock(resourceId, schoolId);
		if (this.visibility.find(user, resourceId).isEmpty()) {
			throw ApiException.notFound("library.resource_not_found");
		}
		if ("TAKEN_DOWN".equals(row.status())) {
			throw ApiException.conflict("library.status_conflict");
		}
		String reason = LibraryRules.text((request == null) ? null : request.reason(), 500, "library.reason_too_long");
		if (reason == null) {
			throw ApiException.unprocessable("library.reason_required");
		}
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				update library_resources set status = 'TAKEN_DOWN', takedown_reason = :reason, taken_down_by = :user,
				       taken_down_at = :now, updated_at = :now, version = version + 1 where id = :id""")
			.param("reason", reason)
			.param("user", user.userId())
			.param("now", now)
			.param("id", resourceId)
			.update();
		this.audit.record(AuditEntry.of("library.resource.takedown", AuditOutcome.SUCCESS).target("library_resource", resourceId).school(schoolId));
		return this.queries.viewOf(user, require(resourceId));
	}

	@Transactional
	public ResourceView reinstate(CurrentUser user, UUID schoolId, UUID resourceId) {
		this.access.requireManager(user, schoolId);
		ResourceRow row = lock(resourceId, schoolId);
		if (this.visibility.find(user, resourceId).isEmpty()) {
			throw ApiException.notFound("library.resource_not_found");
		}
		if (!"TAKEN_DOWN".equals(row.status())) {
			throw ApiException.conflict("library.status_conflict");
		}
		String status = (row.publishedAt() != null) ? "PUBLISHED" : "DRAFT";
		this.jdbc.sql("""
				update library_resources set status = :status, takedown_reason = null, taken_down_by = null, taken_down_at = null,
				       updated_at = :now, version = version + 1 where id = :id""")
			.param("status", status)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", resourceId)
			.update();
		this.audit.record(AuditEntry.of("library.resource.reinstate", AuditOutcome.SUCCESS).target("library_resource", resourceId).school(schoolId));
		return this.queries.viewOf(user, require(resourceId));
	}

	/**
	 * Deletes a resource (soft). Its file and tags are removed too, unless a moderation case concerns it: then they stay as evidence
	 * (the original is never destroyed by a delete).
	 */
	@Transactional
	public void delete(CurrentUser user, UUID schoolId, UUID resourceId) {
		ResourceRow row = loadEditable(user, schoolId, resourceId);
		Timestamp now = Timestamp.from(this.clock.instant());
		boolean held = row.moderationCaseId() != null;
		this.jdbc.sql("update library_resources set deleted_at = :now, updated_at = :now, version = version + 1 where id = :id")
			.param("now", now)
			.param("id", resourceId)
			.update();
		if (!held) {
			this.tagging.removeAllTags(CurriculumTargetType.LIBRARY_RESOURCE, resourceId);
			if (row.mediaId() != null) {
				this.jdbc.sql("""
						update library_resources set media_id = null, is_downloadable = false,
						       status = case when status = 'TAKEN_DOWN' then status else 'ARCHIVED' end
						where id = :id""")
					.param("id", resourceId)
					.update();
				this.media.discard(row.mediaId());
			}
		}
		this.audit.record(AuditEntry.of("library.resource.delete", AuditOutcome.SUCCESS)
			.target("library_resource", resourceId)
			.school(schoolId)
			.metadata("evidenceHold", held));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// access rules

	public List<RuleView> accessOf(CurrentUser user, UUID schoolId, UUID resourceId) {
		ResourceRow row = this.queries.readable(user, schoolId, resourceId);
		if (!this.access.canEdit(user, row) && !row.createdBy().equals(user.userId())) {
			throw ApiException.forbidden("library.edit_denied");
		}
		return this.queries.rules(resourceId);
	}

	private record NormalizedRule(String type, UUID gradeLevelId, UUID classId, UUID userId, List<String> roles) {
	}

	@Transactional
	public List<RuleView> setAccess(CurrentUser user, UUID schoolId, UUID resourceId, AccessRequest request) {
		ResourceRow row = loadEditable(user, schoolId, resourceId);
		boolean manager = this.access.manager(user, schoolId);
		List<RuleRequest> requested = (request == null || request.rules() == null) ? List.of() : request.rules();
		if (requested.size() > LibraryModels.MAX_RULES) {
			throw ApiException.unprocessable("library.too_many_rules", LibraryModels.MAX_RULES);
		}
		if (!manager && this.jdbc.sql("""
				select exists (select 1 from resource_access_rules where resource_id = :id and rule_type in ('PUBLIC', 'SCHOOL', 'USER'))""")
			.param("id", resourceId)
			.query(Boolean.class)
			.single()) {
			throw ApiException.forbidden("library.access_managed");
		}
		Map<String, NormalizedRule> rules = new LinkedHashMap<>();
		for (RuleRequest r : requested) {
			NormalizedRule rule = normalize(user, schoolId, manager, r);
			rules.putIfAbsent(rule.type() + "|" + rule.gradeLevelId() + "|" + rule.classId() + "|" + rule.userId(), rule);
		}
		if (rules.values().stream().anyMatch((r) -> "PUBLIC".equals(r.type())) && !LibraryRules.openLicense(row.licenseType())) {
			throw ApiException.unprocessable("library.public_needs_open_license");
		}
		this.jdbc.sql("delete from resource_access_rules where resource_id = :id").param("id", resourceId).update();
		for (NormalizedRule rule : rules.values()) {
			this.jdbc.sql("""
					insert into resource_access_rules (id, resource_id, school_id, rule_type, grade_level_id, class_id, user_id, audience_roles)
					values (:id, :resource, :school, :type, :grade, :class, :user, :roles)""")
				.param("id", Ids.newId())
				.param("resource", resourceId)
				.param("school", schoolId)
				.param("type", rule.type())
				.param("grade", rule.gradeLevelId())
				.param("class", rule.classId())
				.param("user", rule.userId())
				.param("roles", rule.roles().toArray(new String[0]))
				.update();
		}
		this.jdbc.sql("update library_resources set updated_at = :now, version = version + 1 where id = :id")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", resourceId)
			.update();
		Map<String, Long> byType = new LinkedHashMap<>();
		rules.values().forEach((r) -> byType.merge(r.type(), 1L, Long::sum));
		this.audit.record(AuditEntry.of("library.resource.access", AuditOutcome.SUCCESS)
			.target("library_resource", resourceId)
			.school(schoolId)
			.metadata("rules", rules.size())
			.metadata("byType", byType));
		return this.queries.rules(resourceId);
	}

	private NormalizedRule normalize(CurrentUser user, UUID schoolId, boolean manager, RuleRequest r) {
		String type = (r.type() == null) ? "" : r.type().trim().toUpperCase(Locale.ROOT);
		if (!LibraryModels.RULE_TYPES.contains(type)) {
			throw ApiException.unprocessable("library.rule_invalid");
		}
		List<String> roles = LibraryRules.audienceRoles(r.audienceRoles());
		switch (type) {
			case "PUBLIC", "SCHOOL" -> {
				if (!manager) {
					throw ApiException.forbidden("library.audience_denied");
				}
				if (r.gradeLevelId() != null || r.classId() != null || r.userId() != null) {
					throw ApiException.unprocessable("library.rule_invalid");
				}
				return new NormalizedRule(type, null, null, null, roles);
			}
			case "GRADE_LEVEL" -> {
				if (r.gradeLevelId() == null || r.classId() != null || r.userId() != null) {
					throw ApiException.unprocessable("library.rule_invalid");
				}
				boolean inSchool = this.jdbc.sql("select exists (select 1 from grade_levels where id = :id and school_id = :school)")
					.param("id", r.gradeLevelId())
					.param("school", schoolId)
					.query(Boolean.class)
					.single();
				if (!inSchool) {
					throw ApiException.unprocessable("library.rule_invalid");
				}
				if (!manager) {
					SqlFragment teachable = this.classes.teachableClasses(user, "lc");
					boolean teaches = this.jdbc.sql("select exists (select 1 from classes lc where lc.school_id = :school and lc.grade_level_id = :grade"
							+ " and lc.status <> 'ARCHIVED' and (" + teachable.sql() + "))")
						.param("school", schoolId)
						.param("grade", r.gradeLevelId())
						.params(teachable.params())
						.query(Boolean.class)
						.single();
					if (!teaches) {
						throw ApiException.forbidden("library.audience_denied");
					}
				}
				return new NormalizedRule(type, r.gradeLevelId(), null, null, roles);
			}
			case "CLASS" -> {
				if (r.classId() == null || r.gradeLevelId() != null || r.userId() != null) {
					throw ApiException.unprocessable("library.rule_invalid");
				}
				ClassRef ref = this.classes.find(r.classId()).filter((c) -> c.schoolId().equals(schoolId) && !c.archived()).orElse(null);
				if (ref == null) {
					throw ApiException.unprocessable("library.rule_invalid");
				}
				if (!manager && !this.classes.canTeach(user, ref.id())) {
					throw ApiException.forbidden("library.audience_denied");
				}
				return new NormalizedRule(type, null, ref.id(), null, roles);
			}
			default -> {
				if (r.userId() == null || r.gradeLevelId() != null || r.classId() != null) {
					throw ApiException.unprocessable("library.rule_invalid");
				}
				if (!manager) {
					throw ApiException.forbidden("library.audience_denied");
				}
				boolean member = this.jdbc.sql("""
						select exists (select 1 from school_staff where school_id = :school and user_id = :u and status = 'ACTIVE')
						    or exists (select 1 from school_students where school_id = :school and student_id = :u and status = 'ACTIVE')
						    or exists (select 1 from student_guardians sg join school_students ss on ss.student_id = sg.student_id
						               and ss.status = 'ACTIVE' where sg.guardian_id = :u and sg.status = 'ACTIVE' and ss.school_id = :school)""")
					.param("school", schoolId)
					.param("u", r.userId())
					.query(Boolean.class)
					.single();
				if (!member) {
					throw ApiException.unprocessable("library.rule_invalid");
				}
				return new NormalizedRule(type, null, null, r.userId(), roles);
			}
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// curriculum objectives (through the tagging port; this module's CurriculumTargetPolicy decides who may read and tag)

	public List<ObjectiveTag> objectives(CurrentUser user, UUID schoolId, UUID resourceId) {
		this.access.requireMember(user, schoolId);
		this.queries.readable(user, schoolId, resourceId);
		return this.tagging.tagsOf(user, CurriculumTargetType.LIBRARY_RESOURCE, resourceId);
	}

	@Transactional
	public List<ObjectiveTag> setObjectives(CurrentUser user, UUID schoolId, UUID resourceId, ObjectivesRequest request) {
		this.access.requireMember(user, schoolId);
		this.queries.readable(user, schoolId, resourceId);
		List<UUID> ids = (request == null || request.objectiveIds() == null) ? List.of() : request.objectiveIds();
		return this.tagging.replaceTags(user, CurriculumTargetType.LIBRARY_RESOURCE, resourceId, ids);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// helpers

	private ResourceRow require(UUID id) {
		return this.visibility.raw(id).orElseThrow(() -> ApiException.notFound("library.resource_not_found"));
	}

	/** The resource row locked for update; 404 when it is not in this school or deleted. */
	private ResourceRow lock(UUID resourceId, UUID schoolId) {
		return this.jdbc.sql("select " + LibraryRows.COLUMNS + " from library_resources r where r.id = :id and r.school_id = :school"
				+ " and r.deleted_at is null for update")
			.param("id", resourceId)
			.param("school", schoolId)
			.query(LibraryRows::resource)
			.optional()
			.orElseThrow(() -> ApiException.notFound("library.resource_not_found"));
	}

	/**
	 * The resource the user may change: 404 for what they cannot read, 409 {@code library.held_by_moderation} for their own
	 * resource a moderation case holds back, 403 {@code library.edit_denied} for what they can read but not change. Locks the row.
	 */
	private ResourceRow loadEditable(CurrentUser user, UUID schoolId, UUID resourceId) {
		this.access.requireMember(user, schoolId);
		this.queries.readable(user, schoolId, resourceId);
		ResourceRow row = lock(resourceId, schoolId);
		if (!this.access.canEdit(user, row)) {
			if (row.hidden() && row.createdBy().equals(user.userId())) {
				throw ApiException.conflict("library.held_by_moderation");
			}
			throw ApiException.forbidden("library.edit_denied");
		}
		return row;
	}

	/** Attaches a file: READY (so scanned), of purpose LIBRARY in this school, uploaded by the user and not used elsewhere. */
	private MediaKind attach(CurrentUser user, UUID schoolId, UUID resourceId, UUID mediaId) {
		if (mediaId == null) {
			return null;
		}
		MediaInfo info = this.media.requireAttachable(mediaId, MediaPurpose.LIBRARY, MediaContext.school(schoolId), user);
		boolean used = this.jdbc.sql("select exists (select 1 from library_resources where media_id = :m and id <> :id)")
			.param("m", mediaId)
			.param("id", resourceId)
			.query(Boolean.class)
			.single();
		if (used) {
			throw ApiException.conflict("library.media_in_use");
		}
		return info.kind();
	}

	private MediaKind kindOf(UUID mediaId) {
		return (mediaId == null) ? null : this.media.summary(mediaId).map((s) -> s.kind()).orElse(null);
	}

	/** The rules that hold for any state of a resource. {@code kind} is the kind of its file (null: no file or unknown). */
	private void validate(Draft d, UUID schoolId, MediaKind kind) {
		if (d.mediaId != null && d.externalUrl != null) {
			throw ApiException.unprocessable("library.content_conflict");
		}
		if (d.mediaId != null && LibraryModels.LINK_ONLY_TYPES.contains(d.resourceType)) {
			throw ApiException.unprocessable("library.link_only_type");
		}
		if (kind != null) {
			if (kind != MediaKind.IMAGE && kind != MediaKind.DOCUMENT && kind != MediaKind.AUDIO) {
				throw ApiException.unprocessable("library.media_kind_invalid");
			}
			if ((kind == MediaKind.AUDIO) != "AUDIO".equals(d.resourceType)) {
				throw ApiException.unprocessable("library.type_mismatch");
			}
		}
		if (d.downloadable) {
			if (!LibraryRules.openLicense(d.licenseType)) {
				throw ApiException.unprocessable("library.download_not_allowed");
			}
			if (d.mediaId == null) {
				throw ApiException.unprocessable("library.download_needs_file");
			}
		}
		if (d.languageCode != null && !this.jdbc.sql("select exists (select 1 from languages where code = :c)").param("c", d.languageCode).query(Boolean.class).single()) {
			throw ApiException.unprocessable("library.language_invalid");
		}
		if (d.gradeLevelId != null && !inSchool("grade_levels", d.gradeLevelId, schoolId)) {
			throw ApiException.unprocessable("library.grade_level_invalid");
		}
		if (d.subjectId != null && !inSchool("subjects", d.subjectId, schoolId)) {
			throw ApiException.unprocessable("library.subject_invalid");
		}
		if (d.categoryId != null && !inSchool("resource_categories", d.categoryId, schoolId)) {
			throw ApiException.unprocessable("library.category_invalid");
		}
	}

	private boolean inSchool(String table, UUID id, UUID schoolId) {
		return this.jdbc.sql("select exists (select 1 from " + table + " where id = :id and school_id = :school)")
			.param("id", id)
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	/** What a PUBLISHED resource needs: something to open, a known licence, the attestation, and a licence that allows an audio file. */
	private void requirePublishable(Draft d, boolean rightsAttested) {
		if (d.mediaId == null && d.externalUrl == null) {
			throw ApiException.unprocessable("library.content_required");
		}
		if ("UNKNOWN".equals(d.licenseType)) {
			throw ApiException.unprocessable("library.license_required");
		}
		if (!rightsAttested) {
			throw ApiException.unprocessable("library.rights_required");
		}
		if ("AUDIO".equals(d.resourceType) && d.mediaId != null && !d.downloadable) {
			throw ApiException.unprocessable("library.audio_needs_download");
		}
	}

	private boolean hasPublicRule(UUID resourceId) {
		return this.jdbc.sql("select exists (select 1 from resource_access_rules where resource_id = :id and rule_type = 'PUBLIC')")
			.param("id", resourceId)
			.query(Boolean.class)
			.single();
	}

}
