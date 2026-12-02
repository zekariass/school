package com.nemaz.school.library.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.media.MediaSummary;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Requests, answers and the closed vocabularies of the digital library (M19). */
public final class LibraryModels {

	public static final Set<String> RESOURCE_TYPES = Set.of("BOOK", "NOTES", "PDF", "DOCUMENT", "PRESENTATION", "AUDIO", "VIDEO",
			"REVISION", "EXAM_PAPER", "LINK");

	/** Types that are only ever a link: there is no hosted video (D33). */
	public static final Set<String> LINK_ONLY_TYPES = Set.of("VIDEO", "LINK");

	public static final Set<String> LICENSE_TYPES = Set.of("OWNED", "CC_BY", "CC_BY_SA", "CC_BY_NC", "PUBLIC_DOMAIN", "LICENSED",
			"UNKNOWN");

	/**
	 * The licences that let a school hand out copies of the file and share it beyond its own walls: only these can make a
	 * resource downloadable or give it a PUBLIC rule. {@code LICENSED} (a third party's terms) and {@code UNKNOWN} never can.
	 */
	public static final Set<String> OPEN_LICENSES = Set.of("OWNED", "CC_BY", "CC_BY_SA", "CC_BY_NC", "PUBLIC_DOMAIN");

	public static final Set<String> RULE_TYPES = Set.of("PUBLIC", "SCHOOL", "GRADE_LEVEL", "CLASS", "USER");

	public static final Set<String> AUDIENCE_ROLES = Set.of("STUDENT", "TEACHER", "GUARDIAN");

	public static final int MAX_RULES = 50;

	public static final int MAX_COLLECTION_ITEMS = 200;

	private LibraryModels() {
	}

	// --- requests ---------------------------------------------------------------------------------

	@Schema(name = "LibraryResourceRequest", description = """
			A new resource, saved as a DRAFT. Give a mediaId (a READY file uploaded with purpose LIBRARY in this school's context) or \
			an externalUrl (http or https), never both; a VIDEO or LINK resource is a link only. rightsConfirmed must be true \
			to publish: it records that the author may share the work (spec section 35)""")
	public record ResourceRequest(String title, String description, String resourceType, UUID mediaId, String externalUrl,
			String languageCode, UUID gradeLevelId, UUID subjectId, UUID categoryId, String authorName, String publisher, String isbn,
			String licenseType, String licenseDetails, Boolean downloadable, Boolean rightsConfirmed,
			@Schema(allowableValues = { "SCHOOL", "TEACHER" }, description = "Default TEACHER; SCHOOL needs school.library.manage") String ownerType) {
	}

	@Schema(name = "LibraryResourceUpdate", description = """
			Changes to a resource: a field left out stays as it is; name a field in clear to remove its value (only gradeLevelId, \
			subjectId, categoryId, languageCode, description, authorName, publisher, isbn and licenseDetails can be cleared). Sending \
			mediaId or externalUrl replaces the file or link. Changing the file, the link or the licence of a published resource \
			needs rightsConfirmed true again""")
	public record ResourceUpdate(String title, String description, String resourceType, UUID mediaId, String externalUrl,
			String languageCode, UUID gradeLevelId, UUID subjectId, UUID categoryId, String authorName, String publisher, String isbn,
			String licenseType, String licenseDetails, Boolean downloadable, Boolean rightsConfirmed, List<String> clear,
			Integer expectedVersion) {
	}

	@Schema(name = "LibraryAccessRuleRequest")
	public record RuleRequest(@Schema(allowableValues = { "PUBLIC", "SCHOOL", "GRADE_LEVEL", "CLASS", "USER" }) String type,
			UUID gradeLevelId, UUID classId, UUID userId,
			@Schema(description = "STUDENT, TEACHER (school staff) and GUARDIAN; default all three") List<String> audienceRoles) {
	}

	@Schema(name = "LibraryAccessRequest", description = "The complete list of rules: any matching rule grants access; none means only the owner and the school's library managers")
	public record AccessRequest(List<RuleRequest> rules) {
	}

	@Schema(name = "LibraryTakedownRequest")
	public record TakedownRequest(String reason) {
	}

	@Schema(name = "LibraryObjectivesRequest", description = "Makes the resource's curriculum objectives exactly these (an empty list removes them)")
	public record ObjectivesRequest(List<UUID> objectiveIds) {
	}

	@Schema(name = "LibraryCategoryRequest")
	public record CategoryRequest(@Schema(description = "Language code to text; at least one entry") Map<String, String> name,
			UUID parentId, Integer sortOrder) {
	}

	@Schema(name = "LibraryCollectionRequest")
	public record CollectionRequest(String title, String description,
			@Schema(allowableValues = { "PRIVATE", "SCHOOL" }, description = "Default PRIVATE") String visibility) {
	}

	@Schema(name = "LibraryCollectionItemsRequest", description = "The collection's resources in order (at most 200); each must be one the editor can read")
	public record CollectionItemsRequest(List<UUID> resourceIds) {
	}

	// --- answers ----------------------------------------------------------------------------------

	@Schema(name = "LibraryResourceCapabilities", description = "What the signed-in person may do with this resource; the API decides again on every call")
	public record ResourceCapabilities(@NotNull boolean canEdit, @NotNull boolean canPublish, @NotNull boolean canDelete,
			@NotNull boolean canTakeDown, @NotNull boolean canDownload, @NotNull boolean canReport) {
	}

	@Schema(name = "LibraryResource")
	public record ResourceView(@NotNull UUID id, @NotNull UUID schoolId, @NotNull String title, String description,
			@NotNull String resourceType, @NotNull String ownerType,
			@NotNull @Schema(allowableValues = { "DRAFT", "PENDING_REVIEW", "PUBLISHED", "TAKEN_DOWN", "ARCHIVED" }) String status,
			@Schema(description = "The file (open its renditions with GET /media/{id}/url); absent for a link") MediaSummary media,
			String externalUrl, String languageCode, UUID gradeLevelId, UUID subjectId, UUID categoryId, String authorName,
			String publisher, String isbn, @NotNull String licenseType, String licenseDetails,
			@NotNull @Schema(description = "The licence and the owner allow downloading the original file (media signs it only then)") boolean downloadable,
			@NotNull boolean rightsConfirmed, Instant publishedAt, @NotNull Instant createdAt, @NotNull Instant updatedAt,
			@NotNull int version, @NotNull boolean mine,
			@Schema(description = "Only for people who may edit the resource") String takedownReason,
			@NotNull @Schema(description = "A moderation case holds this resource back; only its creator sees it") boolean heldByModeration,
			@NotNull List<ObjectiveTag> objectives, @NotNull ResourceCapabilities capabilities) {
	}

	@Schema(name = "LibraryAccessRule")
	public record RuleView(@NotNull UUID id, @NotNull String type, UUID gradeLevelId, UUID classId, UUID userId,
			@NotNull List<String> audienceRoles) {
	}

	@Schema(name = "LibraryCategory")
	public record CategoryView(@NotNull UUID id, UUID parentId, @NotNull Map<String, String> name, @NotNull int sortOrder) {
	}

	@Schema(name = "LibraryCollection")
	public record CollectionView(@NotNull UUID id, @NotNull String title, String description,
			@NotNull @Schema(allowableValues = { "PRIVATE", "SCHOOL" }) String visibility, @NotNull boolean mine,
			@NotNull @Schema(description = "How many of its resources the signed-in person can read") int resourceCount,
			@NotNull Instant createdAt, @NotNull Instant updatedAt, @NotNull int version) {
	}

	@Schema(name = "LibraryCollectionDetail")
	public record CollectionDetail(@NotNull CollectionView collection, @NotNull List<ResourceView> resources) {
	}

	@Schema(name = "LibraryCapabilities")
	public record Capabilities(@NotNull boolean canContribute, @NotNull boolean canManage, @NotNull boolean canSharePublicly,
			@NotNull List<String> resourceTypes, @NotNull List<String> licenseTypes,
			@NotNull @Schema(description = "Licences under which a resource may be downloadable or public") List<String> openLicenseTypes) {
	}

}
