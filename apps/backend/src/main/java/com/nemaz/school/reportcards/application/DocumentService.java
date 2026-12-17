package com.nemaz.school.reportcards.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.i18n.SupportedLocales;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.grading.PublishedResults;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.reportcards.application.DocumentModels.Capabilities;
import com.nemaz.school.reportcards.application.DocumentModels.ClassIssueItem;
import com.nemaz.school.reportcards.application.DocumentModels.ClassIssueRequest;
import com.nemaz.school.reportcards.application.DocumentModels.ClassIssueResult;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentStatus;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentType;
import com.nemaz.school.reportcards.application.DocumentModels.IssueOutcome;
import com.nemaz.school.reportcards.application.DocumentModels.RevocationReason;
import com.nemaz.school.reportcards.application.DocumentModels.TemplateView;
import com.nemaz.school.reportcards.application.DocumentModels.TranscriptRequestBody;
import com.nemaz.school.reportcards.infrastructure.DocumentRenderer;
import com.nemaz.school.reportcards.infrastructure.DocumentRenderer.Mode;
import com.nemaz.school.reportcards.infrastructure.DocumentRenderer.Options;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Preparing, signing, issuing, replacing, cancelling and revoking report cards and transcripts. A document is first a snapshot in
 * status PENDING_SIGNATURE; issuing renders it, stores the PDF and the hash of its verification token, and supersedes the
 * document it replaces, all in one transaction. A transcript is always issued by a second person; a report card only when the
 * school asks for it ({@code reportcards.second_signature_required}).
 */
@Service
public class DocumentService {

	static final String NOTIFICATION = "SCHOOL_DOCUMENT_ISSUED";

	static final String SECOND_SIGNATURE = "reportcards.second_signature_required";

	private static final float MAX_OFFSET_MM = 30;

	private final DocumentAccess access;

	private final DocumentStore documents;

	private final SnapshotBuilder snapshots;

	private final TemplateCatalog templates;

	private final DocumentRenderer renderer;

	private final DocumentKeys keys;

	private final PublishedResults results;

	private final ClassAccess classes;

	private final MediaService media;

	private final NotificationService notifications;

	private final AuditLog audit;

	private final SettingsService settings;

	private final CountryResolver countries;

	private final SupportedLocales locales;

	private final RateLimiter limiter;

	private final JsonMapper json;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final Clock clock;

	DocumentService(DocumentAccess access, DocumentStore documents, SnapshotBuilder snapshots, TemplateCatalog templates,
			DocumentRenderer renderer, DocumentKeys keys, PublishedResults results, ClassAccess classes, MediaService media,
			NotificationService notifications, AuditLog audit, SettingsService settings, CountryResolver countries, SupportedLocales locales,
			RateLimiter limiter, JsonMapper json, JdbcClient jdbc, TransactionTemplate tx, Clock clock) {
		this.access = access;
		this.documents = documents;
		this.snapshots = snapshots;
		this.templates = templates;
		this.renderer = renderer;
		this.keys = keys;
		this.results = results;
		this.classes = classes;
		this.media = media;
		this.notifications = notifications;
		this.audit = audit;
		this.settings = settings;
		this.countries = countries;
		this.locales = locales;
		this.limiter = limiter;
		this.json = json;
		this.jdbc = jdbc;
		this.tx = tx;
		this.clock = clock;
	}

	// --- what a school can do -------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public Capabilities capabilities(CurrentUser user, UUID schoolId) {
		this.access.requireStaffReader(user, schoolId);
		return new Capabilities(this.access.enabled(schoolId), this.access.canIssue(user, schoolId), this.access.canSign(user, schoolId), true,
				secondSignatureRequired(schoolId), this.keys.ready(), languages(schoolId));
	}

	@Transactional(readOnly = true)
	public List<TemplateView> templates(CurrentUser user, UUID schoolId) {
		this.access.requireIssueOrSign(user, schoolId);
		return this.templates.views(schoolId);
	}

	private boolean secondSignatureRequired(UUID schoolId) {
		return this.settings.getBoolean(SECOND_SIGNATURE, SettingScope.school(schoolId));
	}

	/** The languages a document of the school may be printed in: the country's that the server has texts for, and the fallback. */
	private List<String> languages(UUID schoolId) {
		Set<String> country = this.countries.forSchool(schoolId).languageCodes();
		return this.locales.codes().stream().filter((c) -> c.equals(SupportedLocales.FALLBACK) || country.contains(c)).toList();
	}

	private String language(UUID schoolId, String requested, SnapshotBuilder.Template template) {
		List<String> allowed = languages(schoolId);
		if (requested != null) {
			if (!allowed.contains(requested)) {
				throw ApiException.badRequest("reportcards.language_unsupported");
			}
			return requested;
		}
		if (template.layout().language() != null && allowed.contains(template.layout().language())) {
			return template.layout().language();
		}
		String own = this.jdbc.sql("select default_language_code from schools where id = :id")
			.param("id", schoolId)
			.query(String.class)
			.single();
		return allowed.contains(own) ? own : SupportedLocales.FALLBACK;
	}

	private LocalDate today(UUID schoolId) {
		return LocalDate.ofInstant(this.clock.instant(), this.countries.schoolZone(schoolId));
	}

	// --- report cards ----------------------------------------------------------------------------------------

	/**
	 * Report cards of a class and period, one transaction per student, so that one card that cannot be made does not stop the
	 * others. Repeating the call changes nothing unless {@code replace} is set.
	 */
	public ClassIssueResult issueReportCards(CurrentUser user, UUID schoolId, UUID classId, ClassIssueRequest request) {
		this.access.requireIssue(user, schoolId);
		ClassRef cls = this.classes.find(classId)
			.filter((c) -> c.schoolId().equals(schoolId))
			.orElseThrow(() -> ApiException.notFound("reportcards.class_not_found"));
		boolean periodOfClass = this.jdbc.sql("""
				select exists (select 1 from academic_periods where id = :period and school_id = :school and academic_year_id = :year)""")
			.param("period", request.academicPeriodId())
			.param("school", schoolId)
			.param("year", cls.academicYearId())
			.query(Boolean.class)
			.single();
		if (!periodOfClass) {
			throw ApiException.badRequest("reportcards.period_invalid");
		}
		SnapshotBuilder.Template template = this.templates.resolve(schoolId, DocumentType.REPORT_CARD, request.templateId());
		String language = language(schoolId, request.language(), template);
		boolean second = secondSignatureRequired(schoolId);
		this.keys.requireReady();
		Set<UUID> published = new LinkedHashSet<>(this.results.studentsWithResults(schoolId, classId, request.academicPeriodId()));
		Set<UUID> wanted = (request.studentIds() == null || request.studentIds().isEmpty()) ? published : new LinkedHashSet<>(request.studentIds());
		if (wanted.isEmpty()) {
			throw ApiException.conflict("reportcards.nothing_to_issue");
		}
		this.limiter.consume("reportcards-issue", user.userId().toString(), 30, Duration.ofMinutes(10), "reportcards.rate_limited",
				RateLimiter.FailureMode.CLOSED);
		boolean replace = Boolean.TRUE.equals(request.replace());
		List<ClassIssueItem> items = new ArrayList<>();
		for (UUID student : wanted) {
			if (!published.contains(student)) {
				items.add(new ClassIssueItem(student, IssueOutcome.NO_PUBLISHED_RESULT, null));
				continue;
			}
			try {
				items.add(this.tx.execute((status) -> reportCard(user, schoolId, classId, request.academicPeriodId(), student, template, language,
						second, replace)));
			}
			catch (ApiException ex) {
				if (!"reportcards.unprintable_text".equals(ex.code())) {
					throw ex;
				}
				items.add(new ClassIssueItem(student, IssueOutcome.UNPRINTABLE_TEXT, null));
			}
		}
		this.tx.executeWithoutResult((status) -> this.audit.record(AuditEntry.of("reportcards.class_issue", AuditOutcome.SUCCESS)
			.target("class", classId)
			.school(schoolId)
			.metadata("periodId", request.academicPeriodId().toString())
			.metadata("issued", items.stream().filter((x) -> x.outcome() == IssueOutcome.ISSUED).count())
			.metadata("awaitingSignature", items.stream().filter((x) -> x.outcome() == IssueOutcome.AWAITING_SIGNATURE).count())
			.metadata("replace", replace)));
		return new ClassIssueResult(items);
	}

	private ClassIssueItem reportCard(CurrentUser user, UUID schoolId, UUID classId, UUID periodId, UUID student,
			SnapshotBuilder.Template template, String language, boolean second, boolean replace) {
		AdvisoryLocks.acquire(this.jdbc, "reportcards:" + student + ":" + classId + ":" + periodId);
		List<DocumentStore.Row> live = this.documents.liveReportCards(student, classId, periodId);
		DocumentStore.Row pending = live.stream().filter((r) -> r.status() == DocumentStatus.PENDING_SIGNATURE).findFirst().orElse(null);
		DocumentStore.Row issued = live.stream().filter((r) -> r.status() == DocumentStatus.ISSUED).findFirst().orElse(null);
		if (pending != null) {
			if (!replace) {
				return new ClassIssueItem(student, IssueOutcome.ALREADY_PENDING, pending.id());
			}
			this.documents.cancel(pending.id(), user.userId(), this.clock.instant());
		}
		else if (issued != null && !replace) {
			return new ClassIssueItem(student, IssueOutcome.ALREADY_ISSUED, issued.id());
		}
		DocumentSnapshot snapshot = this.snapshots
			.build(template, language, new SnapshotBuilder.Subject(schoolId, student, classId, periodId, List.of(), null, user.userId(),
					today(schoolId)))
			.orElse(null);
		if (snapshot == null) {
			return new ClassIssueItem(student, IssueOutcome.NO_PUBLISHED_RESULT, null);
		}
		UUID id = store(user, schoolId, student, DocumentType.REPORT_CARD, null, classId, periodId, null, template, language, snapshot,
				(issued != null) ? issued.id() : null);
		if (second) {
			return new ClassIssueItem(student, IssueOutcome.AWAITING_SIGNATURE, id);
		}
		issue(user, this.documents.lock(schoolId, id).orElseThrow(), snapshot, null);
		return new ClassIssueItem(student, IssueOutcome.ISSUED, id);
	}

	private UUID store(CurrentUser user, UUID schoolId, UUID student, DocumentType type, String serial, UUID classId, UUID periodId,
			String purpose, SnapshotBuilder.Template template, String language, DocumentSnapshot snapshot, UUID replacesId) {
		String text = this.json.writeValueAsString(snapshot);
		UUID id = this.documents.insert(new DocumentStore.NewDocument(schoolId, student, type, serial, classId, periodId, purpose,
				template.id(), template.version(), language, text, sha256(text.getBytes(StandardCharsets.UTF_8)), user.userId(),
				this.clock.instant(), replacesId));
		this.audit.record(AuditEntry.of("reportcards.prepare", AuditOutcome.SUCCESS)
			.target("school_document", id)
			.school(schoolId)
			.metadata("documentType", type.name())
			.metadata("replaces", (replacesId != null) ? replacesId.toString() : null));
		return id;
	}

	// --- transcripts -----------------------------------------------------------------------------------------

	/** A transcript is prepared here and issued by a second person's signature. */
	@Transactional
	public UUID prepareTranscript(CurrentUser user, UUID schoolId, UUID studentId, TranscriptRequestBody request) {
		this.access.requireIssue(user, schoolId);
		requireStudentOfSchool(schoolId, studentId);
		this.keys.requireReady();
		SnapshotBuilder.Template template = this.templates.resolve(schoolId, DocumentType.TRANSCRIPT, request.templateId());
		String language = language(schoolId, request.language(), template);
		if (request.replacesDocumentId() != null) {
			DocumentStore.Row old = this.documents.find(schoolId, request.replacesDocumentId()).orElse(null);
			if (old == null || old.type() != DocumentType.TRANSCRIPT || !DocumentRules.replaceable(old.type(), old.status())
					|| !old.studentId().equals(studentId)) {
				throw ApiException.badRequest("reportcards.replaces_invalid");
			}
		}
		if (request.requestId() != null) {
			boolean open = this.jdbc.sql("""
					select exists (select 1 from transcript_requests where id = :id and school_id = :school and student_id = :student
					  and status = 'OPEN')""")
				.param("id", request.requestId())
				.param("school", schoolId)
				.param("student", studentId)
				.query(Boolean.class)
				.single();
			if (!open) {
				throw ApiException.notFound("reportcards.request_not_found");
			}
		}
		this.limiter.consume("reportcards-issue", user.userId().toString(), 30, Duration.ofMinutes(10), "reportcards.rate_limited",
				RateLimiter.FailureMode.CLOSED);
		String serial = "TR-" + String.format(java.util.Locale.ROOT, "%06d", this.documents.nextSerial(schoolId));
		List<UUID> years = (request.academicYearIds() == null) ? List.of() : request.academicYearIds().stream().distinct().toList();
		DocumentSnapshot snapshot = this.snapshots
			.build(template, language, new SnapshotBuilder.Subject(schoolId, studentId, null, null, years, serial, user.userId(), today(schoolId)))
			.orElseThrow(() -> ApiException.conflict("reportcards.nothing_to_issue"));
		UUID id = store(user, schoolId, studentId, DocumentType.TRANSCRIPT, serial, null, null, request.purpose().name(), template, language,
				snapshot, request.replacesDocumentId());
		if (request.requestId() != null) {
			this.jdbc.sql("update transcript_requests set document_id = :document where id = :id")
				.param("document", id)
				.param("id", request.requestId())
				.update();
		}
		return id;
	}

	private void requireStudentOfSchool(UUID schoolId, UUID studentId) {
		boolean known = this.jdbc.sql("select exists (select 1 from school_students where school_id = :school and student_id = :student)")
			.param("school", schoolId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
		if (!known) {
			throw ApiException.notFound("reportcards.student_not_found");
		}
	}

	// --- the second person -------------------------------------------------------------------------------------

	/**
	 * Approves and issues a prepared document. Never by its preparer, and only while the results it holds are still the
	 * published ones.
	 */
	@Transactional
	public void sign(CurrentUser user, UUID schoolId, UUID documentId) {
		this.access.requireSign(user, schoolId);
		DocumentStore.Row row = this.documents.lock(schoolId, documentId)
			.orElseThrow(() -> ApiException.notFound("reportcards.document_not_found"));
		if (!DocumentRules.signable(row.status())) {
			throw ApiException.conflict("reportcards.document_status");
		}
		if (!DocumentRules.secondPerson(user.userId(), row.preparedBy(), row.studentId())) {
			throw ApiException.conflict("reportcards.signer_same_person");
		}
		this.keys.requireReady();
		DocumentSnapshot stored = read(row);
		SnapshotBuilder.Template template = this.templates.byId(row.templateId());
		DocumentSnapshot now = this.snapshots
			.build(template, row.language(), new SnapshotBuilder.Subject(schoolId, row.studentId(), row.classId(), row.academicPeriodId(),
					(row.type() == DocumentType.TRANSCRIPT) ? stored.years().stream().map(DocumentSnapshot.YearBlock::academicYearId).toList()
							: List.of(),
					row.serialNo(), row.preparedBy(), today(schoolId)))
			.orElse(null);
		if (now == null || !now.results().equals(stored.results())) {
			throw ApiException.conflict("reportcards.results_changed");
		}
		issue(user, row, stored, user.userId());
	}

	private DocumentSnapshot read(DocumentStore.Row row) {
		return this.json.readValue(row.snapshot(), DocumentSnapshot.class);
	}

	private void issue(CurrentUser user, DocumentStore.Row row, DocumentSnapshot snapshot, UUID signer) {
		DocumentKeys.Issued token = this.keys.issue(row.language());
		LocalDate on = today(row.schoolId());
		Instant at = this.clock.instant();
		String signerName = (signer != null) ? this.snapshots.personName(signer) : null;
		byte[] pdf = this.renderer.render(snapshot, new Options(Mode.OFFICIAL, token.url(),
				this.snapshots.date(snapshot.calendar(), snapshot.language(), on), signerName, 0, 0));
		String filename = (row.type() == DocumentType.TRANSCRIPT) ? "transcript-" + row.serialNo() + ".pdf" : "report-card.pdf";
		UUID mediaId = this.media.storeGenerated(new MediaService.GeneratedDocument(MediaPurpose.REPORT, MediaContext.school(row.schoolId()),
				user.userId(), filename, "application/pdf", pdf));
		// first the old one steps down: at most one issued report card per student, class and period at any moment
		if (row.replacesId() != null) {
			this.documents.supersede(row.replacesId(), user.userId(), at);
		}
		this.documents.markIssued(row.id(),
				new DocumentStore.Issue(token.hash(), token.keyId(), mediaId, sha256(pdf), signer, signerName, at, on));
		if (row.type() == DocumentType.TRANSCRIPT) {
			this.jdbc.sql("""
					update transcript_requests set status = 'FULFILLED', decided_by = :by, decided_at = :at
					where document_id = :document and status = 'OPEN'""")
				.param("by", user.userId())
				.param("at", java.sql.Timestamp.from(at))
				.param("document", row.id())
				.update();
		}
		this.audit.record(AuditEntry.of("reportcards.issue", AuditOutcome.SUCCESS)
			.target("school_document", row.id())
			.school(row.schoolId())
			.metadata("documentType", row.type().name())
			.metadata("replaces", (row.replacesId() != null) ? row.replacesId().toString() : null)
			.metadata("secondSignature", signer != null));
		tellFamily(row);
	}

	/** The student and their guardians learn that the school issued a document: the school's name, nothing about it. */
	private void tellFamily(DocumentStore.Row row) {
		Set<UUID> people = new LinkedHashSet<>(this.jdbc.sql("""
				select student_id from school_students where school_id = :school and student_id = :student and status in ('ACTIVE', 'GRADUATED')""")
			.param("school", row.schoolId())
			.param("student", row.studentId())
			.query(UUID.class)
			.list());
		people.addAll(this.jdbc.sql("""
				select distinct sg.guardian_id from student_guardians sg join school_students ss on ss.student_id = sg.student_id
				where ss.school_id = :school and ss.status in ('ACTIVE', 'TRANSFERRED', 'GRADUATED') and sg.student_id = :student
				  and sg.status = 'ACTIVE' and not sg.custody_restricted and sg.can_receive_notifications and sg.can_view_academics""")
			.param("school", row.schoolId())
			.param("student", row.studentId())
			.query(UUID.class)
			.list());
		if (people.isEmpty()) {
			return;
		}
		String school = this.jdbc.sql("select name from schools where id = :id").param("id", row.schoolId()).query(String.class).single();
		this.notifications.notify(NotificationRequest.to(NOTIFICATION, people)
			.args(school)
			.path("/documents")
			.school(row.schoolId())
			.source("school_document", row.id())
			// the child's id only (as the fee credit notices carry it): which of a guardian's children, never a name or a mark
			.data("studentId", row.studentId().toString())
			.build());
	}

	// --- ending ------------------------------------------------------------------------------------------------

	@Transactional
	public void cancel(CurrentUser user, UUID schoolId, UUID documentId) {
		this.access.requireIssueOrSign(user, schoolId);
		DocumentStore.Row row = this.documents.lock(schoolId, documentId)
			.orElseThrow(() -> ApiException.notFound("reportcards.document_not_found"));
		if (!DocumentRules.cancellable(row.status())) {
			throw ApiException.conflict("reportcards.document_status");
		}
		this.documents.cancel(row.id(), user.userId(), this.clock.instant());
		this.audit.record(AuditEntry.of("reportcards.cancel", AuditOutcome.SUCCESS)
			.target("school_document", row.id())
			.school(schoolId)
			.metadata("documentType", row.type().name()));
	}

	/** The document stops being valid: its PDF is no longer served and its code answers REVOKED. */
	@Transactional
	public void revoke(CurrentUser user, UUID schoolId, UUID documentId, RevocationReason reason) {
		this.access.requireIssue(user, schoolId);
		DocumentStore.Row row = this.documents.lock(schoolId, documentId)
			.orElseThrow(() -> ApiException.notFound("reportcards.document_not_found"));
		if (!DocumentRules.revocable(row.status())) {
			throw ApiException.conflict("reportcards.document_status");
		}
		this.documents.revoke(row.id(), user.userId(), this.clock.instant(), reason);
		this.audit.record(AuditEntry.of("reportcards.revoke", AuditOutcome.SUCCESS)
			.target("school_document", row.id())
			.school(schoolId)
			.metadata("documentType", row.type().name())
			.metadata("reason", reason.name()));
	}

	// --- printing from the snapshot ------------------------------------------------------------------------------

	/** What the document will look like (watermarked, without a verification code), for the person about to approve it. */
	@Transactional
	public byte[] preview(CurrentUser user, UUID schoolId, UUID documentId) {
		this.access.requireIssueOrSign(user, schoolId);
		DocumentStore.Row row = this.documents.find(schoolId, documentId)
			.orElseThrow(() -> ApiException.notFound("reportcards.document_not_found"));
		if (!DocumentRules.previewable(row.status())) {
			throw ApiException.conflict("reportcards.document_status");
		}
		return rendered(user, row, "reportcards.preview", new Options(Mode.PREVIEW, null, null, row.signerName(), 0, 0));
	}

	/** The values alone, to print onto the school's pre-printed stationery; the page can be shifted to fit a printer. */
	@Transactional
	public byte[] printData(CurrentUser user, UUID schoolId, UUID documentId, float offsetXMm, float offsetYMm) {
		this.access.requireIssue(user, schoolId);
		if (!(Math.abs(offsetXMm) <= MAX_OFFSET_MM && Math.abs(offsetYMm) <= MAX_OFFSET_MM)) {
			throw ApiException.badRequest("reportcards.offset_invalid");
		}
		DocumentStore.Row row = this.documents.find(schoolId, documentId)
			.orElseThrow(() -> ApiException.notFound("reportcards.document_not_found"));
		if (!DocumentRules.printable(row.status())) {
			throw ApiException.conflict("reportcards.document_status");
		}
		DocumentSnapshot snapshot = read(row);
		return rendered(user, row, "reportcards.print_data", new Options(Mode.DATA_ONLY, null,
				this.snapshots.date(snapshot.calendar(), snapshot.language(), row.issuedOn()), row.signerName(), offsetXMm, offsetYMm));
	}

	private byte[] rendered(CurrentUser user, DocumentStore.Row row, String action, Options options) {
		this.limiter.consume("reportcards-render", user.userId().toString(), 120, Duration.ofMinutes(10), "reportcards.rate_limited",
				RateLimiter.FailureMode.CLOSED);
		byte[] pdf = this.renderer.render(read(row), options);
		this.audit.record(AuditEntry.of(action, AuditOutcome.SUCCESS)
			.target("school_document", row.id())
			.school(row.schoolId())
			.metadata("documentType", row.type().name()));
		return pdf;
	}

	private static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
