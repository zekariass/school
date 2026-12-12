/**
 * Withdrawing a request (M49p). Finance may take a request in at the same moment the tutor withdraws it; the API then answers 409
 * with its own words. Those words must stay readable: the list is **not** read again while the sheet shows a refusal (the row
 * would change to a state without a Withdraw button and the sheet with it); it is read again when the sheet is closed.
 */
export function withdrawOptions(run: () => Promise<unknown>, after: { close: () => void; refresh: () => Promise<unknown> }) {
  return {
    gcTime: 0,
    retry: false,
    networkMode: 'always',
    mutationFn: run,
    onSuccess: async () => {
      after.close();
      await after.refresh();
    },
  } as const;
}

/** Closing the sheet: drop the mutation, and ask for the list again only when the call was refused (a success refreshed already). */
export async function closeWithdraw(state: { failed: boolean; reset: () => void; close: () => void; refresh: () => Promise<unknown> }): Promise<void> {
  state.reset();
  state.close();
  if (state.failed) await state.refresh();
}
