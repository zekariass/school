package com.nemaz.school.library.application;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.library.LibraryLookup;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link LibraryLookup} over {@link LibraryVisibility#visible}: never a second rule. */
@Component
@Transactional(readOnly = true)
class DefaultLibraryLookup implements LibraryLookup {

	private final LibraryVisibility visibility;

	private final JdbcClient jdbc;

	DefaultLibraryLookup(LibraryVisibility visibility, JdbcClient jdbc) {
		this.visibility = visibility;
		this.jdbc = jdbc;
	}

	@Override
	public List<LinkedResource> readable(CurrentUser user, UUID schoolId, Collection<UUID> resourceIds) {
		if (resourceIds.isEmpty() || !this.visibility.featureEnabled(schoolId)) {
			return List.of();
		}
		SqlFragment visible = this.visibility.visible(user, "r");
		return this.jdbc.sql("select r.id, r.title, r.resource_type from library_resources r where r.school_id = :lk_school"
				+ " and r.id in (:lk_ids) and (" + visible.sql() + ")")
			.param("lk_school", schoolId)
			.param("lk_ids", List.copyOf(resourceIds))
			.params(visible.params())
			.query((rs, i) -> new LinkedResource(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("resource_type")))
			.list();
	}

}
