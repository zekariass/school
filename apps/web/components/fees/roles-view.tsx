"use client";

import { useQuery } from "@tanstack/react-query";
import { PlusIcon, UserCogIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage } from "@/lib/console/errors";
import { canAssignFeeRoles } from "@/lib/fees/access";
import { FEES_GC_MS, FEE_ROLES, fetchFeeRoles, fk, type FeeRole, type FeeRoleCode } from "@/lib/fees/queries";
import { fetchStaff, sk } from "@/lib/school/queries";
import { useDebounced } from "@/lib/school/use-debounced";

/**
 * Who handles the school's money besides the administrators: bursars (record payments) and finance managers (set up, verify,
 * void, report). Two different people hold the two roles so that nobody both records and verifies. The API refuses giving
 * oneself a role (`fee.role_self_assign`) and says so.
 */
export function RolesView() {
  const t = useTranslations("school.fees.roles");
  const { school, permissions } = useSchool();
  const manage = canAssignFeeRoles(permissions);
  const formatInstant = useFormatInstant(school.timezone);
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState<FeeRole | null>(null);
  const roles = useQuery({ queryKey: fk.roles(school.id), queryFn: () => fetchFeeRoles(school.id), gcTime: FEES_GC_MS });
  const remove = useSubmit({
    mutationFn: async (role: FeeRole) =>
      unwrap(
        await getBrowserApi().DELETE("/api/v1/schools/{schoolId}/fees/roles/{userId}/{role}", {
          params: { path: { schoolId: school.id, userId: role.userId, role: role.role } },
        }),
      ),
    invalidate: [fk.roles(school.id)],
    successMessage: t("removed"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => setRemoving(null),
  });
  const add = manage ? (
    <Button onClick={() => setAdding(true)}>
      <PlusIcon className="size-4" aria-hidden />
      {t("add")}
    </Button>
  ) : null;

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
        {add}
      </div>
      {roles.isPending ? (
        <LoadingRows rows={3} />
      ) : roles.isError ? (
        <ErrorNotice message={errorMessage(roles.error, t("loadFailed"))} onRetry={() => void roles.refetch()} />
      ) : roles.data.length === 0 ? (
        <EmptyNotice icon={UserCogIcon} action={add}>
          {t("empty")}
        </EmptyNotice>
      ) : (
        <div className="rounded-2xl border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("columns.person")}</TableHead>
                <TableHead>{t("columns.role")}</TableHead>
                <TableHead>{t("columns.since")}</TableHead>
                {manage ? <TableHead className="text-end">{t("columns.actions")}</TableHead> : null}
              </TableRow>
            </TableHeader>
            <TableBody>
              {roles.data.map((row) => (
                <TableRow key={`${row.userId}-${row.role}`}>
                  <TableCell className="font-semibold whitespace-normal">{row.displayName}</TableCell>
                  <TableCell>
                    <Badge variant="secondary">{t(`roleNames.${row.role}`)}</Badge>
                  </TableCell>
                  <TableCell>{formatInstant(row.grantedAt)}</TableCell>
                  {manage ? (
                    <TableCell className="text-end">
                      <Button size="sm" variant="outline" aria-label={t("removeNamed", { name: row.displayName, role: t(`roleNames.${row.role}`) })} onClick={() => setRemoving(row)}>
                        {t("remove")}
                      </Button>
                    </TableCell>
                  ) : null}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
      {adding ? <AddRoleDialog onClose={() => setAdding(false)} /> : null}
      {removing ? (
        <ConfirmDialog
          title={t("removeTitle", { name: removing.displayName })}
          description={t("removeBody", { role: t(`roleNames.${removing.role}`) })}
          confirmLabel={t("remove")}
          pending={remove.isPending}
          error={remove.isError ? errorMessage(remove.error, t("saveFailed")) : null}
          onConfirm={() => remove.mutate(removing)}
          onClose={() => setRemoving(null)}
        />
      ) : null}
    </div>
  );
}

function AddRoleDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("school.fees.roles");
  const tv = useTranslations("school.fees.validation");
  const { school } = useSchool();
  const [search, setSearch] = useState("");
  const [userId, setUserId] = useState("");
  const [role, setRole] = useState<FeeRoleCode>("BURSAR");
  const [missing, setMissing] = useState(false);
  const q = useDebounced(search.trim());
  const staff = useQuery({
    queryKey: sk.staffList(school.id, { picker: true, q }),
    queryFn: () => fetchStaff(school.id, { status: "ACTIVE", q }, undefined, 30),
    staleTime: 30_000,
  });
  const people = (staff.data?.items ?? []).filter((s) => s.status === "ACTIVE");
  const save = useSubmit({
    mutationFn: async () =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/roles", {
          params: { path: { schoolId: school.id } },
          body: { userId, role },
        }),
      ),
    invalidate: [fk.roles(school.id)],
    successMessage: t("added"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });

  function submit() {
    if (!userId) {
      setMissing(true);
      return;
    }
    setMissing(false);
    save.mutate();
  }

  return (
    <FormDialog
      icon={UserCogIcon}
      title={t("add")}
      description={t("addHint")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t("fields.search")}>
        {(props) => <Input {...props} type="search" value={search} onChange={(e) => setSearch(e.target.value)} />}
      </FormField>
      <SelectField
        label={t("fields.person")}
        value={userId}
        onChange={setUserId}
        placeholder={t("fields.pick")}
        error={missing ? tv("pickOne") : null}
        options={people.map((s) => ({ value: s.userId, label: s.displayName }))}
      />
      <SelectField label={t("fields.role")} value={role} onChange={(value) => setRole(value as FeeRoleCode)} hint={t(`roleHints.${role}`)} options={FEE_ROLES.map((r) => ({ value: r, label: t(`roleNames.${r}`) }))} />
    </FormDialog>
  );
}
