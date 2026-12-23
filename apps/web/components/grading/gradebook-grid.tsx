"use client";

import { useQueryClient } from "@tanstack/react-query";
import { AlertTriangleIcon, CheckIcon, Loader2Icon, MessageSquareTextIcon, SaveIcon, Undo2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import {
  applyOutcomes,
  buildEntry,
  cellKey,
  cellText,
  inBatches,
  isDirty,
  keepTheirs,
  newer,
  rejectionKey,
  tally,
  keepMine,
  type CellStatus,
  type Draft,
  type GridState,
} from "@/lib/grading/entry";
import { caretAllowsLeave, moveForKey, moveFrom, parsePaste, pasteTargets, type Position } from "@/lib/grading/grid";
import { gk, writeResults } from "@/lib/grading/queries";
import type { Assessment, GradebookAssessment, ResultEntry } from "@/lib/grading/types";
import { resultsByCell, writableColumns } from "@/lib/grading/view";
import type { AcademicPeriod, Subject } from "@/lib/school/queries";
import { cn } from "@/lib/utils";
import { AssessmentDialog } from "./assessment-dialog";
import { StatusBadge } from "./badges";
import { MarkDialog } from "./mark-dialog";
import { useGradebook } from "./use-grading";
import { Notice } from "@/components/ui/notice";

const EMPTY: GridState = { stored: {}, drafts: {}, status: {} };

/**
 * The gradebook: students down, assessments across, one cell per mark. A cell takes a mark (a number), `A` for absent and `E`
 * for excused; the arrows, Enter and Tab move between cells (a pasted column from a spreadsheet fills the cells below);
 * F2 opens the details of a mark (feedback, rubric levels). Nothing is sent until "Save marks": the changes go as bulk
 * writes of up to 200 results, each answered on its own (saved, unchanged, conflict with the other result, refused with the
 * API's reason), and what is not accepted stays in its cell. Which columns can be edited is the API's `canWrite`; nothing here
 * knows a subject limit or a maximum.
 */
export function GradebookGrid({
  schoolId,
  classId,
  subjectId,
  periodId,
  assessments,
  subjects,
  periods,
  canManage,
  onDirtyChange,
}: {
  schoolId: string;
  classId: string;
  subjectId: string;
  periodId: string;
  /** Every assessment of the class (they carry the rubric of each). */
  assessments: readonly Assessment[];
  subjects: readonly Subject[];
  periods: readonly AcademicPeriod[];
  canManage: boolean;
  /** How many marks are typed and not yet saved, so the page can keep the subject and period from changing under them. */
  onDirtyChange?: (count: number) => void;
}) {
  const t = useTranslations("school.grading.grid");
  const queryClient = useQueryClient();
  const book = useGradebook(schoolId, classId, subjectId, periodId);
  const [grid, setGrid] = useState<GridState>(EMPTY);
  const [saving, setSaving] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const [summary, setSummary] = useState<ReturnType<typeof tally> | null>(null);
  const [marking, setMarking] = useState<Position | null>(null);
  const [opened, setOpened] = useState<string | null>(null);
  const inputs = useRef(new Map<string, HTMLElement>());

  const data = book.data;
  const students = useMemo(() => data?.students ?? [], [data]);
  const columns = useMemo(() => data?.assessments ?? [], [data]);
  const fetched = useMemo(() => resultsByCell(data?.results ?? []), [data]);
  const writable = useMemo(() => writableColumns(columns), [columns]);
  const rubricOf = useMemo(() => Object.fromEntries(assessments.map((a) => [a.id, a.rubricId])), [assessments]);

  const base = useCallback((key: string) => newer(grid.stored[key], fetched[key]), [grid.stored, fetched]);
  const dirtyKeys = useMemo(() => Object.keys(grid.drafts).filter((key) => isDirty(grid.drafts[key], newer(grid.stored[key], fetched[key]))), [grid, fetched]);

  useEffect(() => {
    onDirtyChange?.(dirtyKeys.length);
  }, [dirtyKeys.length, onDirtyChange]);
  useEffect(() => {
    if (dirtyKeys.length === 0) return;
    const warn = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [dirtyKeys.length]);

  const setDraft = (key: string, next: Draft | undefined) =>
    setGrid((prev) => {
      const drafts = { ...prev.drafts };
      const status = { ...prev.status };
      if (next) drafts[key] = next;
      else delete drafts[key];
      delete status[key];
      return { ...prev, drafts, status };
    });

  const typed = (column: GradebookAssessment, studentId: string, text: string) => {
    const key = cellKey(column.id, studentId);
    const current = grid.drafts[key];
    const stored = base(key);
    // Typing back what is stored is no change at all (unless a note or levels are waiting in the draft).
    if (!current?.rubricScores && current?.feedback === undefined && text === cellText(stored)) return setDraft(key, undefined);
    setDraft(key, { ...current, text });
  };

  const focusCell = (row: number, col: number) => {
    const el = inputs.current.get(`${row}:${col}`);
    if (el) {
      el.focus();
      if (el instanceof HTMLInputElement) el.select();
    }
  };

  const onKeyDown = (event: React.KeyboardEvent<HTMLElement>, row: number, col: number, rubric: boolean) => {
    if (event.key === "F2" || (event.altKey && event.key === "Enter")) {
      event.preventDefault();
      setMarking({ row, col });
      return;
    }
    if (rubric && (event.key === "Enter" || event.key === " ")) return; // the button opens the picker
    const move = moveForKey(event.key, event.shiftKey);
    if (!move || event.ctrlKey || event.metaKey || event.altKey) return;
    const target = event.currentTarget;
    if (target instanceof HTMLInputElement && (move === "left" || move === "right")) {
      const length = target.value.length;
      if (!caretAllowsLeave(move, { start: target.selectionStart ?? 0, end: target.selectionEnd ?? 0, length })) return;
    }
    const next = moveFrom({ row, col }, move, students.length, writable);
    if (!next) return;
    event.preventDefault();
    focusCell(next.row, next.col);
  };

  const onPaste = (event: React.ClipboardEvent<HTMLElement>, row: number, col: number) => {
    const text = event.clipboardData.getData("text");
    const block = parsePaste(text);
    if (block.length === 1 && block[0]!.length === 1) return; // one value: the input takes it
    event.preventDefault();
    const targets = pasteTargets({ row, col }, block, students.length, writable);
    setGrid((prev) => {
      const drafts = { ...prev.drafts };
      const status = { ...prev.status };
      for (const target of targets) {
        const column = columns[target.col];
        const student = students[target.row];
        if (!column || !student || rubricOf[column.id]) continue; // a rubric mark is chosen in its picker
        const key = cellKey(column.id, student.studentId);
        if (target.text === cellText(newer(prev.stored[key], fetched[key]))) delete drafts[key];
        else drafts[key] = { ...drafts[key], text: target.text };
        delete status[key];
      }
      return { ...prev, drafts, status };
    });
  };

  async function save() {
    setFailure(null);
    setSummary(null);
    // The entries of each assessment, from the drafts that really differ from what is stored.
    const byAssessment = new Map<string, { key: string; entry: ResultEntry }[]>();
    let working = grid;
    for (const key of dirtyKeys) {
      const [assessmentId, studentId] = key.split(":") as [string, string];
      const built = buildEntry(studentId, grid.drafts[key]!, base(key), { rubric: !!rubricOf[assessmentId] });
      if (built === null) {
        working = { ...working, drafts: Object.fromEntries(Object.entries(working.drafts).filter(([k]) => k !== key)) };
        continue;
      }
      if (!built.ok) {
        working = { ...working, status: { ...working.status, [key]: { kind: "invalid", problem: built.problem } } };
        continue;
      }
      const list = byAssessment.get(assessmentId) ?? [];
      list.push({ key, entry: built.entry });
      byAssessment.set(assessmentId, list);
    }
    setGrid(working);
    if (byAssessment.size === 0) {
      setSummary(tally(working.status));
      return;
    }
    setSaving(true);
    try {
      for (const [assessmentId, items] of byAssessment) {
        for (const batch of inBatches(items)) {
          const written = await writeResults(schoolId, classId, assessmentId, batch.map((b) => b.entry));
          working = applyOutcomes(working, assessmentId, written.outcomes);
          setGrid(working);
        }
      }
    } catch (caught) {
      setFailure(errorMessage(caught, t("saveFailed")));
    } finally {
      setSaving(false);
    }
    setSummary(tally(working.status));
    await queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) });
  }

  const discard = () => {
    setGrid(EMPTY);
    setSummary(null);
    setFailure(null);
  };

  if (book.isPending) return <LoadingRows rows={4} />;
  if (book.isError) return <ErrorNotice message={errorMessage(book.error, t("loadFailed"))} onRetry={() => void book.refetch()} />;
  if (columns.length === 0 || students.length === 0)
    return <EmptyNotice>{t(students.length === 0 ? "noStudents" : "noAssessments")}</EmptyNotice>;

  const problems = Object.entries(grid.status).filter(([, s]) => s.kind === "conflict" || s.kind === "rejected" || s.kind === "invalid");
  const nameOf = (id: string) => students.find((s) => s.studentId === id)?.displayName ?? "";
  const titleOf = (id: string) => columns.find((c) => c.id === id)?.title ?? "";
  const markingColumn = marking ? columns[marking.col] : undefined;
  const markingStudent = marking ? students[marking.row] : undefined;

  return (
    <div className="flex flex-col gap-3" data-testid="gradebook">
      <p className="text-sm text-muted-foreground" id="grid-legend">
        {t("legend")}
      </p>

      <div className="overflow-x-auto rounded-lg border">
        <table className="w-full border-collapse text-sm" aria-describedby="grid-legend">
          <caption className="sr-only">{t("caption")}</caption>
          <thead>
            <tr className="border-b bg-muted/40">
              <th scope="col" className="sticky start-0 z-10 min-w-40 bg-muted p-2 text-start font-semibold">
                {t("student")}
              </th>
              {columns.map((column) => (
                <th key={column.id} scope="col" className="min-w-28 p-1.5 text-start align-bottom font-semibold">
                  <button
                    type="button"
                    onClick={() => setOpened(column.id)}
                    data-testid="grid-column"
                    className="flex min-h-11 w-full flex-col items-start gap-1 rounded-md px-2 py-1 text-start hover:bg-accent focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
                  >
                    <span className="line-clamp-2">{column.title}</span>
                    <span className="flex flex-wrap items-center gap-1 text-xs font-normal text-muted-foreground">
                      {column.maxScore !== undefined ? t("outOf", { max: column.maxScore }) : null}
                      <StatusBadge status={column.status} />
                    </span>
                  </button>
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {students.map((student, row) => (
              <tr key={student.studentId} className="border-b last:border-0">
                <th scope="row" className="sticky start-0 z-10 bg-card p-2 text-start font-medium">
                  {student.displayName}
                </th>
                {columns.map((column, col) => {
                  const key = cellKey(column.id, student.studentId);
                  const stored = base(key);
                  const draft = grid.drafts[key];
                  const status = grid.status[key];
                  const rubric = !!rubricOf[column.id];
                  const text = draft ? draft.text : cellText(stored);
                  const label = t("cellLabel", { student: student.displayName, assessment: column.title });
                  const bad = status?.kind === "conflict" || status?.kind === "rejected" || status?.kind === "invalid";
                  return (
                    <td key={column.id} className="p-1.5 align-middle">
                      {writable[col] ? (
                        <div className="group relative flex items-center gap-1">
                          {rubric ? (
                            <button
                              type="button"
                              ref={(el) => {
                                if (el) inputs.current.set(`${row}:${col}`, el);
                                else inputs.current.delete(`${row}:${col}`);
                              }}
                              aria-label={label}
                              onClick={() => setMarking({ row, col })}
                              onKeyDown={(e) => onKeyDown(e, row, col, true)}
                              data-testid="grid-cell"
                              className={cn(cellClass(draft !== undefined && isDirty(draft, stored), bad), "text-start")}
                            >
                              {text === "A" ? t("absentShort") : text === "E" ? t("excusedShort") : text || t("choose")}
                            </button>
                          ) : (
                            <input
                              ref={(el) => {
                                if (el) inputs.current.set(`${row}:${col}`, el);
                                else inputs.current.delete(`${row}:${col}`);
                              }}
                              value={text}
                              inputMode="decimal"
                              autoComplete="off"
                              aria-label={label}
                              aria-invalid={bad || undefined}
                              onChange={(e) => typed(column, student.studentId, e.target.value)}
                              onKeyDown={(e) => onKeyDown(e, row, col, false)}
                              onPaste={(e) => onPaste(e, row, col)}
                              onFocus={(e) => e.currentTarget.select()}
                              data-testid="grid-cell"
                              className={cellClass(draft !== undefined && isDirty(draft, stored), bad)}
                            />
                          )}
                          <button
                            type="button"
                            tabIndex={-1}
                            aria-label={t("details", { student: student.displayName, assessment: column.title })}
                            onClick={() => setMarking({ row, col })}
                            className={cn(
                              "grid size-8 shrink-0 place-items-center rounded-lg text-muted-foreground hover:bg-accent focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none",
                              stored?.feedback || draft?.feedback ? "" : "opacity-0 group-focus-within:opacity-100 group-hover:opacity-100",
                            )}
                          >
                            <MessageSquareTextIcon className="size-4" aria-hidden />
                          </button>
                          <CellMark status={status} />
                        </div>
                      ) : (
                        <span className="block min-h-11 px-2 py-2.5 tabular-nums" data-testid="grid-readonly">
                          {text === "A" ? t("absentShort") : text === "E" ? t("excusedShort") : text || "–"}
                        </span>
                      )}
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="flex flex-wrap items-center gap-3">
        <Button type="button" onClick={() => void save()} disabled={saving || dirtyKeys.length === 0} data-testid="grid-save">
          {saving ? <Loader2Icon className="animate-spin" aria-hidden /> : <SaveIcon aria-hidden />}
          {t("save")}
        </Button>
        <Button type="button" variant="outline" onClick={discard} disabled={saving || (dirtyKeys.length === 0 && problems.length === 0)}>
          <Undo2Icon aria-hidden />
          {t("discard")}
        </Button>
        <p className="text-sm text-muted-foreground" role="status" aria-live="polite" data-testid="grid-count">
          {dirtyKeys.length === 0 ? t("noChanges") : t("changes", { count: dirtyKeys.length })}
        </p>
      </div>

      {failure ? <ErrorNotice message={failure} /> : null}
      {summary ? (
        <Notice tone="neutral" role="status" data-testid="grid-summary">
          {t("summary", { saved: summary.saved, unchanged: summary.unchanged, conflicts: summary.conflicts, rejected: summary.rejected })}
        </Notice>
      ) : null}

      {problems.length > 0 ? (
        <section aria-labelledby="grid-settle-title" className="flex flex-col gap-2" data-testid="grid-settle">
          <h3 id="grid-settle-title" className="text-base font-bold">
            {t("settle.title")}
          </h3>
          <ul className="flex flex-col gap-2">
            {problems.map(([key, status]) => {
              const [assessmentId, studentId] = key.split(":") as [string, string];
              return (
                <li key={key} className="flex flex-col gap-2 rounded-lg border border-destructive/40 bg-destructive/5 p-3" role="alert">
                  <p className="text-sm font-semibold">{t("settle.where", { student: nameOf(studentId), assessment: titleOf(assessmentId) })}</p>
                  <Settle status={status} mine={grid.drafts[key]?.text ?? ""} onKeepTheirs={() => setGrid((g) => keepTheirs(g, key))} onUseMine={() => setGrid((g) => keepMine(g, key))} />
                </li>
              );
            })}
          </ul>
        </section>
      ) : null}

      {marking && markingColumn && markingStudent ? (
        <MarkDialog
          schoolId={schoolId}
          studentName={markingStudent.displayName}
          assessment={markingColumn}
          rubricId={rubricOf[markingColumn.id]}
          base={base(cellKey(markingColumn.id, markingStudent.studentId))}
          draft={grid.drafts[cellKey(markingColumn.id, markingStudent.studentId)]}
          onApply={(next) => {
            setDraft(cellKey(markingColumn.id, markingStudent.studentId), next);
            setMarking(null);
            window.setTimeout(() => focusCell(marking.row, marking.col), 0);
          }}
          onClose={() => setMarking(null)}
        />
      ) : null}
      {opened ? <AssessmentDialog schoolId={schoolId} classId={classId} assessmentId={opened} canManage={canManage} subjects={subjects} periods={periods} onClose={() => setOpened(null)} /> : null}
    </div>
  );
}

const cellClass = (changed: boolean, bad: boolean) =>
  cn(
    "h-11 w-24 min-w-0 rounded-md border bg-background px-2 text-base tabular-nums outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background",
    changed && "border-primary bg-accent/40",
    bad && "border-destructive",
  );

/** A tiny sign beside a cell after a save: words for a screen reader, an icon for the eye. */
function CellMark({ status }: { status: CellStatus | undefined }) {
  const t = useTranslations("school.grading.grid.cell");
  if (!status) return null;
  if (status.kind === "saved" || status.kind === "unchanged")
    return (
      <span className="text-success">
        <CheckIcon className="size-4" aria-hidden />
        <span className="sr-only">{t(status.kind)}</span>
      </span>
    );
  return (
    <span className="text-destructive">
      <AlertTriangleIcon className="size-4" aria-hidden />
      <span className="sr-only">{t(status.kind === "conflict" ? "conflict" : "rejected")}</span>
    </span>
  );
}

/** What went wrong with one cell, in the API's own reason, and what the teacher may do about it. */
function Settle({ status, mine, onKeepTheirs, onUseMine }: { status: CellStatus; mine: string; onKeepTheirs: () => void; onUseMine: () => void }) {
  const t = useTranslations("school.grading.grid");
  if (status.kind === "conflict") {
    const theirs = status.theirs ? (status.theirs.absent ? t("absentShort") : status.theirs.excused ? t("excusedShort") : status.theirs.score === undefined ? t("noMark") : String(status.theirs.score)) : t("noMark");
    return (
      <>
        <p className="text-sm">{t("settle.conflict", { theirs, mine: mine === "" ? t("noMark") : mine })}</p>
        <div className="flex flex-wrap gap-2">
          <Button type="button" variant="outline" size="sm" onClick={onKeepTheirs} data-testid="conflict-keep-theirs">
            {t("settle.keepTheirs")}
          </Button>
          <Button type="button" size="sm" onClick={onUseMine} data-testid="conflict-use-mine">
            {t("settle.useMine")}
          </Button>
        </div>
      </>
    );
  }
  if (status.kind === "rejected") return <p className="text-sm">{t(`rejected.${rejectionKey(status.code)}`)}</p>;
  if (status.kind === "invalid") return <p className="text-sm">{t(`invalid.${status.problem}`)}</p>;
  return null;
}
