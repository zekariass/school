package com.nemaz.school.reports.application;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.reports.application.ReportJobModels.Job;

import org.springframework.stereotype.Component;

/**
 * The background reports' data-subject hook (M21a checklist).
 * <p>
 * <b>Export:</b> the person's own jobs, as a list: the code of the report, its state, the dates and the number of rows. Never the
 * file (it holds other people's data, children's among it, and expires after a few days), never the parameters' values beyond what
 * the person typed themselves (dates and ids), and never another person's job.
 * <p>
 * <b>Erasure:</b> every job of the person is removed and its file discarded (a job still running loses its lease and stops writing).
 * A job of a school under a legal hold is left alone ({@code LEGAL_HOLD}).
 */
@Component
class ReportDataSubject implements PersonalDataHook {

	private final ReportJobStore store;

	private final MediaService media;

	ReportDataSubject(ReportJobStore store, MediaService media) {
		this.store = store;
		this.media = media;
	}

	@Override
	public String module() {
		return "reports";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		List<Map<String, Object>> jobs = this.store.ofUser(subject.userId()).stream().map((job) -> {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("id", job.id().toString());
			row.put("report", job.type());
			if (job.schoolId() != null) {
				row.put("schoolId", job.schoolId().toString());
			}
			row.put("status", job.status().name());
			row.put("requestedAt", job.createdAt().toString());
			if (job.finishedAt() != null) {
				row.put("finishedAt", job.finishedAt().toString());
			}
			row.put("rows", job.rowsWritten());
			row.put("parameters", job.parameters());
			return row;
		}).toList();
		return jobs.isEmpty() ? ExportSection.empty(module()) : new ExportSection(module(), Map.of("reportJobs", jobs));
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = false;
		for (Job job : this.store.ofUserForUpdate(context.subjectUserId())) {
			if (context.schoolHeld(job.schoolId())) {
				kept.add(RetainedReason.LEGAL_HOLD);
				continue;
			}
			any = true;
			this.store.delete(job.id());
			if (job.resultMediaId() != null) {
				this.media.discard(job.resultMediaId());
			}
		}
		return (!any && !kept.isEmpty()) ? ErasureResult.retained(kept) : ErasureResult.of(any, kept);
	}

}
