/**
 * Sending something the person typed that must not outlive the call (an account number). The typed value is the mutation's
 * **variable**, and TanStack keeps a mutation's variables (and its error) in the mutation cache while an observer is mounted,
 * which a form is. `sendThrough` therefore resets the mutation whatever happened, and the form keeps only the outcome (and, after a
 * failure, the error to show) in its own state. The options make the mutation droppable at once and never retried (a retry would
 * send the number again), and `networkMode: 'always'`: offline it fails at once and the form says so, instead of the call being
 * **paused with its variables** until the network returns, which is how a number could reach a persisted cache (the persisted
 * cache also drops every mutation, `shouldDehydrateMutation`).
 */
export function oneShotOptions<V, D>(send: (value: V) => Promise<D>) {
  return { gcTime: 0, retry: false, networkMode: 'always', mutationFn: send } as const;
}

export type SendResult<D> = { ok: true; data: D } | { ok: false; error: unknown };

export async function sendThrough<V, D>(mutation: { run: (value: V) => Promise<D>; reset: () => void }, value: V): Promise<SendResult<D>> {
  try {
    return { ok: true, data: await mutation.run(value) };
  } catch (error) {
    return { ok: false, error };
  } finally {
    mutation.reset();
  }
}
