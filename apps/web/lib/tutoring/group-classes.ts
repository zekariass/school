/**
 * The shape of a group class card (M44w shell, mapped from the API's answer since M47w). The card component takes this view
 * model; `useCardModels` (components/tutoring/group-classes-view.tsx) turns `TutoringGroupClassCard` into it with the viewer's
 * zone, language and number style, so the card itself stays a plain, testable view.
 */
import type { PriceView } from "./types";

export interface GroupClassTutor {
  id?: string | undefined;
  name: string;
  photoMediaId?: string | undefined;
  verified: boolean;
}

export interface GroupClassCardModel {
  id: string;
  title: string;
  imageMediaId?: string | undefined;
  /** The price of one session. */
  pricePerSession?: PriceView | undefined;
  sessionMinutes?: number | undefined;
  /** Who the class is for, already written ("For adults", "Primary school, Lower secondary"). */
  levels?: string | undefined;
  /** The subject, already named. */
  subject?: string | undefined;
  tutor: GroupClassTutor;
  /** The next weekly times, already written in the viewer's zone ("Tue 16:00"). */
  nextTimes: readonly string[];
  /** M47d: a class at a place (no money through the platform): its area, already named; the price is informative or absent. */
  home?: boolean | undefined;
  areaName?: string | undefined;
}
