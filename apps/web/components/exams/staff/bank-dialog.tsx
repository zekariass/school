"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LibraryIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { BANK_VISIBILITIES, bankProblems, bankRequest, emptyBank, MAX_BANK_NAME, type BankProblem, type BankState } from "@/lib/exams/staff/bank-form";
import { createBank, updateBank } from "@/lib/exams/staff/bank-queries";
import { exk } from "@/lib/exams/staff/keys";
import type { Bank, BankVisibility } from "@/lib/exams/staff/types";
import { useKeyTracker } from "./use-banks";

interface Props {
  schoolId: string;
  /** Absent for a new bank. */
  bank?: Bank;
  subjects: readonly { id: string; name: string }[];
  grades: readonly { id: string; name: string }[];
  onClose: () => void;
  onSaved: (bank: Bank) => void;
}

/** A new bank, or the name and sharing of one (the subject and grade are fixed once it exists). */
export function BankDialog({ schoolId, bank, subjects, grades, onClose, onSaved }: Props) {
  const t = useTranslations("school.questionBanks");
  const queryClient = useQueryClient();
  const keys = useKeyTracker();
  const [state, setState] = useState<BankState>(() =>
    bank ? { name: bank.name, visibility: bank.visibility, subjectId: bank.subjectId ?? "", gradeLevelId: bank.gradeLevelId ?? "" } : emptyBank(),
  );
  const [problems, setProblems] = useState<BankProblem[]>([]);
  const [error, setError] = useState<string | null>(null);
  const set = (patch: Partial<BankState>) => setState((previous) => ({ ...previous, ...patch }));

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => {
      if (bank) return updateBank(schoolId, bank.id, { name: state.name.trim(), visibility: state.visibility });
      const body = bankRequest(state);
      return createBank(schoolId, body, keys.keyFor(body));
    },
    onSuccess: async (saved) => {
      keys.done();
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: exk.banks(schoolId) });
      onSaved(saved);
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });
  const problem = (...which: BankProblem[]) => {
    const found = problems.find((p) => which.includes(p));
    return found ? t(`problems.${found}`) : null;
  };

  return (
    <FormDialog
      icon={LibraryIcon}
      title={t(bank ? "editTitle" : "newTitle")}
      pending={save.isPending}
      error={error}
      onClose={onClose}
      onSubmit={() => {
        setError(null);
        const found = bankProblems(state);
        setProblems(found);
        if (found.length === 0) save.mutate();
      }}
    >
      <FormField label={t("name")} error={problem("nameRequired", "nameTooLong")}>
        {(props) => <Input {...props} autoComplete="off" maxLength={MAX_BANK_NAME} value={state.name} onChange={(e) => set({ name: e.target.value })} />}
      </FormField>
      <SelectField
        label={t("sharing")}
        value={state.visibility}
        onChange={(visibility) => set({ visibility: visibility as BankVisibility })}
        options={BANK_VISIBILITIES.map((value) => ({ value, label: t(`visibility.${value}`) }))}
        hint={t(`visibilityHint.${state.visibility}`)}
      />
      {bank ? null : (
        <>
          <SelectField
            label={t("subject")}
            value={state.subjectId}
            onChange={(subjectId) => set({ subjectId })}
            options={subjects.map((s) => ({ value: s.id, label: s.name }))}
            noneLabel={t("noSubject")}
            error={problem("subjectRequired")}
          />
          <SelectField
            label={t("grade")}
            value={state.gradeLevelId}
            onChange={(gradeLevelId) => set({ gradeLevelId })}
            options={grades.map((g) => ({ value: g.id, label: g.name }))}
            noneLabel={t("noGrade")}
          />
        </>
      )}
    </FormDialog>
  );
}
