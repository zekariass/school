package com.nemaz.school.authorization;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpMethod;

/**
 * What {@link AuthorizationMatrixTest} did, kept for the coverage guard and the generated document
 * ({@code docs/security/Authorization_Matrix.md}): for every case the endpoint pattern(s) its requests were routed to (read from
 * the request, so it is the controller mapping and not a guess from the URL), and the expected status of every persona.
 * Filled while the matrix runs; one JVM, one test class, so a static list is enough.
 */
final class MatrixRecorder {

	/**
	 * One matrix case after it ran.
	 *
	 * @param suite the group of cases ("main" or "moderation")
	 * @param patterns the endpoint patterns (e.g. {@code /api/v1/schools/{schoolId}/classes}) the case's requests reached
	 * @param expected the expected status per persona (every persona of the suite; the suspended user included)
	 * @param anonymous the expected status of an anonymous caller
	 */
	record Entry(String suite, String name, HttpMethod method, Set<String> patterns, Map<String, Integer> expected,
			int anonymous) {

		boolean hasSuccess() {
			return this.expected.values().stream().anyMatch((s) -> s >= 200 && s < 300)
					|| (this.anonymous >= 200 && this.anonymous < 300);
		}

	}

	private static final List<Entry> ENTRIES = Collections.synchronizedList(new ArrayList<>());

	private MatrixRecorder() {
	}

	static void reset(String suite) {
		ENTRIES.removeIf((e) -> e.suite().equals(suite));
	}

	static void add(Entry entry) {
		ENTRIES.add(entry);
	}

	static List<Entry> entries() {
		synchronized (ENTRIES) {
			return List.copyOf(ENTRIES);
		}
	}

}
