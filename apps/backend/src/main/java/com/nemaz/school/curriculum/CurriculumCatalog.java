package com.nemaz.school.curriculum;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Read-only reference lists of the national curriculum for modules that have no school (the tutor directory, M26). A school
 * reads the curriculum through its picker ({@code /schools/{id}/curriculum/...}, staff of a school with the feature on); a tutor
 * belongs to a country, so what is offered here is the content of the ACTIVE versions in force today (the country's own date)
 * of the education systems of that country and the international ones. Drafts and retired versions are never offered for a new
 * choice; {@link #subjects(Collection)} and {@link #levels(Collection)} still name what a record already holds.
 * <p>
 * Curriculum text is not personal data. The calls need no user: the caller has already decided who may ask.
 */
public interface CurriculumCatalog {

	/** Most subjects or levels one list returns. */
	int MAX_OPTIONS = 200;

	/** A curriculum subject: its id, version, code and names by language code. */
	record SubjectOption(UUID id, UUID versionId, String code, Map<String, String> name) {

		public SubjectOption {
			name = Map.copyOf(name);
		}

	}

	/** A national level: its id, version, code, names by language code and its place in the sequence of the version. */
	record LevelOption(UUID id, UUID versionId, String code, Map<String, String> name, int sequence) {

		public LevelOption {
			name = Map.copyOf(name);
		}

	}

	/** Levels of one version around a level: the ids at or below it and at or above it in the sequence (for range tests). */
	record LevelBounds(List<UUID> atOrBelow, List<UUID> atOrAbove) {

		public LevelBounds {
			atOrBelow = List.copyOf(atOrBelow);
			atOrAbove = List.copyOf(atOrAbove);
		}

	}

	/** The subjects offered to a country today (at most {@link #MAX_OPTIONS}), by code. */
	List<SubjectOption> subjectsFor(String countryCode);

	/** The levels offered to a country today (at most {@link #MAX_OPTIONS}), by version then sequence. */
	List<LevelOption> levelsFor(String countryCode);

	/** The subject when it is offered to the country today. */
	Optional<SubjectOption> offeredSubject(UUID subjectId, String countryCode);

	/** The level when it is offered to the country today. */
	Optional<LevelOption> offeredLevel(UUID levelId, String countryCode);

	/** Names the given subjects whatever their version's status (unknown ids are absent). */
	Map<UUID, SubjectOption> subjects(Collection<UUID> subjectIds);

	/** Names the given levels whatever their version's status (unknown ids are absent). */
	Map<UUID, LevelOption> levels(Collection<UUID> levelIds);

	/** The ids of the levels at or below and at or above the given one in its version; empty when the level is unknown. */
	Optional<LevelBounds> boundsOf(UUID levelId);

}
