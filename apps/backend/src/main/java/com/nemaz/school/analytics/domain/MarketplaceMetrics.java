package com.nemaz.school.analytics.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.nemaz.school.analytics.domain.AnalyticsMetrics.Kind;
import com.nemaz.school.analytics.domain.AnalyticsMetrics.Metric;

/**
 * The tutor marketplace's daily counts (M49, docs/Tutor_Marketplace.md section 10; D44 rules): per <b>country</b> and country-local day
 * ({@code analytics_marketplace_daily}), because the marketplace has no school. Money is not here: the finance reports read it live from
 * the ledgers. A dimension is a closed code:
 * <ul>
 * <li>the offering, {@code <TEACHING>_<MODE>}: {@code INDIVIDUAL_ONLINE}, {@code GROUP_ONLINE}, {@code INDIVIDUAL_HOME};</li>
 * <li>classroom minutes, {@code <TEACHING>_<MEDIA>}: {@code INDIVIDUAL_VIDEO}, {@code INDIVIDUAL_AUDIO}, {@code GROUP_VIDEO},
 * {@code GROUP_AUDIO};</li>
 * <li>the listing runs' snapshot: the run's status.</li>
 * </ul>
 */
public final class MarketplaceMetrics {

	/** Tutor profiles created that day (registered tutors), by the tutor's country. */
	public static final String TUTORS_REGISTERED = "marketplace.tutors.registered";

	/** Listing trials started that day. */
	public static final String TRIALS_STARTED = "marketplace.trials.started";

	/** Listing invoices paid that day (paid periods bought). */
	public static final String RUNS_PAID = "marketplace.runs.paid";

	/** Tutors by the status of their latest listing run when the job ran (TRIALING, ACTIVE, PAST_DUE, EXPIRED, SUSPENDED, CANCELLED). */
	public static final String RUNS_BY_STATUS = "marketplace.runs.status";

	/** Individual online lessons paid that day (verified successful payments). */
	public static final String BOOKINGS_PAID = "marketplace.bookings.paid";

	/** Weekly times of group classes published that day. */
	public static final String GROUP_SECTIONS_PUBLISHED = "marketplace.group_sections.published";

	/** Group enrolments paid that day. */
	public static final String GROUP_ENROLMENTS_PAID = "marketplace.group_enrolments.paid";

	/** Home tutorial requests made that day. */
	public static final String HOME_REQUESTS = "marketplace.home_requests.created";

	/** count = classroom seats measured in rooms opened that day, sum = their seconds of the media (audio or video). */
	public static final String CLASSROOM_SECONDS = "marketplace.classroom.seconds";

	/** Disputes families opened that day (M47c), by teaching type: INDIVIDUAL_ONLINE (a lesson) or GROUP_ONLINE (one enrolment's session). */
	public static final String DISPUTES_OPENED = "marketplace.disputes.opened";

	/** Disputes decided that day for the family (outcome REFUNDED), by teaching type. */
	public static final String DISPUTES_REFUNDED = "marketplace.disputes.refunded";

	/** Held group sessions finance refunded that day after settlement (one per enrolment and session), GROUP_ONLINE. */
	public static final String SESSION_REFUNDS = "marketplace.session_refunds.platform";

	public static final List<Metric> ALL = List.of(
			new Metric(TUTORS_REGISTERED, Kind.COUNTER, false, false, "Tutor profiles created"),
			new Metric(TRIALS_STARTED, Kind.COUNTER, false, false, "Listing trials started"),
			new Metric(RUNS_PAID, Kind.COUNTER, false, false, "Listing invoices paid"),
			new Metric(RUNS_BY_STATUS, Kind.GAUGE, false, true, "Tutors by the status of their latest listing run"),
			new Metric(BOOKINGS_PAID, Kind.COUNTER, false, false, "Individual online lessons paid"),
			new Metric(GROUP_SECTIONS_PUBLISHED, Kind.COUNTER, false, false, "Group class weekly times published"),
			new Metric(GROUP_ENROLMENTS_PAID, Kind.COUNTER, false, false, "Group enrolments paid"),
			new Metric(HOME_REQUESTS, Kind.COUNTER, false, false, "Home tutorial requests made"),
			new Metric(CLASSROOM_SECONDS, Kind.COUNTER, true, false, "Classroom seats measured and their seconds, by teaching type and media"),
			new Metric(DISPUTES_OPENED, Kind.COUNTER, false, false, "Disputes opened by families, by teaching type"),
			new Metric(DISPUTES_REFUNDED, Kind.COUNTER, false, false, "Disputes decided for the family (refunded), by teaching type"),
			new Metric(SESSION_REFUNDS, Kind.COUNTER, false, false, "Held group sessions refunded by finance after settlement"));

	private static final Map<String, Metric> BY_NAME = byName();

	private MarketplaceMetrics() {
	}

	private static Map<String, Metric> byName() {
		Map<String, Metric> map = new LinkedHashMap<>();
		ALL.forEach((m) -> map.put(m.name(), m));
		return Map.copyOf(map);
	}

	public static Metric get(String name) {
		return BY_NAME.get(name);
	}

}
