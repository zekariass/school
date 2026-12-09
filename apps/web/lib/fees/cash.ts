import { parseMoney } from "./money";
import type {
  CashAbsenceReason,
  CashDifferenceReason,
  CashSession,
  CashSessionCloseForCashierRequest,
  CashSessionCloseRequest,
  CashSessionOpenRequest,
} from "./queries";

/**
 * The pure rules of the cash session screens. Nothing here computes what the drawer should hold or the difference: both are
 * the API's. These helpers turn a typed amount into a request and say which buttons a session's state offers.
 */

export type CashAmountError = "required" | "amount";

/** What was typed as whole minor units (zero is a valid float and a valid count), or what to show beside the field. */
export function parseCashAmount(text: string, currency: string): { minor: number; error: null } | { minor: null; error: CashAmountError } {
  if (text.trim() === "") return { minor: null, error: "required" };
  const minor = parseMoney(text, currency);
  return minor === null ? { minor: null, error: "amount" } : { minor, error: null };
}

export const openRequest = (openingFloatMinor: number, campusId: string): CashSessionOpenRequest => ({
  openingFloatMinor,
  ...(campusId ? { campusId } : {}),
});

/** The reason travels only when one was chosen; whether one is needed is the API's answer (`fee.cash_difference_reason_required`). */
export const closeRequest = (countedMinor: number, reason: CashDifferenceReason | ""): CashSessionCloseRequest => ({
  countedMinor,
  ...(reason ? { differenceReasonCode: reason } : {}),
});

/** The count of an absent cashier's session, by somebody else: the same count and the reason they count it. */
export const closeForCashierRequest = (
  countedMinor: number,
  reason: CashDifferenceReason | "",
  absenceReasonCode: CashAbsenceReason,
): CashSessionCloseForCashierRequest => ({ ...closeRequest(countedMinor, reason), absenceReasonCode });

export interface CashActions {
  /** Count the drawer: the cashier's own session that is open or was sent back. */
  count: boolean;
  /** Count somebody else's session that is open or was sent back, when its cashier cannot. */
  countForCashier: boolean;
  /** Sign off or send back a waiting count. That it must be another person is the API's rule, never derived here. */
  decide: boolean;
}

export function cashActions(
  session: Pick<CashSession, "status" | "cashierId">,
  viewer: { userId: string; canRecord: boolean; canVerify: boolean },
): CashActions {
  const countable = session.status === "OPEN" || session.status === "REJECTED";
  return {
    count: viewer.canRecord && session.cashierId === viewer.userId && countable,
    countForCashier: viewer.canVerify && session.cashierId !== viewer.userId && countable,
    decide: viewer.canVerify && session.status === "CLOSED",
  };
}
