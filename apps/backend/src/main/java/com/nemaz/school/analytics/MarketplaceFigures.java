package com.nemaz.school.analytics;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The tutor marketplace's daily counts (M49, D44 rules), for the finance and operations reports of the {@code tutoring} module: stored
 * per country and country-local day by the nightly job ({@code analytics.daily}), read here summed over a range. Counts and codes only;
 * money is read live from the ledgers by the reports themselves.
 */
public interface MarketplaceFigures {

	/**
	 * One figure over a range: a counter summed over its days, a gauge (a snapshot) as its latest stored day not after the range's end.
	 *
	 * @param dimension a closed code ({@code INDIVIDUAL_ONLINE}, {@code GROUP_VIDEO}, a run status) or empty
	 * @param sum the summed total for a metric that carries one (seconds), else null
	 */
	record Figure(String metric, String dimension, long count, Long sum) {
	}

	/** The figures of {@code from..to} (country-local dates, inclusive), of one country or (null) of every country. */
	List<Figure> figures(LocalDate from, LocalDate to, String countryCode);

	/** Each metric's one-sentence description, in documentation order. */
	Map<String, String> metricDescriptions();

	/** Recomputes the country's days now (operators and tests; the nightly job does the newest days by itself); the rows stored. */
	int recompute(String countryCode, LocalDate from, LocalDate to);

}
