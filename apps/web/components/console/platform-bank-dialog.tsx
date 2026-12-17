"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { LibraryIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { fetchCountries, queryKeys } from "@/lib/console/queries";
import { MAX_BANK_NAME } from "@/lib/exams/staff/bank-form";
import { createBank, fetchBankEducationSystems, updateBank } from "@/lib/exams/staff/bank-queries";
import { EXAM_STAFF_GC_MS, PLATFORM_BANK_SCOPE, exk } from "@/lib/exams/staff/keys";
import { createKeyTracker } from "@/lib/exams/staff/op-key";
import type { Bank } from "@/lib/exams/staff/types";

/**
 * A new platform bank, or the name and audience of one. The audience is optional: a bank meant for one country and/or one education
 * system is browsed only by schools of that country and system (the API decides, `GET /schools/{id}/question-banks`); with neither
 * set every school sees it. A platform bank has no subject, grade or sharing level.
 */
export function PlatformBankDialog({ bank, onClose, onSaved }: { bank?: Bank; onClose: () => void; onSaved: (bank: Bank) => void }) {
  const t = useTranslations("console.questionBanks");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const [keys] = useState(() => createKeyTracker());
  const [name, setName] = useState(bank?.name ?? "");
  const [country, setCountry] = useState(bank?.countryCode ?? "");
  const [system, setSystem] = useState(bank?.educationSystemId ?? "");
  const [nameProblem, setNameProblem] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const countries = useQuery({ queryKey: queryKeys.countries, queryFn: fetchCountries, staleTime: 600_000 });
  const systems = useQuery({ queryKey: exk.educationSystems(), queryFn: fetchBankEducationSystems, staleTime: 600_000, gcTime: EXAM_STAFF_GC_MS, retry: false });

  // A picker only: an education system of another country would be refused by the API.
  const offered = (systems.data ?? []).filter((s) => country === "" || !s.countryCode || s.countryCode === country);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const trimmed = name.trim();
      if (bank) {
        return updateBank(PLATFORM_BANK_SCOPE, bank.id, {
          name: trimmed,
          ...(country ? { countryCode: country } : { clearCountry: true }),
          ...(system ? { educationSystemId: system } : { clearEducationSystem: true }),
        });
      }
      const body = { name: trimmed, ...(country ? { countryCode: country } : {}), ...(system ? { educationSystemId: system } : {}) };
      return createBank(PLATFORM_BANK_SCOPE, body, keys.keyFor(body));
    },
    onSuccess: async (saved) => {
      keys.done();
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: exk.banks(PLATFORM_BANK_SCOPE) });
      onSaved(saved);
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      icon={LibraryIcon}
      title={t(bank ? "editTitle" : "newTitle")}
      description={t("audienceHelp")}
      pending={save.isPending}
      error={error}
      onClose={onClose}
      onSubmit={() => {
        setError(null);
        const trimmed = name.trim();
        const problem = trimmed === "" ? t("problems.nameRequired") : trimmed.length > MAX_BANK_NAME ? t("problems.nameTooLong") : null;
        setNameProblem(problem);
        if (!problem) save.mutate();
      }}
    >
      <FormField label={t("name")} error={nameProblem}>
        {(props) => <Input {...props} autoComplete="off" maxLength={MAX_BANK_NAME} value={name} onChange={(e) => setName(e.target.value)} data-testid="platform-bank-name" />}
      </FormField>
      <SelectField
        label={t("country")}
        value={country}
        onChange={(code) => {
          setCountry(code);
          // The chosen system must still belong to the country.
          const current = (systems.data ?? []).find((s) => s.id === system);
          if (code && current?.countryCode && current.countryCode !== code) setSystem("");
        }}
        options={(countries.data ?? []).map((c) => ({ value: c.code, label: c.nameI18n[locale] ?? c.nameI18n.en ?? c.code }))}
        noneLabel={t("anyCountry")}
      />
      <SelectField
        label={t("educationSystem")}
        value={system}
        onChange={setSystem}
        options={offered.map((s) => ({ value: s.id, label: s.countryCode ? `${s.name} (${s.countryCode})` : s.name }))}
        noneLabel={t("anySystem")}
        hint={t("educationSystemHint")}
      />
    </FormDialog>
  );
}
