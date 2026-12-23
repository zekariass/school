"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { GripVerticalIcon, LockIcon, LockOpenIcon, PlusIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { clashesOfError, unavailableOfError } from "@/lib/timetable/clash";
import { buildGrid, filterEntries, gridWeekdays, isSameSlot, movedRequest, type GridMode } from "@/lib/timetable/grid";
import { hhmm, periodLabel } from "@/lib/timetable/lessons";
import type { Lookups, NameIndex } from "@/lib/timetable/lookups";
import { checkEntry, refreshAfterLessonChange, replaceEntry, setEntryLocked, type BellPeriod, type Clash, type Entry, type UnavailableTeacher, type Version } from "@/lib/timetable/queries";
import { weekdayName } from "@/lib/timetable/week";
import { cn } from "@/lib/utils";
import { ClashNotice } from "./clash-notice";
import { EntryDialog, type EntryPreset } from "./entry-dialog";
import { UnavailableNotice } from "./unavailable-notice";

/** A lesson dropped on a cell; `acknowledge` is set when the person chose to move it although a teacher is marked unavailable there. */
interface MoveTarget {
  entry: Entry;
  weekday: number;
  periodId: string;
  acknowledge?: boolean;
}

/**
 * The grid of one class (or, read-only, one teacher or one room): periods down, weekdays across. In a DRAFT a class's lessons
 * are placed with the "+" of an empty cell, changed by opening them, and moved by dragging (or in the dialog, for keyboards).
 * A move asks the API `entries/check` first and is only written when it says nothing clashes; otherwise the clashes are shown.
 */
export function GridEditor({
  version,
  periods,
  entries,
  lookups,
  names,
  editable,
  lockable = false,
}: {
  version: Version;
  periods: readonly BellPeriod[];
  entries: readonly Entry[];
  lookups: Lookups;
  names: NameIndex;
  editable: boolean;
  /** Offer the lock of a lesson (the generator keeps a locked lesson where it is): only where the generator is switched on. */
  lockable?: boolean;
}) {
  const t = useTranslations("school.timetable.grid");
  const locale = useLocale();
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const [mode, setMode] = useState<GridMode>("class");
  const [pick, setPick] = useState<Record<GridMode, string>>({ class: "", teacher: "", room: "" });
  const [weekend, setWeekend] = useState(false);
  const [dialog, setDialog] = useState<{ entry?: Entry; preset?: EntryPreset } | null>(null);
  const [dragging, setDragging] = useState<string | null>(null);
  const [moveClashes, setMoveClashes] = useState<Clash[]>([]);
  const [moveUnavailable, setMoveUnavailable] = useState<{ target: MoveTarget; unavailable: UnavailableTeacher[] } | null>(null);

  const options: Record<GridMode, { value: string; label: string }[]> = {
    class: lookups.classes.map((c) => ({ value: c.id, label: c.name })),
    teacher: lookups.teachers.map((x) => ({ value: x.id, label: x.name })),
    room: lookups.rooms.filter((r) => r.active).map((r) => ({ value: r.id, label: r.name })),
  };
  const currentId = pick[mode] || options[mode][0]?.value || "";
  const shown = filterEntries(entries, currentId ? { mode, id: currentId } : { mode, id: "none" });
  const weekdays = gridWeekdays(shown, weekend);
  const rows = buildGrid(periods, shown, weekdays);
  const canEdit = editable && mode === "class";

  const move = useMutation({
    mutationFn: async (target: MoveTarget): Promise<{ clashes: Clash[]; unavailable: UnavailableTeacher[] }> => {
      const body = movedRequest(target.entry, target.weekday, target.periodId);
      const check = await checkEntry(school.id, version.id, { ...body, entryId: target.entry.id });
      if (!check.ok) return { clashes: check.clashes, unavailable: [] };
      // A teacher the school marked unavailable is a warning: ask before moving, then send the acknowledgement.
      if (!target.acknowledge && check.unavailable.length > 0) return { clashes: [], unavailable: check.unavailable };
      await replaceEntry(school.id, version.id, target.entry.id, target.acknowledge ? { ...body, acknowledgeUnavailable: true } : body);
      return { clashes: [], unavailable: [] };
    },
    onSuccess: async ({ clashes, unavailable }, target) => {
      setMoveClashes(clashes);
      setMoveUnavailable(unavailable.length > 0 ? { target, unavailable } : null);
      if (clashes.length === 0 && unavailable.length === 0) toast.success(t("moved"));
      await refreshAfterLessonChange(queryClient, school.id, version.id);
    },
    onError: (error, target) => {
      // A race the index caught, or any other refusal: the API's own words.
      setMoveClashes(clashesOfError(error));
      const unavailable = unavailableOfError(error);
      setMoveUnavailable(unavailable.length > 0 ? { target, unavailable } : null);
      if (unavailable.length === 0) toast.error(errorMessage(error, t("moveFailed")));
    },
  });

  const lock = useMutation({
    mutationFn: (target: { entry: Entry; locked: boolean }) => setEntryLocked(school.id, version.id, target.entry.id, target.locked),
    onSuccess: async (_, target) => {
      toast.success(target.locked ? t("locked") : t("unlocked"));
      await refreshAfterLessonChange(queryClient, school.id, version.id);
    },
    onError: (error) => toast.error(errorMessage(error, t("lockFailed"))),
  });

  function drop(weekday: number, periodId: string) {
    const entry = entries.find((e) => e.id === dragging);
    setDragging(null);
    if (!entry || isSameSlot(entry, weekday, periodId)) return;
    setMoveUnavailable(null);
    move.mutate({ entry, weekday, periodId });
  }

  const columnCount = weekdays.length + 1;

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-end gap-4">
        <SelectField
          label={t("view")}
          value={mode}
          onChange={(v) => {
            setMode(v as GridMode);
            setMoveClashes([]);
            setMoveUnavailable(null);
          }}
          options={[
            { value: "class", label: t("modes.class") },
            { value: "teacher", label: t("modes.teacher") },
            { value: "room", label: t("modes.room") },
          ]}
          className="w-48"
        />
        <SelectField
          label={t(`pick.${mode}`)}
          value={currentId}
          onChange={(v) => setPick((p) => ({ ...p, [mode]: v }))}
          options={options[mode]}
          className="w-64 max-w-full"
        />
        <CheckboxField label={t("weekend")} checked={weekend} onChange={setWeekend} />
      </div>
      {editable && mode !== "class" ? <p className="text-sm text-muted-foreground">{t("readOnlyMode")}</p> : null}
      {canEdit ? <p className="text-sm text-muted-foreground">{t("dragHint")}</p> : null}

      {moveClashes.length > 0 ? <ClashNotice clashes={moveClashes} entries={entries} periods={periods} names={names} title={t("moveClash")} /> : null}
      {moveUnavailable ? (
        <UnavailableNotice unavailable={moveUnavailable.unavailable} periods={periods} names={names} title={t("moveUnavailable")}>
          <div className="flex flex-wrap gap-2">
            <Button type="button" size="sm" className="min-h-11" disabled={move.isPending} onClick={() => move.mutate({ ...moveUnavailable.target, acknowledge: true })}>
              {t("moveAnyway")}
            </Button>
            <Button type="button" size="sm" variant="outline" className="min-h-11" onClick={() => setMoveUnavailable(null)}>
              {t("moveCancel")}
            </Button>
          </div>
        </UnavailableNotice>
      ) : null}

      {options[mode].length === 0 ? (
        <p role="status" className="rounded-lg border border-dashed p-6 text-center text-muted-foreground">
          {t(`none.${mode}`)}
        </p>
      ) : (
        <div className="overflow-x-auto rounded-lg border" data-testid="grid">
          <table className="w-full min-w-[40rem] border-collapse text-sm">
            <caption className="sr-only">{t("caption", { name: options[mode].find((o) => o.value === currentId)?.label ?? "" })}</caption>
            <thead>
              <tr className="bg-muted/50">
                <th scope="col" className="w-32 p-2 text-start font-semibold">
                  {t("period")}
                </th>
                {weekdays.map((d) => (
                  <th key={d} scope="col" className="p-2 text-start font-semibold">
                    {weekdayName(d, locale)}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => {
                const label = periodLabel(row.period.labels, locale) ?? t("periodNo", { n: row.period.periodNo });
                const rowHeader = (
                  <th scope="row" className="border-t p-2 text-start align-top font-semibold">
                    <span className="block">{label}</span>
                    <span className="block text-xs font-normal text-muted-foreground tabular-nums" dir="ltr">
                      {hhmm(row.period.startsAt)}–{hhmm(row.period.endsAt)}
                    </span>
                  </th>
                );
                if (!row.lesson) {
                  return (
                    <tr key={row.period.id} className="bg-muted/30">
                      {rowHeader}
                      <td colSpan={columnCount - 1} className="border-t p-2 text-muted-foreground">
                        {t(`kinds.${row.period.kind}`)}
                      </td>
                    </tr>
                  );
                }
                return (
                  <tr key={row.period.id}>
                    {rowHeader}
                    {row.cells.map((cell) => (
                      <td
                        key={cell.weekday}
                        className={cn("min-w-36 border-t border-s p-1.5 align-top", canEdit && dragging && "bg-accent/30")}
                        onDragOver={canEdit && dragging ? (e) => e.preventDefault() : undefined}
                        onDrop={
                          canEdit
                            ? (e) => {
                                e.preventDefault();
                                drop(cell.weekday, cell.periodId);
                              }
                            : undefined
                        }
                      >
                        {cell.entries.map((entry) => (
                          <LessonTile
                            key={entry.id}
                            entry={entry}
                            mode={mode}
                            names={names}
                            canEdit={canEdit}
                            lockable={lockable && editable}
                            lockPending={lock.isPending}
                            onToggleLock={() => lock.mutate({ entry, locked: !entry.locked })}
                            onOpen={() => setDialog({ entry })}
                            onDragStart={() => setDragging(entry.id)}
                            onDragEnd={() => setDragging(null)}
                          />
                        ))}
                        {canEdit && cell.entries.length === 0 ? (
                          <Button
                            variant="ghost"
                            className="h-full w-full border border-dashed text-muted-foreground"
                            aria-label={t("add", { day: weekdayName(cell.weekday, locale), period: label })}
                            onClick={() => setDialog({ preset: { classId: currentId, weekday: cell.weekday, periodId: cell.periodId } })}
                          >
                            <PlusIcon className="size-4" aria-hidden />
                          </Button>
                        ) : null}
                      </td>
                    ))}
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}

      {dialog ? <EntryDialog version={version} periods={periods} entries={entries} lookups={lookups} names={names} entry={dialog.entry} preset={dialog.preset} onClose={() => setDialog(null)} /> : null}
    </div>
  );
}

function LessonTile({
  entry,
  mode,
  names,
  canEdit,
  lockable,
  lockPending,
  onToggleLock,
  onOpen,
  onDragStart,
  onDragEnd,
}: {
  entry: Entry;
  mode: GridMode;
  names: NameIndex;
  canEdit: boolean;
  lockable: boolean;
  lockPending: boolean;
  onToggleLock: () => void;
  onOpen: () => void;
  onDragStart: () => void;
  onDragEnd: () => void;
}) {
  const t = useTranslations("school.timetable.grid");
  const subject = names.subjectName(entry.subjectId) ?? t("unknownSubject");
  const teachers = entry.teachers.map((x) => x.displayName ?? names.teacherName(x.teacherId) ?? "").filter(Boolean).join(", ");
  const room = names.roomName(entry.roomId);
  const detail = [mode !== "class" ? names.className(entry.classId) : null, teachers || null, room ?? null].filter(Boolean).join(" · ");
  const content = (
    <>
      <span className="block font-bold">{subject}</span>
      {detail ? <span className="block text-xs text-muted-foreground">{detail}</span> : null}
    </>
  );
  const lockButton = lockable && canEdit ? (
    <Button
      type="button"
      variant="ghost"
      size="icon"
      className="absolute end-1 top-1 size-9"
      aria-pressed={entry.locked}
      aria-label={t(entry.locked ? "unlock" : "lock", { subject })}
      disabled={lockPending}
      onClick={onToggleLock}
    >
      {entry.locked ? <LockIcon className="size-4" aria-hidden /> : <LockOpenIcon className="size-4 text-muted-foreground" aria-hidden />}
    </Button>
  ) : null;
  const lockMark = entry.locked && !lockButton ? <LockIcon className="mt-0.5 size-3.5 shrink-0 text-muted-foreground" aria-label={t("lockedMark")} role="img" /> : null;
  if (!canEdit) {
    return (
      <div className="flex gap-1 rounded-lg bg-accent/50 p-2 text-start" data-testid="grid-lesson">
        <span className="min-w-0 flex-1">{content}</span>
        {lockMark}
      </div>
    );
  }
  return (
    <div className="relative">
      <button
        type="button"
        draggable
        onDragStart={(e) => {
          e.dataTransfer.setData("text/plain", entry.id);
          e.dataTransfer.effectAllowed = "move";
          onDragStart();
        }}
        onDragEnd={onDragEnd}
        onClick={onOpen}
        aria-label={t("open", { subject, detail })}
        className={cn(
          "relative flex min-h-11 w-full items-start gap-1 rounded-md bg-accent/50 p-2 text-start outline-none hover:bg-accent focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background",
          lockable && "pe-11",
          entry.locked && "ring-2 ring-primary/40",
        )}
        data-testid="grid-lesson"
      >
        <GripVerticalIcon className="mt-0.5 size-4 shrink-0 text-muted-foreground" aria-hidden />
        <span className="min-w-0">{content}</span>
      </button>
      {lockButton}
    </div>
  );
}
