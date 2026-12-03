/** The portfolio settings a school may change, mapped to the id of their localized title and description. */
const PORTFOLIO_SETTING_IDS = {
  "portfolio.student_create.enabled": "studentCreate",
  "portfolio.max_visibility": "maxVisibility",
  "portfolio.assistants_can_capture": "assistantsCapture",
  "portfolio.notify_guardians": "notifyGuardians",
  "portfolio.share_to_story.enabled": "shareToStory",
  "portfolio.comments.guardians_enabled": "guardianComments",
  "portfolio.full.enabled": "full",
  "portfolio.showcase.include_withdrawn": "includeWithdrawn",
} as const;

export type PortfolioSettingId = (typeof PORTFOLIO_SETTING_IDS)[keyof typeof PORTFOLIO_SETTING_IDS];

/** The localization id of a portfolio setting, or null for every other key. */
export function portfolioSettingId(key: string): PortfolioSettingId | null {
  return Object.hasOwn(PORTFOLIO_SETTING_IDS, key) ? (PORTFOLIO_SETTING_IDS as Record<string, PortfolioSettingId>)[key]! : null;
}

export const PORTFOLIO_MODULE = "portfolio";

export const PORTFOLIO_SETTING_KEYS: readonly string[] = Object.keys(PORTFOLIO_SETTING_IDS);
