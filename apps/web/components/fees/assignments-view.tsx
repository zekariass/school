"use client";

import { useQuery } from "@tanstack/react-query";
import { PlusIcon, SlidersHorizontalIcon, UserCheckIcon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage, fieldErrors } from "@/lib/console/errors";
import { canManageFees } from "@/lib/fees/access";
import { buildAssignment, buildBulk, type BulkTarget, type FormError } from "@/lib/fees/forms";
import { fetchAssignments, fk, type Assignment, type FeeStructure } from "@/lib/fees/queries";
import { fetchClasses, sk } from "@/lib/school/queries";
import { ListBody, useFeeList, useProblemMessage } from "./fees-ui";
import { useGradeLevels, usePlanOptions, useStructureOptions } from "./lookups";
import { StudentSelect } from "./student-select";

/** Which student pays which structure (one live assignment per student and year), with the optional items they take. */
export function AssignmentsView() {
  const t = useTranslations("school.fees.assignments");
  const { school, permissions } = useSchool();
  const manage = canManageFees(permissions);
  const format = useFormatDate();
  const [structureId, setStructureId] = useState("");
  const [status, setStatus] = useState("ACTIVE");
  const [dialog, setDialog] = useState<"one" | "bulk" | null>(null);
  const [optionalFor, setOptionalFor] = useState<Assignment | null>(null);
  const [ending, setEnding] = useState<Assignment | null>(null);
  const structures = useStructureOptions();
  const plans = usePlanOptions();
  const filters = {
    ...(structureId ? { feeStructureId: structureId } : {}),
    ...(status ? { status: status as "ACTIVE" | "ENDED" } : {}),
  };
  const list = useFeeList(fk.assignments(school.id, filters), (cursor) => fetchAssignments(school.id, filters, cursor));
  const structureName = (id: string) => structures.data?.items.find((s) => s.id === id)?.name ?? "";
  const planName = (id?: string) => (id ? plans.data?.items.find((p) => p.id === id)?.name : undefined);
  const end = useSubmit({
    mutationFn: async (assignment: Assignment) =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/assignments/{assignmentId}/end", {
          params: { path: { schoolId: school.id, assignmentId: assignment.id } },
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("ended"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => setEnding(null),
  });
  const actions = manage ? (
    <div className="flex flex-wrap gap-2">
      <Button onClick={() => setDialog("one")}>
        <PlusIcon className="size-4" aria-hidden />
        {t("add")}
      </Button>
      <Button variant="outline" onClick={() => setDialog("bulk")}>
        <UsersIcon className="size-4" aria-hidden />
        {t("addMany")}
      </Button>
    </div>
  ) : null;

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-muted-foreground">{t("intro")}</p>
        {actions}
      </div>
      <div className="grid gap-3 sm:grid-cols-2">
        <SelectField
          label={t("filters.structure")}
          value={structureId}
          onChange={setStructureId}
          noneLabel={t("filters.allStructures")}
          options={(structures.data?.items ?? []).map((s) => ({ value: s.id, label: s.name }))}
        />
        <SelectField
          label={t("filters.status")}
          value={status}
          onChange={setStatus}
          noneLabel={t("filters.allStatuses")}
          options={[
            { value: "ACTIVE", label: t("status.ACTIVE") },
            { value: "ENDED", label: t("status.ENDED") },
          ]}
        />
      </div>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={UserCheckIcon} emptyAction={actions}>
        {(rows: Assignment[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("columns.student")}</TableHead>
                  <TableHead>{t("columns.structure")}</TableHead>
                  <TableHead>{t("columns.plan")}</TableHead>
                  <TableHead>{t("columns.since")}</TableHead>
                  <TableHead>{t("columns.status")}</TableHead>
                  {manage ? <TableHead className="text-end">{t("columns.actions")}</TableHead> : null}
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((assignment) => (
                  <TableRow key={assignment.id}>
                    <TableCell className="font-semibold whitespace-normal">{assignment.studentName}</TableCell>
                    <TableCell className="whitespace-normal">
                      {structureName(assignment.feeStructureId)}
                      {assignment.optionalItemIds.length > 0 ? <span className="text-muted-foreground"> · {t("withOptional", { count: assignment.optionalItemIds.length })}</span> : null}
                    </TableCell>
                    <TableCell>{planName(assignment.paymentPlanId) ?? t("noPlan")}</TableCell>
                    <TableCell>{format(assignment.effectiveOn)}</TableCell>
                    <TableCell>
                      <Badge variant={assignment.status === "ACTIVE" ? "secondary" : "outline"}>{t(`status.${assignment.status}`)}</Badge>
                    </TableCell>
                    {manage ? (
                      <TableCell className="text-end">
                        {assignment.status === "ACTIVE" ? (
                          <div className="flex justify-end gap-1">
                            <Button size="sm" variant="outline" onClick={() => setOptionalFor(assignment)}>
                              <SlidersHorizontalIcon className="size-4" aria-hidden />
                              {t("optionalItems")}
                            </Button>
                            <Button size="sm" variant="outline" onClick={() => setEnding(assignment)}>
                              {t("end")}
                            </Button>
                          </div>
                        ) : null}
                      </TableCell>
                    ) : null}
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </ListBody>
      {dialog === "one" ? <AssignOneDialog onClose={() => setDialog(null)} /> : null}
      {dialog === "bulk" ? <AssignManyDialog onClose={() => setDialog(null)} /> : null}
      {optionalFor ? <OptionalItemsDialog assignment={optionalFor} onClose={() => setOptionalFor(null)} /> : null}
      {ending ? (
        <ConfirmDialog
          title={t("endTitle", { name: ending.studentName })}
          description={t("endBody")}
          confirmLabel={t("end")}
          pending={end.isPending}
          error={end.isError ? errorMessage(end.error, t("saveFailed")) : null}
          onConfirm={() => end.mutate(ending)}
          onClose={() => setEnding(null)}
        />
      ) : null}
    </div>
  );
}

/** The optional (transport, meals) items of a structure, as a checklist. */
function OptionalChecklist({ structure, value, onChange }: { structure: FeeStructure | undefined; value: string[]; onChange: (ids: string[]) => void }) {
  const t = useTranslations("school.fees.assignments");
  const optional = (structure?.items ?? []).filter((item) => item.optional);
  if (optional.length === 0) return null;
  return (
    <fieldset className="flex flex-col gap-1">
      <legend className="text-sm font-medium">{t("fields.optional")}</legend>
      {optional.map((item) => (
        <CheckboxField
          key={item.id}
          label={item.name}
          checked={value.includes(item.feeItemId)}
          onChange={(checked) => onChange(checked ? [...value, item.feeItemId] : value.filter((id) => id !== item.feeItemId))}
        />
      ))}
    </fieldset>
  );
}

function AssignOneDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("school.fees.assignments");
  const tv = useTranslations("school.fees.validation");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const structures = useStructureOptions("ACTIVE");
  const plans = usePlanOptions();
  const [student, setStudent] = useState<{ id: string; name: string } | null>(null);
  const [structureId, setStructureId] = useState("");
  const [planId, setPlanId] = useState("");
  const [effectiveOn, setEffectiveOn] = useState("");
  const [optional, setOptional] = useState<string[]>([]);
  const [errors, setErrors] = useState<Record<string, FormError>>({});
  const structure = structures.data?.items.find((s) => s.id === structureId);
  const form = () => ({ studentId: student?.id ?? "", feeStructureId: structureId, paymentPlanId: planId, effectiveOn, optionalItemIds: optional });

  const save = useSubmit({
    mutationFn: async (_: void, idempotencyKey) => {
      const built = buildAssignment(form());
      if (!built.ok) throw new Error("invalid");
      return unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/assignments", {
          params: { path: { schoolId: school.id } },
          headers: { "Idempotency-Key": idempotencyKey },
          body: built.body,
        }),
      );
    },
    invalidate: [fk.all(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const server = fieldErrors(save.error);
  const message = (field: string) => (errors[field] ? tv(errors[field]) : (server[field] ?? null));

  function submit() {
    const built = buildAssignment(form());
    if (!built.ok) {
      setErrors(built.errors);
      return;
    }
    setErrors({});
    save.mutate();
  }

  return (
    <FormDialog
      icon={UserCheckIcon}
      title={t("add")}
      description={t("addHint")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? problem(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <StudentSelect label={t("fields.student")} value={student} onChange={setStudent} error={message("studentId")} from="fees" />
      <SelectField
        label={t("fields.structure")}
        value={structureId}
        onChange={(value) => {
          setStructureId(value);
          setOptional([]);
        }}
        placeholder={t("fields.pick")}
        error={message("feeStructureId")}
        options={(structures.data?.items ?? []).map((s) => ({ value: s.id, label: s.name }))}
      />
      <SelectField
        label={t("fields.plan")}
        hint={t("fields.planHint")}
        value={planId}
        onChange={setPlanId}
        noneLabel={t("noPlan")}
        options={(plans.data?.items ?? []).map((p) => ({ value: p.id, label: p.name }))}
      />
      <OptionalChecklist structure={structure} value={optional} onChange={setOptional} />
      <FormField label={t("fields.effectiveOn")} hint={t("fields.effectiveOnHint")} error={message("effectiveOn")}>
        {(props) => <Input {...props} type="date" value={effectiveOn} onChange={(e) => setEffectiveOn(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

function AssignManyDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("school.fees.assignments");
  const tv = useTranslations("school.fees.validation");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const structures = useStructureOptions("ACTIVE");
  const plans = usePlanOptions();
  const grades = useGradeLevels();
  const classes = useQuery({
    queryKey: sk.classList(school.id, { picker: true }),
    queryFn: () => fetchClasses(school.id, {}, undefined, 100),
    staleTime: 60_000,
  });
  const [structureId, setStructureId] = useState("");
  const [target, setTarget] = useState<BulkTarget>("grade");
  const [targetId, setTargetId] = useState("");
  const [planId, setPlanId] = useState("");
  const [effectiveOn, setEffectiveOn] = useState("");
  const [errors, setErrors] = useState<Record<string, FormError>>({});

  const save = useSubmit({
    mutationFn: async () => {
      const built = buildBulk({ feeStructureId: structureId, target, targetId, paymentPlanId: planId, effectiveOn });
      if (!built.ok) throw new Error("invalid");
      return unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/assignments/bulk", {
          params: { path: { schoolId: school.id } },
          body: built.body,
        }),
      );
    },
    invalidate: [fk.all(school.id)],
    errorFallback: t("saveFailed"),
    toastOnError: false,
  });
  const server = fieldErrors(save.error);
  const message = (field: string) => (errors[field] ? tv(errors[field]) : (server[field] ?? null));

  function submit() {
    const built = buildBulk({ feeStructureId: structureId, target, targetId, paymentPlanId: planId, effectiveOn });
    if (!built.ok) {
      setErrors(built.errors);
      return;
    }
    setErrors({});
    save.mutate();
  }

  const result = save.data;
  if (result) {
    return (
      <ConfirmDialog
        title={t("bulkDoneTitle")}
        description={t("bulkDone", { assigned: result.assigned, already: result.alreadyAssigned, considered: result.considered })}
        confirmLabel={t("done")}
        destructive={false}
        hideCancel
        onConfirm={onClose}
        onClose={onClose}
      />
    );
  }

  return (
    <FormDialog
      icon={UsersIcon}
      title={t("addMany")}
      description={t("addManyHint")}
      submitLabel={t("assign")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? problem(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <SelectField
        label={t("fields.structure")}
        value={structureId}
        onChange={setStructureId}
        placeholder={t("fields.pick")}
        error={message("feeStructureId")}
        options={(structures.data?.items ?? []).map((s) => ({ value: s.id, label: s.name }))}
      />
      <SelectField
        label={t("fields.target")}
        value={target}
        onChange={(value) => {
          setTarget(value as BulkTarget);
          setTargetId("");
        }}
        options={[
          { value: "grade", label: t("target.grade") },
          { value: "class", label: t("target.class") },
        ]}
      />
      <SelectField
        label={target === "grade" ? t("fields.grade") : t("fields.class")}
        value={targetId}
        onChange={setTargetId}
        placeholder={t("fields.pick")}
        error={message("targetId")}
        options={
          target === "grade"
            ? (grades.data ?? []).map((g) => ({ value: g.id, label: g.name }))
            : (classes.data?.items ?? []).map((c) => ({ value: c.id, label: c.name }))
        }
      />
      <SelectField
        label={t("fields.plan")}
        hint={t("fields.planHint")}
        value={planId}
        onChange={setPlanId}
        noneLabel={t("noPlan")}
        options={(plans.data?.items ?? []).map((p) => ({ value: p.id, label: p.name }))}
      />
      <FormField label={t("fields.effectiveOn")} hint={t("fields.effectiveOnHint")} error={message("effectiveOn")}>
        {(props) => <Input {...props} type="date" value={effectiveOn} onChange={(e) => setEffectiveOn(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

function OptionalItemsDialog({ assignment, onClose }: { assignment: Assignment; onClose: () => void }) {
  const t = useTranslations("school.fees.assignments");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const structures = useStructureOptions();
  const structure = structures.data?.items.find((s) => s.id === assignment.feeStructureId);
  const [value, setValue] = useState<string[]>(assignment.optionalItemIds);
  const save = useSubmit({
    mutationFn: async () =>
      unwrap(
        await getBrowserApi().PUT("/api/v1/schools/{schoolId}/fees/assignments/{assignmentId}/optional-items", {
          params: { path: { schoolId: school.id, assignmentId: assignment.id } },
          body: { optionalItemIds: value },
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const hasOptional = (structure?.items ?? []).some((item) => item.optional);
  return (
    <FormDialog
      icon={SlidersHorizontalIcon}
      title={t("optionalTitle", { name: assignment.studentName })}
      description={t("optionalHint")}
      pending={save.isPending}
      error={save.isError ? problem(save.error, t("saveFailed")) : null}
      onSubmit={() => save.mutate()}
      onClose={onClose}
    >
      {hasOptional ? <OptionalChecklist structure={structure} value={value} onChange={setValue} /> : <p className="text-sm text-muted-foreground">{t("noOptional")}</p>}
    </FormDialog>
  );
}
