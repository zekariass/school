package com.nemaz.school.payments.application;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.reports.ReportRequest;
import com.nemaz.school.reports.ReportScope;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.ReportWriter;

import org.springframework.stereotype.Component;

/**
 * The payment reconciliation report as a platform report that can run in the background (U-34): the file of
 * {@code GET /platform/payments/reconciliation.csv} without its 50,000 row cap. Same permission ({@code platform.payments.read} at
 * the platform), same range and provider checks, same rows, written by the same code ({@link PaymentReconciliationReport}); the
 * export is audited with {@code background: true}.
 */
@Component
class PaymentReportSource implements ReportSource {

	static final String TYPE = "PAYMENT_RECONCILIATION";

	private final PaymentReconciliationReport report;

	private final AccessControl access;

	PaymentReportSource(PaymentReconciliationReport report, AccessControl access) {
		this.report = report;
		this.access = access;
	}

	@Override
	public String type() {
		return TYPE;
	}

	@Override
	public ReportScope scope() {
		return ReportScope.PLATFORM;
	}

	@Override
	public List<Param> parameters() {
		return List.of(Param.required("from", Param.Kind.DATE), Param.required("to", Param.Kind.DATE), Param.optional("providerCode", Param.Kind.CODE));
	}

	@Override
	public void requireAccess(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
		this.access.require(user, Permissions.PLATFORM_PAYMENTS_READ, AccessScope.platform());
	}

	@Override
	public Map<String, String> normalize(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
		this.report.check(date(parameters, "from"), date(parameters, "to"), parameters.get("providerCode"));
		return new LinkedHashMap<>(parameters);
	}

	@Override
	public void generate(ReportRequest request, ReportWriter writer) {
		LocalDate from = date(request.parameters(), "from");
		LocalDate to = date(request.parameters(), "to");
		String provider = request.parameters().get("providerCode");
		this.report.write(from, to, provider, writer);
		this.report.audit(from, to, provider, writer.rows(), true);
	}

	@Override
	public String fileName(Map<String, String> parameters) {
		return "payment-reconciliation-" + parameters.get("from") + "-" + parameters.get("to") + ".csv";
	}

	private static LocalDate date(Map<String, String> parameters, String name) {
		String value = parameters.get(name);
		return (value != null) ? LocalDate.parse(value) : null;
	}

}
