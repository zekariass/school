package com.nemaz.school.translation.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.translation.TranslationArea;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * What the clients need to offer "Translate" in a school: the provider's name for the label, the areas that are on, the
 * languages of the school's country (D42) and the reader's default target. Readable by whoever belongs to the school (staff,
 * students, guardians with an ACTIVE, not custody-restricted link to one of its ACTIVE students, holders of {@code school.read}); 404
 * {@code school.not_found} otherwise.
 */
@Service
public class TranslationCapabilitiesService {

	private final ContentTranslations translator;

	private final SchoolGate gate;

	private final JdbcClient jdbc;

	TranslationCapabilitiesService(ContentTranslations translator, SchoolGate gate, JdbcClient jdbc) {
		this.translator = translator;
		this.gate = gate;
		this.jdbc = jdbc;
	}

	@Schema(description = "Machine translation in a school: show a Translate control only for an area that is true here (and the item's own rules)")
	public record TranslationCapabilities(
			@Schema(description = "Name of the provider for the label (google, openai); null when none is configured (then every area is false)") String provider,
			@Schema(description = "Languages a reader may ask for: those of the school's country, its default first") @NotNull List<String> languages,
			@Schema(description = "The reader's own language when offered, else the country's default") String defaultLanguage,
			@NotNull TranslationAreas areas) {
	}

	@Schema(description = "Per area: the module is entitled, the school switched translation on and a provider is configured")
	public record TranslationAreas(@NotNull boolean feed, @NotNull boolean messaging, @NotNull boolean announcements,
			@NotNull boolean calendar, @NotNull boolean assignments) {
	}

	public TranslationCapabilities capabilities(CurrentUser user, UUID schoolId) {
		if (!this.gate.canSee(user, schoolId) && !guardianOf(user, schoolId)) {
			throw ApiException.notFound("school.not_found");
		}
		List<String> languages = this.translator.offeredLanguages(schoolId);
		String provider = this.translator.providerName();
		TranslationAreas areas = new TranslationAreas(this.translator.enabled(TranslationArea.FEED, schoolId),
				this.translator.enabled(TranslationArea.MESSAGING, schoolId),
				this.translator.enabled(TranslationArea.ANNOUNCEMENTS, schoolId),
				this.translator.enabled(TranslationArea.CALENDAR, schoolId),
				this.translator.enabled(TranslationArea.ASSIGNMENTS, schoolId));
		return new TranslationCapabilities(provider, languages, this.translator.defaultTarget(user, languages), areas);
	}

	private boolean guardianOf(CurrentUser user, UUID schoolId) {
		return this.jdbc.sql("""
				select exists (select 1 from student_guardians g
				               join school_students s on s.student_id = g.student_id and s.status = 'ACTIVE'
				               where g.guardian_id = :me and g.status = 'ACTIVE' and not g.custody_restricted
				                 and s.school_id = :school)""")
			.param("me", user.userId())
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

}
