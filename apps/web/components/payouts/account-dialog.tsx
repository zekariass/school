"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { LandmarkIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useProblemText } from "@/components/tutors/shared";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { PAYOUT_GC_MS, addPayoutAccount, fetchPayoutMethods, pyk } from "@/lib/payouts/queries";
import { HOLDER_MAX, NUMBER_FIELD_MAX, accountNumberProblem, enabledMethods, holderProblem, normalizeAccountNumber, numberHint } from "@/lib/payouts/rules";
import { oneShotOptions, sendThrough } from "@/lib/payouts/send";

/**
 * Adds a payout account: a bank or wallet of the tutor's country (the API's methods), the holder's name and the account number.
 * **The number is typed into this component's state only.** It is the mutation's variable, so the mutation is sent through
 * `sendThrough`, which resets it after a success and after a failure (the mutation cache never holds the number or an error that
 * could echo it), the field asks the browser not to remember it, the dialog is unmounted on close (the state goes with it), and it
 * goes nowhere else: no address, storage, query key, title, toast or log. The API seals it and shows only its last four.
 */
export function AccountDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("payouts.account");
  const problemText = useProblemText();
  const client = useQueryClient();
  const methods = useQuery({ queryKey: pyk.methods, queryFn: fetchPayoutMethods, gcTime: PAYOUT_GC_MS, refetchOnWindowFocus: false, retry: false });
  const [methodCode, setMethodCode] = useState("");
  const [holder, setHolder] = useState("");
  const [number, setNumber] = useState("");
  const [submitted, setSubmitted] = useState(false);
  const [failure, setFailure] = useState<{ error: unknown } | null>(null);
  const [sending, setSending] = useState(false);
  const add = useMutation(oneShotOptions(addPayoutAccount));

  const list = enabledMethods(methods.data ?? []);
  const method = list.find((item) => item.code === methodCode);
  const hint = numberHint(method?.accountPattern);
  const holderIssue = submitted ? holderProblem(holder) : null;
  const numberIssue = submitted && method ? accountNumberProblem(number, method) : null;

  const send = async () => {
    setSubmitted(true);
    if (!method || holderProblem(holder) || accountNumberProblem(number, method)) return;
    setSending(true);
    setFailure(null);
    const result = await sendThrough({ run: add.mutateAsync, reset: add.reset }, { methodCode: method.code ?? "", holderName: holder.trim(), accountNumber: normalizeAccountNumber(number) });
    setSending(false);
    if (result.ok) {
      setNumber("");
      await client.invalidateQueries({ queryKey: pyk.accounts });
      onClose();
    } else {
      setFailure({ error: result.error });
    }
  };

  return (
    <FormDialog icon={LandmarkIcon} title={t("title")} description={t("body")} submitLabel={t("submit")} pending={sending} error={failure ? problemText(failure.error, t("failed")) : null} onSubmit={() => void send()} onClose={onClose}>
      {methods.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problemText(methods.error, t("methodsFailed"))}
        </p>
      ) : null}
      <FormField label={t("method")} error={submitted && !method ? t("problem.methodRequired") : null}>
        {(props) => (
          <Select value={methodCode} onValueChange={setMethodCode}>
            <SelectTrigger {...props} className="w-full" data-testid="account-method">
              <SelectValue placeholder={methods.isPending ? t("methodsLoading") : t("methodChoose")} />
            </SelectTrigger>
            <SelectContent>
              {list.map((item) => (
                <SelectItem key={item.code} value={item.code ?? ""}>
                  {item.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
      <FormField label={t("holder")} hint={t("holderHint")} error={holderIssue ? t(`problem.holder.${holderIssue}`, { min: 2, max: HOLDER_MAX }) : null}>
        {(props) => <Input {...props} value={holder} autoComplete="off" maxLength={HOLDER_MAX * 2} onChange={(event) => setHolder(event.target.value)} data-testid="account-holder" />}
      </FormField>
      <FormField
        label={t("number")}
        hint={hint.kind === "digits" ? (hint.min === hint.max ? t("numberHintExact", { n: hint.min }) : t("numberHintRange", { min: hint.min, max: hint.max })) : t("numberHint")}
        error={numberIssue ? t(`problem.number.${numberIssue}`) : null}
      >
        {(props) => (
          <Input
            {...props}
            value={number}
            // The number is a secret of the person: no autofill, no history, no spelling service, no suggestion.
            autoComplete="off"
            autoCapitalize="characters"
            autoCorrect="off"
            spellCheck={false}
            inputMode="text"
            maxLength={NUMBER_FIELD_MAX * 2}
            onChange={(event) => setNumber(event.target.value)}
            data-testid="account-number"
          />
        )}
      </FormField>
    </FormDialog>
  );
}
