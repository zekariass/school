/**
 * How a review, an edit, a withdrawal or a reply is sent (M50p). The words are the mutation's **variable**, so the mutation must not
 * outlive the call: `gcTime: 0`, no retry, and `networkMode: 'always'` (offline it fails at once with the transport error, which the
 * sheet shows, instead of pausing with the words in the mutation cache). `sendThrough` resets the mutation whatever happened, so neither
 * the variables nor the error stay in the mutation cache while the sheet stays open; the caller keeps only the outcome (and, after a
 * failure, the error to show) in its own state. No mutation of the app is ever persisted (`shouldDehydrateMutation`).
 */
export function reviewSendOptions<V, R>(run: (variables: V) => Promise<R>) {
  return { gcTime: 0, retry: false, networkMode: 'always', mutationFn: run } as const;
}

export type SendResult<R> = { ok: true; data: R } | { ok: false; error: unknown };

export async function sendThrough<V, R>(mutation: { run: (variables: V) => Promise<R>; reset: () => void }, variables: V): Promise<SendResult<R>> {
  try {
    return { ok: true, data: await mutation.run(variables) };
  } catch (error) {
    return { ok: false, error };
  } finally {
    mutation.reset();
  }
}
