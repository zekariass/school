package com.nemaz.school.library.application;

import java.util.List;
import java.util.Map;

import com.nemaz.school.common.error.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The pure validation rules of the library (texts, links, vocabularies); the API tests cover the rest. */
class LibraryRulesTest {

	@Test
	void onlyPlainHttpAndHttpsLinksPass() {
		assertThat(LibraryRules.externalUrl("https://example.org/a?b=c#d")).isEqualTo("https://example.org/a?b=c#d");
		assertThat(LibraryRules.externalUrl("  http://localhost:8080/x ")).isEqualTo("http://localhost:8080/x");
		for (String bad : List.of("javascript:alert(1)", "JAVASCRIPT:alert(1)", "data:text/html,x", "file:///etc/passwd", "ftp://a.org", "//a.org",
				"/relative", "https://u:p@a.org", "https://a.org/with space", "https://a.org/a\nb", "https:///x", "", "   ")) {
			assertThatThrownBy(() -> LibraryRules.externalUrl(bad)).as(bad).isInstanceOf(ApiException.class);
		}
		assertThatThrownBy(() -> LibraryRules.externalUrl(null)).isInstanceOf(ApiException.class);
	}

	@Test
	void textsAreCleanedAndBounded() {
		assertThat(LibraryRules.title("  A‮title\n")).isEqualTo("Atitle");
		assertThatThrownBy(() -> LibraryRules.title("   ")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> LibraryRules.title("x".repeat(201))).isInstanceOf(ApiException.class);
		assertThat(LibraryRules.description("   ")).isNull();
		assertThat(LibraryRules.isbn("978-3-16-148410-0")).isEqualTo("978-3-16-148410-0");
		assertThatThrownBy(() -> LibraryRules.isbn("<script>")).isInstanceOf(ApiException.class);
	}

	@Test
	void vocabulariesAreClosed() {
		assertThat(LibraryRules.resourceType(" video ")).isEqualTo("VIDEO");
		assertThatThrownBy(() -> LibraryRules.resourceType("MOVIE")).isInstanceOf(ApiException.class);
		assertThat(LibraryRules.licenseType(null)).isEqualTo("UNKNOWN");
		assertThatThrownBy(() -> LibraryRules.licenseType("ALL_RIGHTS")).isInstanceOf(ApiException.class);
		assertThat(LibraryRules.audienceRoles(null)).isEqualTo(List.of("STUDENT", "TEACHER", "GUARDIAN"));
		assertThat(LibraryRules.audienceRoles(List.of("guardian", "GUARDIAN"))).isEqualTo(List.of("GUARDIAN"));
		assertThatThrownBy(() -> LibraryRules.audienceRoles(List.of("ADMIN"))).isInstanceOf(ApiException.class);
		assertThat(LibraryRules.categoryName(Map.of("en", " Maths "))).isEqualTo(Map.of("en", "Maths"));
		assertThatThrownBy(() -> LibraryRules.categoryName(Map.of("not a code", "x"))).isInstanceOf(ApiException.class);
	}

	@Test
	void searchTextMatchesWildcardsLiterally() {
		assertThat(LibraryRules.likePattern("100%_a\\b")).isEqualTo("%100\\%\\_a\\\\b%");
		assertThatThrownBy(() -> LibraryRules.searchText("a")).isInstanceOf(ApiException.class);
		assertThat(LibraryRules.searchText("  ")).isNull();
	}

	@Test
	void onlyOpenLicencesAllowCopies() {
		for (String open : List.of("OWNED", "CC_BY", "CC_BY_SA", "CC_BY_NC", "PUBLIC_DOMAIN")) {
			assertThat(LibraryRules.openLicense(open)).as(open).isTrue();
		}
		for (String closed : List.of("LICENSED", "UNKNOWN")) {
			assertThat(LibraryRules.openLicense(closed)).as(closed).isFalse();
		}
	}

}
