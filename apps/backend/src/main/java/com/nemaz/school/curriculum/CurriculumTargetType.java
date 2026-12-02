package com.nemaz.school.curriculum;

/**
 * What can be tagged with learning objectives ({@code curriculum_mappings.target_type}, spec section 127). Every type needs a
 * {@link CurriculumTargetPolicy} bean from the module that owns the objects; a type without one cannot be tagged or read.
 */
public enum CurriculumTargetType {

	ASSIGNMENT, ASSESSMENT, QUIZ_QUESTION, BANK_QUESTION, LESSON_PLAN, PORTFOLIO_ITEM, LIBRARY_RESOURCE, ACTIVITY_TEMPLATE

}
