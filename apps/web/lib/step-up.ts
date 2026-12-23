import { withStepUp, type StepUpPrompt } from "@school/api-client";

/**
 * Step-up in the browser (U-51). A signed-in layout mounts `<StepUpProvider>`, which registers the prompt here; every browser call
 * to the API (`getBrowserApi()` and the file downloads) goes through {@link stepUpFetch}, so a 403 `mfa.step_up_required` (or
 * `mfa.verification_required`) opens the dialog, and once the person entered a code the same request is sent again. Without a
 * mounted prompt (a public page) the refusal is returned as it is. The code itself lives only in the dialog's state.
 */
let current: StepUpPrompt | null = null;

/** Registers the prompt of the mounted provider; returns the function that unregisters it. */
export function registerStepUpPrompt(prompt: StepUpPrompt): () => void {
  current = prompt;
  return () => {
    if (current === prompt) current = null;
  };
}

export function currentStepUpPrompt(): StepUpPrompt | null {
  return current;
}

/** `fetch` for browser calls to the API through the BFF: answers a step-up refusal by asking for a code and repeating the request. */
export const stepUpFetch: typeof globalThis.fetch = withStepUp((input, init) => globalThis.fetch(input, init), currentStepUpPrompt);
