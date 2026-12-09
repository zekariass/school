"use client";

import { ScaleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useCategoryLabel } from "@/components/governance/parts";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Switch } from "@/components/ui/switch";
import type { PolicyBody } from "@/lib/governance/queries";
import { LIMITS, type PolicyScope, type RetentionCategory } from "@/lib/governance/types";
import { policyBody, validatePolicy, type PolicyErrors, type PolicyInput } from "@/lib/governance/view";
import { shortId } from "@/lib/short-id";

export const EMPTY_POLICY: PolicyInput = {
  scopeType: "PLATFORM",
  category: "",
  days: "",
  countryCode: "",
  schoolId: "",
  legallyReviewed: false,
};

/**
 * Set or replace the retention policy of one category at one scope (platform, a country or a school). The action is the
 * one the category's purge performs (shown, not chosen: the API refuses any other). When a policy is being changed its
 * scope and category are fixed. The period is a number of days between 1 and 36,500; "legally reviewed" is ticked only
 * once counsel confirmed the period.
 */
export function PolicyDialog({
  initial = EMPTY_POLICY,
  editing,
  categories,
  countries,
  schools,
  pending,
  error,
  onSubmit,
  onClose,
}: {
  initial?: PolicyInput;
  editing: boolean;
  categories: readonly RetentionCategory[];
  countries: readonly { code: string; name: string }[];
  schools: readonly { id: string; name: string }[];
  pending: boolean;
  error: string | null;
  onSubmit: (body: PolicyBody) => void;
  onClose: () => void;
}) {
  const t = useTranslations("console.governance.policy");
  const ta = useTranslations("governance.action");
  const category = useCategoryLabel();
  const [input, setInput] = useState<PolicyInput>(initial);
  const [errors, setErrors] = useState<PolicyErrors | null>(null);
  const set = (patch: Partial<PolicyInput>) => setInput((current) => ({ ...current, ...patch }));
  const errorText = (code: "required" | "invalid" | undefined) => (code ? t(`errors.${code}`) : null);
  const chosen = categories.find((c) => c.code === input.category);
  // A school or country whose name is not in the pickers is still shown by its code.
  const countryName = (c: { code: string; name: string }) => c.name || c.code;

  return (
    <FormDialog
      icon={ScaleIcon}
      title={editing ? t("titleEdit") : t("titleNew")}
      description={t("description")}
      submitLabel={t("submit")}
      pending={pending}
      error={error}
      onClose={onClose}
      onSubmit={() => {
        const found = validatePolicy(input);
        setErrors(found);
        if (Object.keys(found).length > 0) return;
        onSubmit(policyBody(input, categories));
      }}
    >
      <FormField label={t("scope")}>
        {(props) => (
          <Select value={input.scopeType} onValueChange={(next) => set({ scopeType: next as PolicyScope })} disabled={editing}>
            <SelectTrigger {...props} className="w-full" data-testid="policy-scope">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="PLATFORM">{t("scopes.PLATFORM")}</SelectItem>
              <SelectItem value="COUNTRY">{t("scopes.COUNTRY")}</SelectItem>
              <SelectItem value="SCHOOL">{t("scopes.SCHOOL")}</SelectItem>
            </SelectContent>
          </Select>
        )}
      </FormField>
      {input.scopeType === "COUNTRY" ? (
        <FormField label={t("country")} error={errorText(errors?.countryCode)}>
          {(props) => (
            <Select value={input.countryCode} onValueChange={(next) => set({ countryCode: next })} disabled={editing}>
              <SelectTrigger {...props} className="w-full" data-testid="policy-country">
                <SelectValue placeholder={t("countryChoose")} />
              </SelectTrigger>
              <SelectContent>
                {countries.map((c) => (
                  <SelectItem key={c.code} value={c.code}>
                    {countryName(c)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </FormField>
      ) : null}
      {input.scopeType === "SCHOOL" ? (
        <FormField label={t("school")} error={errorText(errors?.schoolId)}>
          {(props) => (
            <Select value={input.schoolId} onValueChange={(next) => set({ schoolId: next })} disabled={editing}>
              <SelectTrigger {...props} className="w-full" data-testid="policy-school">
                <SelectValue placeholder={t("schoolChoose")} />
              </SelectTrigger>
              <SelectContent>
                {schools.map((s) => (
                  <SelectItem key={s.id} value={s.id}>
                    {s.name}
                  </SelectItem>
                ))}
                {input.schoolId && !schools.some((s) => s.id === input.schoolId) ? (
                  <SelectItem value={input.schoolId}>{shortId(input.schoolId)}</SelectItem>
                ) : null}
              </SelectContent>
            </Select>
          )}
        </FormField>
      ) : null}
      <FormField label={t("category")} error={errorText(errors?.category)}>
        {(props) => (
          <Select value={input.category} onValueChange={(next) => set({ category: next })} disabled={editing}>
            <SelectTrigger {...props} className="w-full" data-testid="policy-category">
              <SelectValue placeholder={t("categoryChoose")} />
            </SelectTrigger>
            <SelectContent>
              {categories.map((c) => (
                <SelectItem key={c.code} value={c.code}>
                  {category(c.code)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
      {chosen ? (
        <p className="text-sm text-muted-foreground" data-testid="policy-action">
          {t("action", { action: ta(chosen.action) })}
        </p>
      ) : null}
      <FormField
        label={t("days")}
        hint={t("daysHint", { min: LIMITS.retentionDaysMin, max: LIMITS.retentionDaysMax })}
        error={errorText(errors?.days)}
      >
        {(props) => (
          <Input
            {...props}
            value={input.days}
            onChange={(event) => set({ days: event.target.value })}
            inputMode="numeric"
            autoComplete="off"
            maxLength={6}
            data-testid="policy-days"
          />
        )}
      </FormField>
      <div className="flex items-center gap-3">
        <Switch id="policy-reviewed" checked={input.legallyReviewed} onCheckedChange={(checked) => set({ legallyReviewed: checked })} />
        <label htmlFor="policy-reviewed" className="cursor-pointer text-sm font-medium">
          {t("reviewed")}
        </label>
      </div>
      <p className="text-sm text-muted-foreground">{t("reviewedHint")}</p>
    </FormDialog>
  );
}
