package com.nemaz.school.authorization;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.nemaz.school.authorization.MatrixRecorder.Entry;

/**
 * Renders {@code docs/security/Authorization_Matrix.md} (readable tables) and {@code docs/security/authorization_matrix.csv} (the
 * full grid, one column per persona) from what the matrix did. Pure and deterministic: the same entries and endpoints always give
 * the same text (sorted, no dates, no ids), so the committed files can be compared with a fresh render.
 */
final class MatrixDocument {

	/** An HTTP endpoint of the application. {@code module} is the package after {@code com.nemaz.school}. */
	record Endpoint(String method, String path, String module, String handler) {

		String key() {
			return this.method + " " + this.path;
		}

	}

	static final String REGENERATE = "npm run authz:matrix -w school-backend";

	private MatrixDocument() {
	}

	static String markdown(List<Entry> entries, List<Endpoint> endpoints, Map<String, String> allowList) {
		Map<String, Endpoint> byKey = new TreeMap<>();
		endpoints.forEach((e) -> byKey.put(e.key(), e));
		List<Row> rows = rows(entries, byKey);
		Set<String> covered = rows.stream().map(Row::key).collect(Collectors.toCollection(TreeSet::new));
		Set<String> withSuccess = rows.stream().filter((r) -> r.entry().hasSuccess()).map(Row::key).collect(Collectors.toCollection(TreeSet::new));
		Set<String> denialOnly = new TreeSet<>(covered);
		denialOnly.removeAll(withSuccess);
		long main = entries.stream().filter((e) -> e.suite().equals("main")).count();
		long moderation = entries.size() - main;

		StringBuilder md = new StringBuilder(64_000);
		md.append("<!-- GENERATED FILE: do not edit by hand. Regenerate with `").append(REGENERATE).append("`.\n");
		md.append("     Source: AuthorizationMatrixTest (apps/backend/src/test/java/com/nemaz/school/authorization). -->\n\n");
		md.append("# Authorization matrix\n\n");
		md.append("Generated from `AuthorizationMatrixTest`: every case calls one endpoint as every persona and the test asserts the status\n");
		md.append("listed here, so this document is what the code **does**, not what anybody hoped. Regenerate with\n");
		md.append("`").append(REGENERATE).append("` (or run `AuthorizationMatrixTest` with `-Dmatrix.write=true`); the test fails when the\n");
		md.append("committed file is out of date. The same data as a full grid (one column per persona) is in\n");
		md.append("[`authorization_matrix.csv`](authorization_matrix.csv).\n\n");

		md.append("## Summary\n\n| | Count |\n|---|---:|\n");
		md.append("| HTTP endpoints under `/api` (from the Spring handler mappings) | ").append(endpoints.size()).append(" |\n");
		md.append("| Endpoints with at least one matrix case | ").append(covered.size()).append(" |\n");
		md.append("| Endpoints outside the matrix on the justified allow-list | ").append(allowList.size()).append(" |\n");
		md.append("| Endpoints whose cases expect no persona to succeed (denial or not-found rows only) | ").append(denialOnly.size()).append(" |\n");
		md.append("| Matrix cases | ").append(entries.size()).append(" (").append(main).append(" in the main suite, ").append(moderation)
			.append(" in the moderation and safeguarding suite) |\n");
		md.append("| Personas | ").append(MatrixPersonas.all().size()).append(" (").append(MatrixPersonas.all().size() - MatrixPersonas.EXTRA.size())
			.append(" fixture personas, ").append(MatrixPersonas.EXTRA.size()).append(" more in the moderation suite) plus the anonymous caller |\n\n");

		md.append("## How to read the tables\n\n");
		md.append("- **401**: no valid sign-in (and the suspended account). **403**: signed in, the school or object is visible to the\n");
		md.append("  caller, but the permission is missing. **404**: the caller must not learn that the school, class or object exists (tenant\n");
		md.append("  hiding) or the object does not exist. **409/422/400**: the caller passed authorization and the request itself was refused.\n");
		md.append("- Each cell lists the personas that get a status other than the most common one; **all others** is exact (the legend below\n");
		md.append("  names every persona of the suite). The anonymous caller is shown separately.\n");
		md.append("- A case that sends an unknown id on purpose (to prove the permission check comes first) shows 404 for the allowed\n");
		md.append("  personas: the **Endpoints whose cases expect no persona to succeed** list at the end names them; their success path is\n");
		md.append("  asserted in the module tests.\n\n");

		md.append("## Personas\n\n| Persona | Role | Scope | School membership / link |\n|---|---|---|---|\n");
		MatrixPersonas.LEGEND.forEach((name, d) -> md.append("| `").append(name).append("` | ").append(cell(d[0])).append(" | ").append(cell(d[1]))
			.append(" | ").append(cell(d[2])).append(" |\n"));
		md.append("| anonymous | no token | | |\n\n");

		Map<String, List<Row>> byModule = new TreeMap<>();
		rows.forEach((r) -> byModule.computeIfAbsent(r.module(), (k) -> new ArrayList<>()).add(r));
		Map<String, Long> endpointsPerModule = endpoints.stream().collect(Collectors.groupingBy(Endpoint::module, TreeMap::new, Collectors.counting()));
		md.append("## Endpoints by module\n\n");
		for (String module : new TreeSet<>(byModule.keySet())) {
			List<Row> moduleRows = byModule.get(module);
			long coveredHere = moduleRows.stream().map(Row::key).distinct().count();
			md.append("### ").append(module).append("\n\n");
			md.append(coveredHere).append(" of ").append(endpointsPerModule.getOrDefault(module, 0L)).append(" endpoints have a matrix case; ")
				.append(moduleRows.size()).append(" cases.\n\n");
			md.append("| Endpoint | Case | Expected status |\n|---|---|---|\n");
			String last = "";
			for (Row r : moduleRows) {
				String endpoint = "`" + r.key() + "`";
				md.append("| ").append(endpoint.equals(last) ? "″" : endpoint).append(" | ").append(cell(r.entry().name())).append(" | ")
					.append(statuses(r.entry())).append(" |\n");
				last = endpoint;
			}
			md.append("\n");
		}

		md.append("## Endpoints outside the matrix\n\n");
		md.append("Allow-listed in `MatrixAllowList` with the reason; the coverage guard fails for any other endpoint without a case.\n\n");
		if (allowList.isEmpty()) {
			md.append("None.\n\n");
		}
		else {
			md.append("| Endpoint | Why it has no case |\n|---|---|\n");
			new TreeMap<>(allowList).forEach((k, v) -> md.append("| `").append(k).append("` | ").append(cell(v)).append(" |\n"));
			md.append("\n");
		}

		md.append("## Endpoints whose cases expect no persona to succeed\n\n");
		md.append("Every case below proves a refusal only (an unknown or invalid object was sent on purpose); the permission check is\n");
		md.append("covered, the successful path is not part of the matrix.\n\n");
		if (denialOnly.isEmpty()) {
			md.append("None.\n");
		}
		else {
			md.append("| Endpoint |\n|---|\n");
			denialOnly.forEach((k) -> md.append("| `").append(k).append("` |\n"));
		}
		return md.toString();
	}

	static String csv(List<Entry> entries, List<Endpoint> endpoints) {
		Map<String, Endpoint> byKey = new TreeMap<>();
		endpoints.forEach((e) -> byKey.put(e.key(), e));
		List<String> personas = MatrixPersonas.all();
		StringBuilder csv = new StringBuilder(64_000);
		csv.append("module,method,path,suite,case");
		personas.forEach((p) -> csv.append(',').append(p));
		csv.append(",ANONYMOUS\n");
		for (Row r : rows(entries, byKey)) {
			csv.append(field(r.module())).append(',').append(r.entry().method().name()).append(',').append(field(r.path())).append(',')
				.append(r.entry().suite()).append(',').append(field(r.entry().name()));
			for (String p : personas) {
				Integer status = r.entry().expected().get(p);
				csv.append(',').append(status == null ? "" : status.toString());
			}
			csv.append(',').append(r.entry().anonymous()).append('\n');
		}
		return csv.toString();
	}

	private record Row(String module, String path, Entry entry) {

		String key() {
			return this.entry.method().name() + " " + this.path;
		}

	}

	private static List<Row> rows(List<Entry> entries, Map<String, Endpoint> byKey) {
		List<Row> rows = new ArrayList<>();
		for (Entry e : entries) {
			for (String pattern : new TreeSet<>(e.patterns())) {
				Endpoint endpoint = byKey.get(e.method().name() + " " + pattern);
				rows.add(new Row(endpoint == null ? "unmapped" : endpoint.module(), pattern, e));
			}
		}
		rows.sort(Comparator.comparing(Row::module)
			.thenComparing(Row::path)
			.thenComparing((r) -> r.entry().method().name())
			.thenComparing((r) -> r.entry().name())
			.thenComparing((r) -> r.entry().suite()));
		return rows;
	}

	/** "200: A, B; 403: all others" with the anonymous caller last. */
	private static String statuses(Entry entry) {
		Map<Integer, List<String>> groups = new TreeMap<>();
		for (String persona : MatrixPersonas.all()) {
			Integer status = entry.expected().get(persona);
			if (status != null) {
				groups.computeIfAbsent(status, (k) -> new ArrayList<>()).add(persona);
			}
		}
		int most = groups.entrySet()
			.stream()
			.max(Comparator.<Map.Entry<Integer, List<String>>>comparingInt((g) -> g.getValue().size()).thenComparingInt(Map.Entry::getKey))
			.map(Map.Entry::getKey)
			.orElse(0);
		Map<Integer, String> parts = new LinkedHashMap<>();
		groups.forEach((status, names) -> {
			if (status != most) {
				parts.put(status, "**" + status + "**: " + names.stream().map((n) -> "`" + n + "`").collect(Collectors.joining(", ")));
			}
		});
		StringBuilder out = new StringBuilder();
		parts.values().forEach((p) -> out.append(p).append("<br>"));
		out.append("**").append(most).append("**: ").append(parts.isEmpty() ? "every persona" : "all others");
		out.append("<br>anonymous **").append(entry.anonymous()).append("**");
		return out.toString();
	}

	private static String cell(String text) {
		return text.replace("|", "\\|").replace("\n", " ");
	}

	private static String field(String text) {
		return text.contains(",") || text.contains("\"") ? "\"" + text.replace("\"", "\"\"") + "\"" : text;
	}

}
