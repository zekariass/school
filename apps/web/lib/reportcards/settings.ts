/** The report card settings of the school settings page (the contact lines are edited with the school's address). */
export const REPORTCARDS_MODULE = "reportcards";

export function reportCardsSettingId(key: string): "secondSignature" | null {
  return key === "reportcards.second_signature_required" ? "secondSignature" : null;
}
