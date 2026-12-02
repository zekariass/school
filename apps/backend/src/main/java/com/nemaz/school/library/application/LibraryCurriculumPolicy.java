package com.nemaz.school.library.application;

import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTargetPolicy;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.library.application.LibraryRows.ResourceRow;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may read and tag a library resource with curriculum objectives (M16a port): the library's own single predicate decides,
 * so a tag is never readable without its resource being readable, and only the people who may edit the resource (its creator
 * while still staff, library managers) may change its tags.
 */
@Component
@Transactional(readOnly = true)
class LibraryCurriculumPolicy implements CurriculumTargetPolicy {

	private final LibraryVisibility visibility;

	private final LibraryAccess access;

	LibraryCurriculumPolicy(LibraryVisibility visibility, LibraryAccess access) {
		this.visibility = visibility;
		this.access = access;
	}

	@Override
	public CurriculumTargetType targetType() {
		return CurriculumTargetType.LIBRARY_RESOURCE;
	}

	@Override
	public boolean canRead(CurrentUser user, UUID targetId) {
		return this.visibility.canRead(user, targetId);
	}

	@Override
	public boolean canTag(CurrentUser user, UUID targetId) {
		Optional<ResourceRow> row = this.visibility.find(user, targetId);
		return row.isPresent() && this.access.canEdit(user, row.get());
	}

	@Override
	public Optional<UUID> schoolOf(UUID targetId) {
		return this.visibility.raw(targetId).map(ResourceRow::schoolId);
	}

}
