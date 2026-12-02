"use client";

import { GavelIcon, HandIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { holdBody, holdIsActive, needsReason, shortId, statusTone, validateHold, type HoldErrors } from "@/lib/governance/view";
import {
  HOLD_REASONS,
  LIMITS,
  REASON_CODES,
  type HoldReason,
  type HoldTargetType,
  type LegalHold,
  type PublicStatus,
  type ReasonCode,
  type StoredStatus,
} from "@/lib/governance/types";
import type { HoldBody } from "@/lib/governance/queries";

/** The API's own sentence for a failed call, and for a 429 the wait it asked for (never a sentence the app invented). */
export function useProblemText(): (error: unknown, fallback: string) => string {
  const t = useTranslations("console");
  return (error, fallback) => {
    const wait = error instanceof ApiRequestError && error.status === 429 ? error.retryAfter : undefined;
    return `${errorMessage(error, fallback)}${wait ? ` ${t("retryAfter", { seconds: wait })}` : ""}`;
  };
}

/** The name of a retention category ("Notifications"); a code the catalog does not know is shown as it is (a module added later). */
export function useCategoryLabel(): (code: string) => string {
  const t = useTranslations("governance.category");
  return (code) => (t.has(code as never) ? t(code as never) : code);
}

/** The name of a module as the API lists it; an unknown module code is shown as it is. */
export function useModuleLabel(): (code: string) => string {
  const t = useTranslations("governance.module");
  return (code) => (t.has(code as never) ? t(code as never) : code);
}

/** A status as a small label: the tone follows the status, the meaning is always in the words too. */
export function StatusBadge({ kind, status, testId }: { kind: "public" | "stored"; status: PublicStatus | StoredStatus; testId?: string }) {
  const t = useTranslations("governance.status");
  const tone = statusTone(status);
  return (
    <Badge data-testid={testId} variant={tone === "good" ? "default" : tone === "bad" ? "destructive" : "secondary"}>
      {kind === "public" ? t(`public.${status as PublicStatus}`) : t(`stored.${status as StoredStatus}`)}
    </Badge>
  );
}

/** One required choice out of a closed list of codes (a refusal's reason, a hold's reason). */
export function CodeSelect<T extends string>({
  label,
  codes,
  value,
  onChange,
  labelOf,
  placeholder,
  error,
  testId,
}: {
  label: string;
  codes: readonly T[];
  value: T | "";
  onChange: (code: T) => void;
  labelOf: (code: T) => string;
  placeholder: string;
  error?: string | null;
  testId?: string;
}) {
  return (
    <FormField label={label} error={error}>
      {(props) => (
        <Select value={value} onValueChange={(next) => onChange(next as T)}>
          <SelectTrigger {...props} className="w-full" data-testid={testId}>
            <SelectValue placeholder={placeholder} />
          </SelectTrigger>
          <SelectContent>
            {codes.map((code) => (
              <SelectItem key={code} value={code}>
                {labelOf(code)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      )}
    </FormField>
  );
}

/**
 * A decision on a request: an approval or a resume asks for confirmation only; a refusal needs one reason from the API's
 * closed list (never free text a person could read). Nothing typed leaves this dialog but the one request.
 */
export function DecisionDialog({
  decision,
  pending,
  error,
  onSubmit,
  onClose,
}: {
  decision: "APPROVE" | "REFUSE" | "RESUME";
  pending: boolean;
  error: string | null;
  onSubmit: (reasonCode?: ReasonCode) => void;
  onClose: () => void;
}) {
  const t = useTranslations("governance.decision");
  const tr = useTranslations("governance.reason");
  const [reason, setReason] = useState<ReasonCode | "">("");
  const [showErrors, setShowErrors] = useState(false);
  const missing = needsReason(decision) && !reason;
  return (
    <FormDialog
      icon={decision === "REFUSE" ? HandIcon : GavelIcon}
      title={t(`${decision}.title`)}
      description={t(`${decision}.body`)}
      submitLabel={t(`${decision}.confirm`)}
      pending={pending}
      error={error}
      onClose={onClose}
      onSubmit={() => {
        setShowErrors(true);
        if (missing) return;
        onSubmit(needsReason(decision) && reason ? reason : undefined);
      }}
    >
      {needsReason(decision) ? (
        <CodeSelect
          label={t("reasonLabel")}
          placeholder={t("reasonChoose")}
          codes={REASON_CODES}
          value={reason}
          onChange={setReason}
          labelOf={(code) => tr(code)}
          error={showErrors && missing ? t("reasonRequired") : null}
          testId="governance-decision-reason"
        />
      ) : null}
    </FormDialog>
  );
}

/**
 * Place a legal hold: on a person (their account id) or on a school. A school workspace can hold itself or a person with
 * a record in it; the platform holds anybody. The note is plain text, kept only on the hold. The entry stays in this
 * dialog's state and goes only to the one request.
 */
export function HoldDialog({
  fixedSchool,
  schoolPicker,
  pending,
  error,
  onSubmit,
  onClose,
}: {
  /** In a school workspace: the school's id (the SCHOOL target is this school and nothing else). */
  fixedSchool?: string;
  /** For the platform: choices of schools, as id and name. */
  schoolPicker?: readonly { id: string; name: string }[];
  pending: boolean;
  error: string | null;
  onSubmit: (body: HoldBody) => void;
  onClose: () => void;
}) {
  const t = useTranslations("governance.hold");
  const tt = useTranslations("governance.holdReason");
  const [targetType, setTargetType] = useState<HoldTargetType>("USER");
  const [person, setPerson] = useState("");
  const [school, setSchool] = useState("");
  const [reasonCode, setReasonCode] = useState<HoldReason | "">("");
  const [note, setNote] = useState("");
  const [errors, setErrors] = useState<HoldErrors | null>(null);
  const targetId = targetType === "USER" ? person : (fixedSchool ?? school);
  const errorText = (code: "required" | "invalid" | "tooLong" | undefined) => (code ? t(`errors.${code}`) : null);

  return (
    <FormDialog
      icon={GavelIcon}
      title={t("title")}
      description={t("description")}
      submitLabel={t("submit")}
      pending={pending}
      error={error}
      onClose={onClose}
      onSubmit={() => {
        const input = { targetType, targetId, reasonCode, note };
        const found = validateHold(input);
        setErrors(found);
        if (Object.keys(found).length > 0 || !reasonCode) return;
        onSubmit(holdBody({ ...input, reasonCode }));
      }}
    >
      <FormField label={t("target")}>
        {(props) => (
          <Select value={targetType} onValueChange={(next) => setTargetType(next as HoldTargetType)}>
            <SelectTrigger {...props} className="w-full" data-testid="governance-hold-target">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="USER">{t("targetUser")}</SelectItem>
              <SelectItem value="SCHOOL">{fixedSchool ? t("targetThisSchool") : t("targetSchool")}</SelectItem>
            </SelectContent>
          </Select>
        )}
      </FormField>
      {targetType === "USER" ? (
        <FormField label={t("personId")} hint={t("personIdHint")} error={errorText(errors?.targetId)}>
          {(props) => (
            <Input
              {...props}
              value={person}
              onChange={(event) => setPerson(event.target.value)}
              autoComplete="off"
              spellCheck={false}
              inputMode="text"
              maxLength={36}
              data-testid="governance-hold-person"
            />
          )}
        </FormField>
      ) : fixedSchool ? null : (
        <FormField label={t("school")} error={errorText(errors?.targetId)}>
          {(props) => (
            <Select value={school} onValueChange={setSchool}>
              <SelectTrigger {...props} className="w-full" data-testid="governance-hold-school">
                <SelectValue placeholder={t("schoolChoose")} />
              </SelectTrigger>
              <SelectContent>
                {(schoolPicker ?? []).map((s) => (
                  <SelectItem key={s.id} value={s.id}>
                    {s.name}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </FormField>
      )}
      <CodeSelect
        label={t("reason")}
        placeholder={t("reasonChoose")}
        codes={HOLD_REASONS}
        value={reasonCode}
        onChange={setReasonCode}
        labelOf={(code) => tt(code)}
        error={errorText(errors?.reasonCode)}
        testId="governance-hold-reason"
      />
      <FormField
        label={t("note")}
        hint={t("noteHint", { count: note.trim().length, max: LIMITS.note })}
        error={errorText(errors?.note)}
      >
        {(props) => <Textarea {...props} rows={3} value={note} onChange={(event) => setNote(event.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

/**
 * The holds as a list: what is held (a person or a school, by the start of its id: the API sends no names), why, when, the
 * note (plain text) and, for a hold in force that the viewer may lift, the button. Release comes from `canRelease`.
 */
export function HoldRows({
  holds,
  formatInstant,
  canRelease,
  onRelease,
  icon: Icon = GavelIcon,
}: {
  holds: readonly LegalHold[];
  formatInstant: (instant: string) => string;
  canRelease: (hold: LegalHold) => boolean;
  onRelease: (hold: LegalHold) => void;
  icon?: LucideIcon;
}) {
  const t = useTranslations("governance.hold");
  const tt = useTranslations("governance.holdReason");
  return (
    <ul className="flex flex-col gap-2" data-testid="governance-holds">
      {holds.map((hold) => (
        <li key={hold.id} className="flex flex-wrap items-start gap-3 rounded-2xl border bg-card p-3" data-active={holdIsActive(hold)}>
          <span aria-hidden className="mt-0.5 grid size-9 shrink-0 place-items-center rounded-xl bg-accent text-accent-foreground">
            <Icon className="size-4 text-primary" />
          </span>
          <div className="min-w-0 flex-1">
            <p className="flex flex-wrap items-center gap-2 font-semibold">
              {t(`targetKind.${hold.targetType}`)}
              <code className="text-sm font-normal text-muted-foreground">{shortId(hold.targetId)}</code>
              <Badge variant={holdIsActive(hold) ? "default" : "secondary"}>{holdIsActive(hold) ? t("inForce") : t("lifted")}</Badge>
            </p>
            <p className="mt-1 text-sm text-muted-foreground">
              {tt(hold.reasonCode)} · {t("placedOn", { when: formatInstant(hold.placedAt) })}
              {hold.releasedAt ? ` · ${t("liftedOn", { when: formatInstant(hold.releasedAt) })}` : ""}
            </p>
            {hold.note ? <p className="mt-1 whitespace-pre-wrap break-words text-sm">{hold.note}</p> : null}
          </div>
          {holdIsActive(hold) && canRelease(hold) ? (
            <Button variant="outline" size="sm" className="min-h-11" onClick={() => onRelease(hold)}>
              {t("lift")}
            </Button>
          ) : null}
        </li>
      ))}
    </ul>
  );
}
