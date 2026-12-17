"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2Icon, MapPinIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { saveAddressThrough } from "@/lib/home/address";
import { VENUE_LIMITS, venueProblem } from "@/lib/groups/places";
import { gk, putVenue } from "@/lib/groups/queries";
import { venueSaveOptions } from "@/lib/groups/venue";
import { VenueReveal } from "./venue-reveal";

/**
 * Where the tutor teaches one HOME weekly time (`PUT .../venue`): the words typed live in this component's state until they are
 * sent and are dropped at once after a success; nothing about the venue goes into a query, storage, an address bar, the document title, a
 * toast or a log, and the field asks the browser not to remember it. The API seals it; it can be read again only through "Show the place"
 * (the tutor's own, audited, never cached). A published time needs its venue (the API asks too).
 */
export function VenueCard({ sectionId, given, editable }: { sectionId: string; given: boolean; editable: boolean }) {
  const t = useTranslations("groupClasses.home.venue");
  const problemText = useProblemText();
  const client = useQueryClient();
  const [text, setText] = useState("");
  const [submitted, setSubmitted] = useState(false);
  const [saved, setSaved] = useState(false);
  // The typed venue is the mutation's variable: `saveAddressThrough` resets the mutation after every outcome, so the mutation cache never
  // holds it while the form stays on the screen; only the outcome and, after a failure, the error stay here.
  const save = useMutation(venueSaveOptions((venue: string) => putVenue(sectionId, venue)));
  const [failure, setFailure] = useState<{ error: unknown } | null>(null);
  const [sending, setSending] = useState(false);
  const send = async (value: string) => {
    setSending(true);
    setFailure(null);
    const result = await saveAddressThrough({ run: save.mutateAsync, reset: save.reset }, value);
    setSending(false);
    if (result.ok) {
      setText("");
      setSubmitted(false);
      setSaved(true);
      await client.invalidateQueries({ queryKey: gk.root });
    } else {
      setFailure({ error: result.error });
    }
  };
  const problem = venueProblem(text);
  const shownProblem = submitted ? problem : null;

  return (
    <div className="flex flex-col gap-4" data-testid="tutor-venue">
      {given ? <VenueReveal target={{ kind: "tutor", sectionId }} /> : null}
      {editable ? (
        <section aria-labelledby="venue-form" className="flex flex-col gap-3 rounded-3xl border bg-card p-5" data-testid="venue-form">
          <h2 id="venue-form" className="flex items-center gap-2 text-lg font-semibold">
            <MapPinIcon className="size-5 text-primary" aria-hidden />
            {given ? t("formTitleChange") : t("formTitle")}
          </h2>
          <p className="text-sm text-muted-foreground">{given ? t("formBodyChange") : t("formBody")}</p>
          <form
            noValidate
            className="flex flex-col gap-3"
            onSubmit={(event) => {
              event.preventDefault();
              setSubmitted(true);
              setSaved(false);
              if (!venueProblem(text)) void send(text.trim());
            }}
          >
            <FormField label={t("field")} hint={t("fieldHint", { min: VENUE_LIMITS.min, max: VENUE_LIMITS.max })} error={shownProblem ? t(`problem.${shownProblem}`, { min: VENUE_LIMITS.min, max: VENUE_LIMITS.max }) : null}>
              {(props) => (
                <Textarea
                  {...props}
                  rows={3}
                  value={text}
                  autoComplete="off"
                  spellCheck={false}
                  maxLength={VENUE_LIMITS.max * 2}
                  onChange={(event) => {
                    setText(event.target.value);
                    setSaved(false);
                  }}
                  className="[field-sizing:fixed] [overflow-wrap:anywhere]"
                  data-testid="venue-input"
                />
              )}
            </FormField>
            {failure ? (
              <p role="alert" className="text-sm font-medium text-destructive" data-testid="venue-save-problem">
                {problemText(failure.error, t("saveFailed"))}
              </p>
            ) : null}
            {saved ? (
              <p role="status" className="flex items-center gap-2 text-sm font-medium" data-testid="venue-saved">
                <CheckCircle2Icon className="size-4 text-primary" aria-hidden />
                {t("saved")}
              </p>
            ) : null}
            <Button type="submit" className="min-h-11 self-start" disabled={sending} data-testid="venue-send">
              {sending ? t("sending") : given ? t("change") : t("send")}
            </Button>
          </form>
        </section>
      ) : null}
    </div>
  );
}
