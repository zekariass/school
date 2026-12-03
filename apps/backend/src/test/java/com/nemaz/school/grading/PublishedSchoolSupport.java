package com.nemaz.school.grading;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpMethod;

/**
 * The grading test school with published terms, for the modules that build on published results (report cards, M41): marks are
 * entered, marklists published and the class's period results computed and published through the real endpoints.
 */
public abstract class PublishedSchoolSupport extends MarklistTestSupport {

	protected static String schoolUrl(G g) {
		return g.base();
	}

	protected static String classUrl(G g, UUID classId) {
		return g.cls(classId);
	}

	/** Maths and English of class 1A in a period, then the period results of the class, all published. */
	protected void publishTerm(G g, UUID period, Map<UUID, Integer> maths, Map<UUID, Integer> english) throws Exception {
		published(g, g.class1A(), g.maths(), period, g.lead(), maths);
		published(g, g.class1A(), g.english(), period, g.lead(), english);
		publishPeriod(g, period);
	}

	protected void publishPeriod(G g, UUID period) throws Exception {
		computeResults(g, g.class1A(), period, g.lead());
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-results/publish", g.lead(), map("academicPeriodId", period), 200);
	}

}
