"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { PlusIcon, ShareIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { addRule, draftsFromRules, MAX_RULES, offeredRuleTypes, removeRule, rolesProblem, toggleRole, toRequest, type DraftRule } from "@/lib/library/access";
import { fetchClassChoices, LIBRARY_GC_MS, lk, replaceAccess } from "@/lib/library/queries";
import { AUDIENCE_ROLES, type LibraryCapabilities, type RuleType } from "@/lib/library/types";
import { useAccessRules, useGrades } from "./use-library";
import { Notice } from "@/components/ui/notice";

/**
 * Who may read a published resource: a list of rules (the whole school, a grade, a class, one person, the public), each with
 * the roles it addresses. The list is replaced as a whole. What the person may add comes from the API's capabilities and the
 * API says no again (403 `library.audience_denied`); rules the editor cannot make, such as one for a single person, are kept
 * and can only be removed. Nothing here decides who can read: the API evaluates the rules on every request.
 */
export function AccessDialog({
  schoolId,
  resourceId,
  capabilities,
  onClose,
}: {
  schoolId: string;
  resourceId: string;
  capabilities: LibraryCapabilities;
  onClose: () => void;
}) {
  const t = useTranslations("school.library.access");
  const tc = useTranslations("common");
  const rules = useAccessRules(schoolId, resourceId, true);
  return rules.isPending ? (
    <FormDialog title={t("title")} icon={ShareIcon} onSubmit={() => undefined} onClose={onClose} submitLabel={t("save")}>
      <LoadingRows rows={3} />
    </FormDialog>
  ) : rules.isError ? (
    <FormDialog title={t("title")} icon={ShareIcon} onSubmit={onClose} onClose={onClose} submitLabel={tc("close")}>
      <ErrorNotice message={errorMessage(rules.error, t("loadFailed"))} onRetry={() => void rules.refetch()} />
    </FormDialog>
  ) : (
    <AccessEditor schoolId={schoolId} resourceId={resourceId} capabilities={capabilities} initial={draftsFromRules(rules.data)} onClose={onClose} />
  );
}

function AccessEditor({
  schoolId,
  resourceId,
  capabilities,
  initial,
  onClose,
}: {
  schoolId: string;
  resourceId: string;
  capabilities: LibraryCapabilities;
  initial: DraftRule[];
  onClose: () => void;
}) {
  const t = useTranslations("school.library.access");
  const tRoles = useTranslations("school.library.access.roles");
  const tTypes = useTranslations("school.library.access.ruleTypes");
  const queryClient = useQueryClient();
  const [rules, setRules] = useState<DraftRule[]>(initial);
  const [error, setError] = useState<string | null>(null);
  const [showProblem, setShowProblem] = useState(false);
  const [newType, setNewType] = useState<RuleType>(() => offeredRuleTypes(capabilities)[0] ?? "CLASS");
  const [target, setTarget] = useState("");
  const offered = offeredRuleTypes(capabilities);
  const grades = useGrades(schoolId);
  const classes = useQuery({
    queryKey: lk.classes(schoolId, !capabilities.canManage),
    queryFn: () => fetchClassChoices(schoolId, !capabilities.canManage),
    enabled: offered.includes("CLASS"),
    staleTime: 60_000,
    gcTime: LIBRARY_GC_MS,
    retry: false,
  });

  const gradeName = (id?: string) => grades.data?.find((g) => g.id === id)?.name;
  const className = (id?: string) => classes.data?.items.find((c) => c.id === id)?.name;
  const targetLabel = (rule: DraftRule): string => {
    switch (rule.type) {
      case "GRADE_LEVEL":
        return gradeName(rule.gradeLevelId) ?? t("aGrade");
      case "CLASS":
        return className(rule.classId) ?? t("aClass");
      case "USER":
        return t("aPerson");
      default:
        return "";
    }
  };

  const needsTarget = newType === "GRADE_LEVEL" || newType === "CLASS";
  const targetOptions =
    newType === "GRADE_LEVEL"
      ? (grades.data ?? []).filter((g) => g.active).map((g) => ({ value: g.id, label: g.name }))
      : (classes.data?.items ?? []).map((c) => ({ value: c.id, label: c.name }));

  function add() {
    if (needsTarget && !target) return;
    setRules((prev) => addRule(prev, { type: newType, roles: [...AUDIENCE_ROLES], ...(newType === "GRADE_LEVEL" ? { gradeLevelId: target } : {}), ...(newType === "CLASS" ? { classId: target } : {}) }));
    setTarget("");
  }

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => replaceAccess(schoolId, resourceId, toRequest(rules)),
    onSuccess: async () => {
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: lk.all });
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t("title")}
      description={t("help")}
      icon={ShareIcon}
      submitLabel={t("save")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (rolesProblem(rules)) {
          setShowProblem(true);
          return;
        }
        save.mutate();
      }}
      onClose={onClose}
      className="sm:max-w-xl"
    >
      <div className="flex flex-col gap-4" data-testid="library-access">
        {rules.length === 0 ? (
          <Notice tone="neutral" role="status" data-testid="library-access-none">
            {t("none")}
          </Notice>
        ) : (
          <ul className="flex flex-col gap-2">
            {rules.map((rule) => (
              <li key={rule.key} className="flex flex-col gap-2 rounded-lg border p-3" data-testid="library-access-rule" data-type={rule.type}>
                <div className="flex items-center justify-between gap-2">
                  <p className="text-sm font-semibold">
                    {tTypes(rule.type)}
                    {targetLabel(rule) ? `: ${targetLabel(rule)}` : ""}
                  </p>
                  <Button type="button" variant="ghost" size="icon-sm" aria-label={t("removeRule")} onClick={() => setRules((prev) => removeRule(prev, rule.key))}>
                    <Trash2Icon aria-hidden />
                  </Button>
                </div>
                <fieldset className="flex flex-wrap gap-x-4">
                  <legend className="sr-only">{t("rolesLegend")}</legend>
                  {AUDIENCE_ROLES.map((role) => (
                    <label key={role} className="flex min-h-11 cursor-pointer items-center gap-2 text-sm">
                      <input type="checkbox" className="size-5 accent-primary" checked={rule.roles.includes(role)} onChange={() => setRules((prev) => toggleRole(prev, rule.key, role))} />
                      {tRoles(role)}
                    </label>
                  ))}
                </fieldset>
              </li>
            ))}
          </ul>
        )}
        {showProblem && rolesProblem(rules) ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {t("rolesRequired")}
          </p>
        ) : null}
        {rules.some((r) => r.type === "PUBLIC") ? <p className="text-sm text-muted-foreground">{t("publicNote")}</p> : null}

        <div className="flex flex-col gap-3 rounded-lg border border-dashed p-3">
          <p className="text-sm font-semibold">{t("addTitle")}</p>
          <SelectField
            label={t("addType")}
            value={newType}
            onChange={(value) => {
              setNewType(value as RuleType);
              setTarget("");
            }}
            options={offered.map((type) => ({ value: type, label: tTypes(type) }))}
          />
          {needsTarget ? <SelectField label={newType === "GRADE_LEVEL" ? t("pickGrade") : t("pickClass")} value={target} onChange={setTarget} options={targetOptions} placeholder={t("pick")} /> : null}
          <div>
            <Button type="button" variant="outline" onClick={add} disabled={(needsTarget && !target) || rules.length >= MAX_RULES} data-testid="library-access-add">
              <PlusIcon aria-hidden />
              {t("add")}
            </Button>
          </div>
        </div>
      </div>
    </FormDialog>
  );
}
