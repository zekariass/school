/**
 * Step-up (U-51): a sensitive action (a role grant, a lock, a staff consent change, an export, a support view) needs a fresh proof of
 * the second factor, and a session of an account with a second factor must have proved it once. The API then answers 403 with the
 * problem code `mfa.step_up_required` or `mfa.verification_required`. {@link withStepUp} wraps a `fetch`: on such an answer it asks
 * the person for a code through the client's own prompt (which sends it to `POST /me/mfa/verify`) and sends the SAME request once
 * more. Concurrent refusals share one prompt. Without a prompt (a server, a page that cannot ask) the refusal is returned unchanged.
 * Framework-agnostic: no React, no React Native.
 */

/** What the person is asked: a code for this action, or a code for this session. */
export type StepUpReason = 'step_up' | 'verify';

/** Asks for a code and sends it; resolves true once the API accepted one, false when the person gave up. */
export type StepUpPrompt = (reason: StepUpReason) => Promise<boolean>;

const REASONS: Readonly<Record<string, StepUpReason>> = {
  'mfa.step_up_required': 'step_up',
  'mfa.verification_required': 'verify',
};

/** The step-up reason of a response, or null (only a 403 problem with one of the two codes counts). */
export async function stepUpReasonOf(response: Response): Promise<StepUpReason | null> {
  if (response.status !== 403) return null;
  const type = response.headers.get('content-type') ?? '';
  if (!type.includes('json')) return null;
  try {
    const body: unknown = await response.clone().json();
    const code = typeof body === 'object' && body !== null ? (body as { code?: unknown }).code : undefined;
    return typeof code === 'string' ? (REASONS[code] ?? null) : null;
  } catch {
    return null;
  }
}

/**
 * A `fetch` that answers a step-up refusal by asking `prompt()` (read on every refusal, so a client can mount and unmount its
 * dialog) and repeating the request once. A request body is kept by cloning the `Request` before it is sent, so the repeat is
 * the same request (the same `Idempotency-Key` and body).
 */
export function withStepUp(base: typeof globalThis.fetch, prompt: () => StepUpPrompt | null): typeof globalThis.fetch {
  let open: Promise<boolean> | null = null;
  const ask = (reason: StepUpReason, current: StepUpPrompt): Promise<boolean> => {
    open ??= current(reason).finally(() => {
      open = null;
    });
    return open;
  };
  const wrapped = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const again = input instanceof Request ? input.clone() : null;
    const response = await base(input, init);
    const reason = await stepUpReasonOf(response);
    if (!reason) return response;
    const current = prompt();
    if (!current) return response;
    const proved = await ask(reason, current).catch(() => false);
    if (!proved) return response;
    return base(again ?? input, init);
  };
  return wrapped as typeof globalThis.fetch;
}
