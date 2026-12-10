/**
 * The shape of a group class card (M44w shell; M47 builds the API). Nothing here is read from the API yet: the card component
 * takes this view model, so the milestone that adds group classes maps its answer into it (and may replace it by the generated
 * type) without touching the screen.
 */
import type { PriceView } from "./types";

export interface GroupClassTutor {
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
  /** The grades or years the class is for, already written ("Grade 3 to Grade 6"). */
  levels?: string | undefined;
  tutor: GroupClassTutor;
  /** The next weekly times, already written in the viewer's zone ("Tue 16:00"). */
  nextTimes: readonly string[];
}
