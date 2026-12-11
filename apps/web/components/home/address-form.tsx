"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2Icon, HouseIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { hk, putAddress } from "@/lib/home/queries";
import { ADDRESS_MAX, ADDRESS_MIN, addressProblem, addressToSend } from "@/lib/home/rules";
import { useHomeProblemText } from "./hooks";

/**
 * Gives the tutor the address once they have accepted (`PUT .../address`). The family's own words live in this component's state
 * until they are sent and are dropped at once after a success: nothing about the address goes into a query, storage, an address
 * bar, the document title, a toast or a log, and the field asks the browser not to remember it. The API seals it; it can be shown
 * again only through "Show the address". Offered only while the API says `canGiveAddress`.
 */
export function AddressForm({ requestId, given }: { requestId: string; given: boolean }) {
  const t = useTranslations("home.address");
  const problemText = useHomeProblemText();
  const client = useQueryClient();
  const [text, setText] = useState("");
  const [submitted, setSubmitted] = useState(false);
  const [saved, setSaved] = useState(false);
  const save = useMutation({
    gcTime: 0,
    mutationFn: (address: string) => putAddress(requestId, address),
    onSuccess: async () => {
      setText("");
      setSubmitted(false);
      setSaved(true);
      await client.invalidateQueries({ queryKey: hk.familyOne(requestId) });
    },
  });
  const problem = addressProblem(text);
  const shownProblem = submitted ? problem : null;

  return (
    <section aria-labelledby="home-address-form" className="flex flex-col gap-3 rounded-3xl border bg-card p-5" data-testid="address-form">
      <h2 id="home-address-form" className="flex items-center gap-2 text-lg font-semibold">
        <HouseIcon className="size-5 text-primary" aria-hidden />
        {given ? t("formTitleChange") : t("formTitle")}
      </h2>
      <p className="text-sm text-muted-foreground">{t("formBody")}</p>
      <form
        noValidate
        className="flex flex-col gap-3"
        onSubmit={(event) => {
          event.preventDefault();
          setSubmitted(true);
          setSaved(false);
          const value = addressToSend(text);
          if (value) save.mutate(value);
        }}
      >
        <FormField label={t("field")} hint={t("fieldHint", { min: ADDRESS_MIN, max: ADDRESS_MAX })} error={shownProblem ? t(`problem.${shownProblem}`, { min: ADDRESS_MIN, max: ADDRESS_MAX }) : null}>
          {(props) => (
            <Textarea
              {...props}
              rows={3}
              value={text}
              autoComplete="off"
              spellCheck={false}
              maxLength={ADDRESS_MAX * 2}
              onChange={(event) => {
                setText(event.target.value);
                setSaved(false);
              }}
              className="[field-sizing:fixed] [overflow-wrap:anywhere]"
              data-testid="address-input"
            />
          )}
        </FormField>
        {save.isError ? (
          <p role="alert" className="text-sm font-medium text-destructive" data-testid="address-save-problem">
            {problemText(save.error, t("saveFailed"))}
          </p>
        ) : null}
        {saved ? (
          <p role="status" className="flex items-center gap-2 text-sm font-medium" data-testid="address-saved">
            <CheckCircle2Icon className="size-4 text-primary" aria-hidden />
            {t("saved")}
          </p>
        ) : null}
        <Button type="submit" className="min-h-11 self-start" disabled={save.isPending} data-testid="address-send">
          {save.isPending ? t("sending") : given ? t("change") : t("send")}
        </Button>
      </form>
    </section>
  );
}
