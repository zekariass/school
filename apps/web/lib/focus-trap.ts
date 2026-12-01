/**
 * Keyboard focus inside a modal that is not a Radix dialog (the full-screen story viewer, the big classroom clock):
 * Tab and Shift+Tab wrap inside it instead of leaving for the page behind. The pure part is `wrapTarget`.
 */

const FOCUSABLE =
  'a[href], button:not([disabled]), input:not([disabled]):not([type="hidden"]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

/**
 * Which index to focus when Tab is pressed on `current` (-1 = focus is on the container itself or outside the list)
 * among `count` focusable elements: the first or last one to wrap, or `null` to let the browser move focus as usual.
 */
export function wrapTarget(input: { current: number; count: number; backwards: boolean }): number | null {
  const { current, count, backwards } = input;
  if (count <= 0) return null;
  if (backwards) return current <= 0 ? count - 1 : null;
  return current === -1 || current >= count - 1 ? 0 : null;
}

/** Wraps Tab inside `container`. Call it from the container's `keydown` handler. Returns true when it moved focus. */
export function trapTab(event: Pick<KeyboardEvent, "key" | "shiftKey" | "preventDefault">, container: HTMLElement | null): boolean {
  if (event.key !== "Tab" || !container) return false;
  const items = Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE)).filter((el) => el.offsetParent !== null || el === document.activeElement);
  const active = document.activeElement as HTMLElement | null;
  const target = wrapTarget({ current: active ? items.indexOf(active) : -1, count: items.length, backwards: event.shiftKey });
  if (target === null) return false;
  event.preventDefault();
  items[target]?.focus();
  return true;
}
