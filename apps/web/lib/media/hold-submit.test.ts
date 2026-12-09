import { describe, expect, it, vi } from "vitest";
import { holdWhileUploading } from "./hold-submit";

const send = (form: EventTarget, type: "submit" | "click") => {
  const event = new Event(type, { cancelable: true });
  form.dispatchEvent(event);
  return event.defaultPrevented;
};

/** A form whose clicks come from a button that does (or does not) save. */
const formWithButton = (saves: boolean) => {
  const form = new EventTarget() as EventTarget & { closest: (selector: string) => unknown };
  form.closest = (selector) => (saves && selector === "[data-sends-form]" ? form : null);
  return form;
};

describe("holding a form while a file uploads", () => {
  it("holds the submit and says so, until released", () => {
    const form = formWithButton(false);
    const held = vi.fn();
    const release = holdWhileUploading(form, held);
    expect(send(form, "submit")).toBe(true);
    expect(held).toHaveBeenCalledTimes(1);
    release();
    expect(send(form, "submit")).toBe(false);
    expect(held).toHaveBeenCalledTimes(1);
  });

  it("holds the clicks of buttons that save, and no other click", () => {
    const held = vi.fn();
    const cancel = formWithButton(false);
    holdWhileUploading(cancel, held);
    expect(send(cancel, "click")).toBe(false);
    const save = formWithButton(true);
    holdWhileUploading(save, held);
    expect(send(save, "click")).toBe(true);
    expect(held).toHaveBeenCalledTimes(1);
  });
});
