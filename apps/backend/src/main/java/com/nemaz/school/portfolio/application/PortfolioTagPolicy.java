package com.nemaz.school.portfolio.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTargetPolicy;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.portfolio.application.PortfolioModels.ItemRow;

import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may read and change the learning-objective tags of a portfolio item (M16a port, M20): the same predicates as the item's own
 * read and review rules, never a second copy. <b>Read</b>: whoever may read the item ({@link PortfolioAudience#viewable}: so the
 * student, their guardians, the class and the school only as far as the item's effective visibility reaches, and nobody for a draft,
 * a deleted item or one a moderation case took down). <b>Tag</b>: the item's reviewers ({@link PortfolioAudience#reviewers}), unless
 * the item is ARCHIVED or a moderation case holds it. While the school has not been given the full portfolio
 * ({@code portfolio.full.enabled}) the policy answers false for both, so nothing is shown or written. An unknown id answers false,
 * like an item nobody may see.
 */
@Component
@Transactional(readOnly = true)
class PortfolioTagPolicy implements CurriculumTargetPolicy {

	private final JdbcClient jdbc;

	private final PortfolioAudience audience;

	private final PortfolioSettings settings;

	PortfolioTagPolicy(JdbcClient jdbc, @Lazy PortfolioAudience audience, @Lazy PortfolioSettings settings) {
		this.jdbc = jdbc;
		this.audience = audience;
		this.settings = settings;
	}

	@Override
	public CurriculumTargetType targetType() {
		return CurriculumTargetType.PORTFOLIO_ITEM;
	}

	@Override
	public boolean canRead(CurrentUser user, UUID targetId) {
		ItemRow item = this.audience.raw(targetId).orElse(null);
		if (item == null || !this.settings.fullEnabled(item.schoolId())) {
			return false;
		}
		SqlFragment visible = this.audience.viewable(user, "i", List.of(item.schoolId()));
		return this.jdbc.sql("select exists (select 1 from portfolio_items i where i.id = :id and (" + visible.sql() + "))")
			.param("id", targetId)
			.params(visible.params())
			.query(Boolean.class)
			.single();
	}

	@Override
	public boolean canTag(CurrentUser user, UUID targetId) {
		ItemRow item = this.audience.raw(targetId).orElse(null);
		if (item == null || !this.settings.fullEnabled(item.schoolId()) || item.hidden() || item.held()) {
			return false;
		}
		SqlFragment visible = this.audience.viewable(user, "i", List.of(item.schoolId()));
		SqlFragment reviewers = this.audience.reviewers(user, "i");
		return this.jdbc.sql("select exists (select 1 from portfolio_items i where i.id = :id and i.status not in ('ARCHIVED', 'DRAFT') and ("
				+ visible.sql() + ") and (" + reviewers.sql() + "))")
			.param("id", targetId)
			.params(visible.params())
			.params(reviewers.params())
			.query(Boolean.class)
			.single();
	}

	@Override
	public Optional<UUID> schoolOf(UUID targetId) {
		return this.jdbc.sql("select school_id from portfolio_items where id = :id and deleted_at is null")
			.param("id", targetId)
			.query(UUID.class)
			.optional();
	}

}
