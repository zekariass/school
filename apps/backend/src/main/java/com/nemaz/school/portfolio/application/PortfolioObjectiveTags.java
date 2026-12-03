package com.nemaz.school.portfolio.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioObjectivesRequest;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The learning objectives of a portfolio item, through the curriculum module's port ({@link CurriculumTagging}; spec section 127,
 * rule book P12). The authority is {@link PortfolioTagPolicy}: whoever may read the item reads its tags, its reviewers change them
 * (403 {@code curriculum.tag_denied} for a reader who may not). While the school has not been given the full portfolio nothing is
 * shown or written (403 {@code portfolio.full_disabled}); while it has the {@code curriculum} feature off, no tag is returned and
 * none can be written (403 {@code curriculum.feature_disabled}). Tags go with a deleted item ({@link PortfolioItemExtras}).
 */
@Service
public class PortfolioObjectiveTags {

	private final PortfolioAccess access;

	private final PortfolioAudience audience;

	private final CurriculumTagging tagging;

	PortfolioObjectiveTags(PortfolioAccess access, PortfolioAudience audience, CurriculumTagging tagging) {
		this.access = access;
		this.audience = audience;
		this.tagging = tagging;
	}

	@Transactional(readOnly = true)
	public List<ObjectiveTag> tags(CurrentUser user, UUID schoolId, UUID itemId) {
		requireVisible(user, schoolId, itemId);
		return this.tagging.tagsOf(user, CurriculumTargetType.PORTFOLIO_ITEM, itemId);
	}

	@Transactional
	public List<ObjectiveTag> replace(CurrentUser user, UUID schoolId, UUID itemId, PortfolioObjectivesRequest request) {
		requireVisible(user, schoolId, itemId);
		List<UUID> ids = (request.objectiveIds() == null) ? List.of() : request.objectiveIds();
		return this.tagging.replaceTags(user, CurriculumTargetType.PORTFOLIO_ITEM, itemId, ids);
	}

	private void requireVisible(CurrentUser user, UUID schoolId, UUID itemId) {
		this.access.requireSchool(user, schoolId);
		this.access.requireFull(schoolId);
		this.audience.find(user, itemId)
			.filter((i) -> i.schoolId().equals(schoolId))
			.orElseThrow(() -> ApiException.notFound("portfolio.item_not_found"));
	}

}
