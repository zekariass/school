package com.nemaz.school.reports.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.reports.ReportScope;
import com.nemaz.school.reports.ReportSource;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Shapes of the background report jobs (U-34). */
public final class ReportJobModels {

	private ReportJobModels() {
	}

	public enum Status {

		QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED, EXPIRED

	}

	/** A row of {@code report_jobs}. Never leaves the module: {@link ReportJobView} is what clients see. */
	record Job(UUID id, ReportScope scope, UUID schoolId, UUID requestedBy, String type, Map<String, String> parameters, String locale,
			Status status, long rowsWritten, Long rowsTotal, boolean cancelRequested, int attempts, UUID resultMediaId, String fileName,
			Long sizeBytes, String failureCode, Instant createdAt, Instant startedAt, Instant finishedAt, Instant expiresAt) {

		@Override
		public String toString() {
			return "Job[" + this.id + "]";
		}

	}

	public record StartReportRequest(@NotBlank @Size(max = 64) @Schema(description = "A code from the list of report types") String type,
			@Schema(description = "The report's parameters: ids, ISO dates, years and codes only (the types list names them)") Map<String, String> parameters) {
	}

	public record ParamView(@NotNull String name, @NotNull ReportSource.Param.Kind kind, boolean required) {
	}

	public record ReportTypeView(@NotNull String type, @NotNull ReportScope scope, @NotNull List<ParamView> parameters) {
	}

	@Schema(description = "A background report. Poll it while QUEUED or RUNNING. When COMPLETED, mediaId is the file: ask GET /media/{mediaId}/url for a short, uncached download link; it works only for the person who asked and only while they still hold the report's permission (404 otherwise).")
	public record ReportJobView(@NotNull UUID id, @NotNull ReportScope scope, UUID schoolId, @NotNull String type, @NotNull Status status,
			@NotNull Map<String, String> parameters, @Schema(description = "Data rows written so far") long rowsWritten,
			@Schema(description = "The rows expected, when the report knows") Long rowsTotal,
			@Schema(description = "0 to 100 when the total is known, absent otherwise") Integer progressPercent,
			@Schema(description = "A stable code of why it FAILED") String failureCode,
			@Schema(description = "The same, in the reader's language") String failureMessage, boolean cancelRequested,
			@NotNull Instant createdAt, Instant startedAt, Instant finishedAt,
			@Schema(description = "When the file is deleted (COMPLETED only)") Instant expiresAt,
			@Schema(description = "The file, while COMPLETED and not expired") UUID mediaId, String fileName, Long sizeBytes) {
	}

}
