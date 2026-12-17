package com.nemaz.school.support;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.reports.ReportRequest;
import com.nemaz.school.reports.ReportScope;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.ReportWriter;

/**
 * A report of a later milestone, registered through the {@link ReportSource} SPI only (U-34): proves that the facility knows no
 * report. School administrators ({@code school.settings.manage}) may run it; a test switches the permission off for everybody
 * ({@link #deny}), makes it write many rows, stop half way until released ({@link #blockAt}) or fail ({@link #failWith}), and reads
 * who was asked to write ({@link #generated}). Reset it in {@code @AfterEach} ({@link #reset}).
 */
public class ControllableReportSource implements ReportSource {

	public static final String TYPE = "TEST_REPORT";

	private final SchoolGate gate;

	private volatile int rows = 3;

	private volatile boolean denied;

	private volatile int blockAt = -1;

	private volatile CountDownLatch reached = new CountDownLatch(1);

	private volatile CountDownLatch release = new CountDownLatch(1);

	private volatile RuntimeException failure;

	private volatile int generated;

	public ControllableReportSource(SchoolGate gate) {
		this.gate = gate;
	}

	public void rows(int rows) {
		this.rows = rows;
	}

	/** Everybody loses the report's permission (as if their role were revoked). */
	public void deny(boolean denied) {
		this.denied = denied;
	}

	/** The generator stops at this row until {@link #release()}; {@link #awaitReached} says when it is there. */
	public void blockAt(int row) {
		this.blockAt = row;
	}

	public boolean awaitReached() throws InterruptedException {
		return this.reached.await(30, TimeUnit.SECONDS);
	}

	public void release() {
		this.release.countDown();
	}

	public void failWith(RuntimeException failure) {
		this.failure = failure;
	}

	public int generated() {
		return this.generated;
	}

	public void reset() {
		this.rows = 3;
		this.denied = false;
		this.blockAt = -1;
		this.reached = new CountDownLatch(1);
		this.release.countDown();
		this.release = new CountDownLatch(1);
		this.failure = null;
		this.generated = 0;
	}

	@Override
	public String type() {
		return TYPE;
	}

	@Override
	public ReportScope scope() {
		return ReportScope.SCHOOL;
	}

	@Override
	public List<Param> parameters() {
		return List.of(Param.optional("from", Param.Kind.DATE), Param.optional("code", Param.Kind.CODE));
	}

	@Override
	public void requireAccess(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
		if (this.denied) {
			throw ApiException.forbidden("report.access_lost");
		}
		this.gate.require(user, schoolId, Permissions.SCHOOL_SETTINGS_MANAGE);
	}

	@Override
	public void generate(ReportRequest request, ReportWriter writer) {
		this.generated++;
		if (this.failure != null) {
			throw this.failure;
		}
		request.expect(this.rows);
		writer.header(List.of("n", "value"));
		for (int i = 1; i <= this.rows; i++) {
			writer.row(i, "row-" + i);
			if (i == this.blockAt) {
				this.reached.countDown();
				try {
					if (!this.release.await(60, TimeUnit.SECONDS)) {
						throw new IllegalStateException("The test never released the report");
					}
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException(ex);
				}
			}
		}
	}

	@Override
	public String fileName(Map<String, String> parameters) {
		return "test-report.csv";
	}

}
