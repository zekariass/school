/**
 * While a file is still uploading its form must not be sent: the post, work or hand-in would be saved without the file, and
 * without a word. Holds the form's "submit" and the clicks of the buttons marked `data-sends-form` (those that save from a
 * click handler); every other button (Cancel, remove) still works. Returns the function that lets the form go again.
 */
export function holdWhileUploading(form: EventTarget, onHeld: () => void): () => void {
  const hold = (event: Event) => {
    if (event.type === "click") {
      const target = event.target as { closest?: (selector: string) => unknown } | null;
      if (!target?.closest?.("[data-sends-form]")) return;
    }
    event.preventDefault();
    // Capture phase: React listens further out, so the form's own handlers never run.
    event.stopPropagation();
    onHeld();
  };
  const capture = { capture: true };
  form.addEventListener("submit", hold, capture);
  form.addEventListener("click", hold, capture);
  return () => {
    form.removeEventListener("submit", hold, capture);
    form.removeEventListener("click", hold, capture);
  };
}
