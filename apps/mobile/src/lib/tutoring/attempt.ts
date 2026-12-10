/**
 * The `Idempotency-Key` of a create (a learner, a service, a time off). The same unchanged body retried after a failure or a double
 * tap keeps its key, so it can never make two rows; a changed body, or a body that succeeded, gets a new one. The key is a random
 * id and holds nothing of the body.
 */
export interface Attempt {
  fingerprint: string;
  key: string;
}

export function attemptFor(previous: Attempt | null, body: unknown, make: () => string): Attempt {
  const fingerprint = JSON.stringify(body);
  return previous && previous.fingerprint === fingerprint ? previous : { fingerprint, key: make() };
}
