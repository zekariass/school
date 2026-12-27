package com.nemaz.school.engagement.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.engagement.application.CertificateModels.CertificateArtView;
import com.nemaz.school.engagement.application.CertificateModels.CertificateTemplateView;
import com.nemaz.school.engagement.application.CertificateModels.CertificateView;
import com.nemaz.school.engagement.application.CertificateModels.ClassCertificates;
import com.nemaz.school.engagement.application.CertificateModels.CreateCertificateArt;
import com.nemaz.school.engagement.application.CertificateModels.CreateCertificateTemplate;
import com.nemaz.school.engagement.application.CertificateModels.UpdateCertificateArt;
import com.nemaz.school.engagement.application.CertificateModels.UpdateCertificateTemplate;
import com.nemaz.school.engagement.application.CertificateService;
import com.nemaz.school.engagement.application.CertificateTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Printable certificates of earned badges (D75, rule book {@code docs/Certificate_Rules.md}). Managing templates and art needs
 * {@code school.points.manage}; reading a certificate follows who may see the student's school points (families only while the school
 * allows it). Everything needs the feature {@code certificates} (403 {@code certificate.feature_disabled}, asked after the access check).
 */
@RestController
@Tag(name = "certificates")
public class CertificateController {

	private final CertificateTemplateService templates;

	private final CertificateService certificates;

	CertificateController(CertificateTemplateService templates, CertificateService certificates) {
		this.templates = templates;
		this.certificates = certificates;
	}

	@GetMapping("/api/v1/schools/{schoolId}/certificates/templates")
	@Operation(operationId = "listCertificateTemplates",
			summary = "The school's certificate templates, inactive ones too, each with its badges and signature blocks (at most 50 exist). school.points.manage and the feature certificates")
	public List<CertificateTemplateView> listTemplates(@PathVariable UUID schoolId) {
		return this.templates.list(CurrentUser.require(), schoolId);
	}

	@PostMapping("/api/v1/schools/{schoolId}/certificates/templates")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createCertificateTemplate",
			summary = "Creates a template from the closed vocabulary (design, palette, page, texts per school language, options, art, up to two signature blocks, the badges that use it). 400 certificate.template_invalid for anything outside it, 409 certificate.limit_reached at 50 templates. isDefault makes it the school's only default. school.points.manage and the feature certificates")
	public CertificateTemplateView createTemplate(@PathVariable UUID schoolId, @Valid @RequestBody CreateCertificateTemplate r) {
		return this.templates.create(CurrentUser.require(), schoolId, r);
	}

	@PatchMapping("/api/v1/schools/{schoolId}/certificates/templates/{templateId}")
	@Operation(operationId = "updateCertificateTemplate",
			summary = "Changes a template (only the fields present). badgeIds, when present, replaces the template's badges and moves them from other templates; isDefault true clears the previous default in the same transaction; active false retires the template and clears isDefault. 404 certificate.template_not_found, 400 certificate.template_invalid. school.points.manage and the feature certificates")
	public CertificateTemplateView updateTemplate(@PathVariable UUID schoolId, @PathVariable UUID templateId,
			@Valid @RequestBody UpdateCertificateTemplate r) {
		return this.templates.update(CurrentUser.require(), schoolId, templateId, r);
	}

	@GetMapping("/api/v1/schools/{schoolId}/certificates/art")
	@Operation(operationId = "listCertificateArt",
			summary = "The school's registered certificate art (backgrounds, emblems, signatures), inactive ones too, with whether a template uses each. school.points.manage and the feature certificates")
	public List<CertificateArtView> listArt(@PathVariable UUID schoolId) {
		return this.templates.listArt(CurrentUser.require(), schoolId);
	}

	@PostMapping("/api/v1/schools/{schoolId}/certificates/art")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createCertificateArt",
			summary = "Registers an uploaded image (media purpose CERTIFICATE_ART, context SCHOOL, made by the caller and READY) as a background, an emblem or a signature. At most 100 per school (409 certificate.limit_reached). school.points.manage and the feature certificates")
	public CertificateArtView createArt(@PathVariable UUID schoolId, @Valid @RequestBody CreateCertificateArt r) {
		return this.templates.createArt(CurrentUser.require(), schoolId, r);
	}

	@PatchMapping("/api/v1/schools/{schoolId}/certificates/art/{artId}")
	@Operation(operationId = "updateCertificateArt",
			summary = "Renames or (de)activates art. Inactive art is left off printed certificates and can only be read by managers. 404 certificate.art_not_found. school.points.manage and the feature certificates")
	public CertificateArtView updateArt(@PathVariable UUID schoolId, @PathVariable UUID artId, @Valid @RequestBody UpdateCertificateArt r) {
		return this.templates.updateArt(CurrentUser.require(), schoolId, artId, r);
	}

	@DeleteMapping("/api/v1/schools/{schoolId}/certificates/art/{artId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteCertificateArt",
			summary = "Deletes art that no template uses and discards its file. 409 certificate.art_in_use while a template or a signature uses it. The generic DELETE /media/{id} is refused for registered art. school.points.manage and the feature certificates")
	public void deleteArt(@PathVariable UUID schoolId, @PathVariable UUID artId) {
		this.templates.deleteArt(CurrentUser.require(), schoolId, artId);
	}

	@GetMapping("/api/v1/schools/{schoolId}/students/{studentId}/badges/{badgeId}/certificate")
	@Operation(operationId = "getBadgeCertificate",
			summary = "Everything needed to draw and print one student's certificate for one earned badge: the student's display name, the badge in the chosen language, the award date, the school (logo, time zone, default calendar) and the template that applies (the badge's own, else the school's default, else the built-in one). Callers: the school's points readers, the student's teachers, and the student and their active guardians while engagement.certificates.families_enabled is on. 404 certificate.not_found for a badge the student has not earned or that was revoked, 403 certificate.feature_disabled, 409 points.badges_disabled, 400 certificate.language_unsupported. language defaults to the viewer's when the school offers it, else the school's default")
	public CertificateView certificate(@PathVariable UUID schoolId, @PathVariable UUID studentId, @PathVariable UUID badgeId,
			@RequestParam(required = false) String language) {
		return this.certificates.forStudent(CurrentUser.require(), schoolId, studentId, badgeId, language);
	}

	@GetMapping("/api/v1/schools/{schoolId}/classes/{classId}/badges/{badgeId}/certificates")
	@Operation(operationId = "getClassCertificates",
			summary = "The certificates of every active student of the class who holds the badge (at most 200, by name), for the class's teachers and the school's points managers and readers (never families). Audited as certificate.sheet (class, badge, count). 404 points.badge_not_found, 403 certificate.feature_disabled, 409 points.badges_disabled")
	public ClassCertificates classCertificates(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID badgeId,
			@RequestParam(required = false) String language) {
		return this.certificates.forClass(CurrentUser.require(), schoolId, classId, badgeId, language);
	}

}
