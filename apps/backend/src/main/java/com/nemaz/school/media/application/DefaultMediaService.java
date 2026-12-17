package com.nemaz.school.media.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.media.ContextType;
import com.nemaz.school.media.MediaContent;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaInfo;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaPurposePolicy;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.media.MediaStatus;
import com.nemaz.school.media.MediaSummary;
import com.nemaz.school.media.MediaVariant;
import com.nemaz.school.media.domain.Media;
import com.nemaz.school.media.domain.MediaVariantRow;
import com.nemaz.school.media.domain.ObjectStorage;
import com.nemaz.school.media.infrastructure.MediaRepository;
import com.nemaz.school.media.infrastructure.MediaVariantRepository;
import com.nemaz.school.media.infrastructure.StorageProperties;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@Transactional
class DefaultMediaService implements MediaService {

	private final MediaRepository media;

	private final MediaVariantRepository variants;

	private final PurposePolicies policies;

	private final MediaReads reads;

	private final ObjectStorage storage;

	private final StorageProperties storageProperties;

	private final Clock clock;

	private final AuditLog audit;

	DefaultMediaService(MediaRepository media, MediaVariantRepository variants, PurposePolicies policies,
			MediaReads reads, ObjectStorage storage, StorageProperties storageProperties, Clock clock, AuditLog audit) {
		this.audit = audit;
		this.storageProperties = storageProperties;
		this.clock = clock;
		this.storage = storage;
		this.media = media;
		this.variants = variants;
		this.policies = policies;
		this.reads = reads;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<MediaSummary> summary(UUID mediaId) {
		return Optional.ofNullable(summaries(List.of(mediaId)).get(mediaId));
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, MediaSummary> summaries(Collection<UUID> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		Map<UUID, List<MediaVariant>> variantsByMedia = this.variants.findByMediaIdIn(ids)
			.stream()
			.collect(Collectors.groupingBy(MediaVariantRow::getMediaId,
					Collectors.mapping(MediaVariantRow::getVariant, Collectors.toList())));
		Map<UUID, MediaSummary> result = new HashMap<>();
		for (Media m : this.media.findAllById(ids)) {
			if (m.getStatus() == MediaStatus.READY) {
				result.put(m.getId(), new MediaSummary(m.getId(), m.getMediaKind(), m.getMimeType(), m.getWidth(),
						m.getHeight(), variantsByMedia.getOrDefault(m.getId(), List.<MediaVariant>of()).stream().sorted().toList()));
			}
		}
		return result;
	}

	@Override
	public MediaInfo requireAttachable(UUID mediaId, MediaPurpose purpose, MediaContext context, CurrentUser user) {
		Media m = this.media.findById(mediaId)
			.filter((x) -> x.getStatus() != MediaStatus.DELETED)
			.orElseThrow(() -> ApiException.notFound("media.not_found"));
		MediaInfo info = m.info();
		MediaPurposePolicy policy = this.policies.find(purpose).orElseThrow(() -> ApiException.notFound("media.not_found"));
		boolean uploader = m.getOwnerId().equals(user.userId());
		// Somebody else's upload is invisible unless the caller manages the context it was made for.
		if (!uploader && !policy.canManage(user, info)) {
			throw ApiException.notFound("media.not_found");
		}
		if (m.getPurpose() != purpose) {
			throw ApiException.badRequest("media.purpose_mismatch");
		}
		if (!m.context().equals(context)) {
			throw ApiException.badRequest("media.context_mismatch");
		}
		if (!policy.canCreate(user, context)) {
			throw ApiException.forbidden("media.forbidden");
		}
		if (m.getStatus() != MediaStatus.READY) {
			throw MediaReads.notReady(m.getStatus());
		}
		return info;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<MediaContent> content(UUID mediaId) {
		return this.media.findById(mediaId)
			.filter((m) -> m.getStatus() == MediaStatus.READY)
			.map((m) -> new MediaContent(m.getOriginalFilename(), m.getMimeType(), m.getSizeBytes(),
					this.storage.get(m.getObjectKey())));
	}

	@Override
	public UUID storeGenerated(GeneratedDocument document) {
		// t1 report cards (M41): server-generated bytes only; never a way around the upload checks and the scan for client files
		if (document.purpose() != MediaPurpose.REPORT || !MimeCatalog.PDF.equals(document.mimeType())
				|| document.context().type() != ContextType.SCHOOL) {
			throw new IllegalArgumentException("Only generated school report PDFs may be stored without an upload");
		}
		Media row = this.media.saveAndFlush(Media.pending(document.ownerId(), document.purpose(), document.context(),
				document.context().id(), this.storageProperties.bucket(), "pending/" + Ids.newId(),
				MediaUploads.sanitizeFilename(document.filename()), document.mimeType(), MediaKind.DOCUMENT,
				document.content().length, sha256(document.content())));
		String key = MediaUploads.objectKey(document.context(), document.purpose(), row.getId());
		row.relocate(key);
		row.generated(this.clock.instant());
		this.media.saveAndFlush(row);
		this.storage.put(key, document.content(), document.mimeType());
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCompletion(int status) {
					if (status != STATUS_COMMITTED) {
						DefaultMediaService.this.storage.delete(key);
					}
				}
			});
		}
		return row.getId();
	}

	@Override
	public UUID storeGeneratedFile(GeneratedFile file) {
		// U-34 report exports: server-generated CSV only; never a way around the upload checks and the scan for client files
		boolean schoolContext = file.context().type() == ContextType.SCHOOL;
		if (file.purpose() != MediaPurpose.REPORT_EXPORT || !MimeCatalog.CSV.equals(file.mimeType())
				|| (!schoolContext && file.context().type() != ContextType.USER)) {
			throw new IllegalArgumentException("Only generated report CSV files may be stored without an upload");
		}
		long size;
		String digest;
		try (java.io.InputStream in = java.nio.file.Files.newInputStream(file.path())) {
			MessageDigest sha = MessageDigest.getInstance("SHA-256");
			byte[] buffer = new byte[64 * 1024];
			long total = 0;
			for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
				sha.update(buffer, 0, n);
				total += n;
			}
			size = total;
			digest = HexFormat.of().formatHex(sha.digest());
		}
		catch (java.io.IOException | NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Could not read the generated file", ex);
		}
		if (size > PurposeRules.REPORT_EXPORT_MAX) {
			throw ApiException.unprocessable("media.too_large", PurposeRules.REPORT_EXPORT_MAX / PurposeRules.MB);
		}
		Media row = this.media.saveAndFlush(Media.pending(file.ownerId(), file.purpose(), file.context(),
				schoolContext ? file.context().id() : null, this.storageProperties.bucket(), "pending/" + Ids.newId(),
				MediaUploads.sanitizeFilename(file.filename()), file.mimeType(), MimeCatalog.kind(file.mimeType()), size, digest));
		String key = MediaUploads.objectKey(file.context(), file.purpose(), row.getId());
		row.relocate(key);
		row.generated(this.clock.instant());
		this.media.saveAndFlush(row);
		this.storage.put(key, file.path(), file.mimeType());
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCompletion(int status) {
					if (status != STATUS_COMMITTED) {
						DefaultMediaService.this.storage.delete(key);
					}
				}
			});
		}
		return row.getId();
	}

	@Override
	public UUID copyImage(UUID sourceMediaId, MediaPurpose purpose, MediaContext context, UUID ownerId) {
		Media source = this.media.findById(sourceMediaId)
			.filter((m) -> m.getStatus() == MediaStatus.READY && m.getMediaKind() == MediaKind.IMAGE)
			.orElseThrow(() -> ApiException.conflict("media.copy_not_supported"));
		MediaPurposePolicy policy = this.policies.require(purpose);
		Media row = this.media.saveAndFlush(Media.pending(ownerId, purpose, context, policy.schoolOf(context),
				this.storageProperties.bucket(), "pending/" + Ids.newId(), source.getOriginalFilename(), source.getMimeType(),
				MediaKind.IMAGE, source.getSizeBytes(), source.getChecksumSha256()));
		String key = MediaUploads.objectKey(context, purpose, row.getId());
		row.relocate(key);
		List<String> copied = new ArrayList<>();
		this.storage.copy(source.getObjectKey(), key);
		copied.add(key);
		for (MediaVariantRow variant : this.variants.findByMediaIdOrderByVariant(sourceMediaId)) {
			String variantKey = MediaProcessor.variantKey(key, variant.getVariant());
			this.storage.copy(variant.getObjectKey(), variantKey);
			copied.add(variantKey);
			this.variants.save(new MediaVariantRow(row.getId(), variant.getVariant(), variantKey, variant.getMimeType(),
					variant.getWidth(), variant.getHeight(), variant.getSizeBytes()));
		}
		row.uploaded(this.clock.instant());
		row.processing();
		row.ready(source.getWidth(), source.getHeight(), null, null);
		this.media.saveAndFlush(row);
		this.audit.record(AuditEntry.of("media.copy", AuditOutcome.SUCCESS)
			.target("media", row.getId())
			.school(row.getSchoolId())
			.metadata("purpose", purpose.name())
			.metadata("from", sourceMediaId.toString()));
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCompletion(int status) {
					if (status != STATUS_COMMITTED) {
						copied.forEach(DefaultMediaService.this.storage::delete);
					}
				}
			});
		}
		return row.getId();
	}

	private static String sha256(byte[] content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	@Override
	public void discard(UUID mediaId) {
		this.media.lockById(mediaId)
			.filter((m) -> m.getStatus() != MediaStatus.DELETED)
			// t6 governance (M21a): media under legal hold stays (Database_Design §6: purges skip media.legal_hold)
			.filter((m) -> !m.isLegalHold())
			.ifPresent((m) -> this.reads.release(m, "media.discard"));
	}

}
