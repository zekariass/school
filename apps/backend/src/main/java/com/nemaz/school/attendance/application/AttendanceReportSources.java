package com.nemaz.school.attendance.application;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.reports.ReportRequest;
import com.nemaz.school.reports.ReportScope;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.ReportWriter;

import org.springframework.stereotype.Component;

/**
 * The attendance reports that can run in the background (U-34): the summary per student and class (the {@code report.csv} export)
 * and the per-period summary, each the same code as its CSV endpoint and with the same access check ({@link AttendanceReports}: the
 * teachers of the class, or {@code school.attendance.read}, and the attendance module on). The staff attendance exports stay
 * synchronous (a school has a few hundred staff).
 */
public final class AttendanceReportSources {

	static final String SUMMARY = "ATTENDANCE_SUMMARY";

	static final String PERIOD = "PERIOD_ATTENDANCE";

	private AttendanceReportSources() {
	}

	abstract static class Base implements ReportSource {

		final AttendanceReports reports;

		private final String type;

		Base(AttendanceReports reports, String type) {
			this.reports = reports;
			this.type = type;
		}

		@Override
		public String type() {
			return this.type;
		}

		@Override
		public ReportScope scope() {
			return ReportScope.SCHOOL;
		}

		@Override
		public void requireAccess(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
			String classId = parameters.get("classId");
			this.reports.requireReportAccess(user, schoolId, (classId != null) ? UUID.fromString(classId) : null);
		}

		@Override
		public Map<String, String> normalize(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
			return this.reports.normalizeParameters(schoolId, parameters);
		}

	}

	@Component
	static class Summary extends Base {

		Summary(AttendanceReports reports) {
			super(reports, SUMMARY);
		}

		@Override
		public List<Param> parameters() {
			return List.of(Param.optional("from", Param.Kind.DATE), Param.optional("to", Param.Kind.DATE),
					Param.optional("classId", Param.Kind.ID), Param.optional("studentId", Param.Kind.ID));
		}

		@Override
		public void generate(ReportRequest request, ReportWriter writer) {
			this.reports.generateSummary(request.schoolId(), request.parameters(), writer);
		}

		@Override
		public String fileName(Map<String, String> parameters) {
			return "attendance-report-" + parameters.get("from") + "-" + parameters.get("to") + ".csv";
		}

	}

	@Component
	static class Period extends Base {

		Period(AttendanceReports reports) {
			super(reports, PERIOD);
		}

		@Override
		public List<Param> parameters() {
			return List.of(Param.optional("from", Param.Kind.DATE), Param.optional("to", Param.Kind.DATE),
					Param.optional("classId", Param.Kind.ID), Param.optional("slot", Param.Kind.CODE),
					Param.optional("subjectId", Param.Kind.ID));
		}

		@Override
		public void generate(ReportRequest request, ReportWriter writer) {
			this.reports.generatePeriod(request.schoolId(), request.parameters(), writer);
		}

		@Override
		public String fileName(Map<String, String> parameters) {
			return "attendance-period-report-" + parameters.get("from") + "-" + parameters.get("to") + ".csv";
		}

	}

}
