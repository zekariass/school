import type { StepUpPrompt } from '@school/api-client';

/**
 * Step-up on the phone (U-51). `<StepUpPrompt>` (mounted once in the root layout) registers itself here; the authenticated client
 * (`lib/api.ts`) answers a 403 `mfa.step_up_required` or `mfa.verification_required` by asking it for a code and sending the same
 * request again (`withStepUp` of `@school/api-client`). With nothing registered the refusal reaches the screen unchanged.
 */
let current: StepUpPrompt | null = null;

export function registerStepUpPrompt(prompt: StepUpPrompt): () => void {
  current = prompt;
  return () => {
    if (current === prompt) current = null;
  };
}

export function currentStepUpPrompt(): StepUpPrompt | null {
  return current;
}
