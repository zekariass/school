/**
 * The fixed inline scripts that a prerendered page shell may contain without a nonce. The Content-Security-Policy
 * allows each one by its hash (lib/server/csp.ts) and `scripts/check-csp-shells.mjs` refuses a build whose shells hold
 * any other. No imports: that build check loads this file with Node directly.
 */

/** React's timing marker at the end of a shell. Its text is fixed inside react-dom (`csp.test.ts` checks the bundled copy). */
export const REACT_SHELL_TIMING_SCRIPT = "requestAnimationFrame(function(){$RT=performance.now()});";
