"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { PencilIcon, TagsIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { LocalizedInputs } from "@/components/school/localized-fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogIcon, DialogTitle } from "@/components/ui/dialog";
import { errorMessage } from "@/lib/console/errors";
import { createCategory, deleteCategory, lk, renameCategory } from "@/lib/library/queries";
import type { LibraryCategory } from "@/lib/library/types";
import { categoryOptions } from "@/lib/library/view";
import { useCategories } from "./use-library";

const NAME_MAX = 120;

/** The names kept for a category: only the languages that have text (the API wants at least one). */
function cleanNames(names: Readonly<Record<string, string>>): Record<string, string> {
  return Object.fromEntries(Object.entries(names).map(([k, v]) => [k, v.trim()] as const).filter(([, v]) => v));
}

/**
 * The school's categories (library managers): add, rename and delete. A category has a name in each of the school's languages
 * (one is enough) and may sit under another; deleting one that resources or sub-categories use is refused by the API with its
 * own sentence.
 */
export function CategoriesDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("school.library.categories");
  const tc = useTranslations("common");
  const tCancel = useTranslations("console");
  const locale = useLocale();
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const categories = useCategories(school.id);
  const [editing, setEditing] = useState<LibraryCategory | "new" | null>(null);
  const [names, setNames] = useState<Record<string, string>>({});
  const [parentId, setParentId] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [showProblem, setShowProblem] = useState(false);
  const languages = school.country.languageCodes;

  const finish = async (kind: "saved" | "deleted") => {
    toast.success(t(kind));
    await queryClient.invalidateQueries({ queryKey: lk.categories(school.id) });
    setEditing(null);
  };
  const save = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const clean = cleanNames(names);
      return editing === "new" ? createCategory(school.id, clean, parentId || undefined) : renameCategory(school.id, (editing as LibraryCategory).id, clean);
    },
    onSuccess: () => finish("saved"),
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });
  const remove = useMutation({
    gcTime: 0,
    mutationFn: (id: string) => deleteCategory(school.id, id),
    onSuccess: () => finish("deleted"),
    onError: (caught) => setError(errorMessage(caught, t("deleteFailed"))),
  });

  const options = categoryOptions(categories.data, locale);
  const startEdit = (target: LibraryCategory | "new") => {
    setError(null);
    setShowProblem(false);
    setNames(target === "new" ? {} : { ...target.name });
    setParentId("");
    setEditing(target);
  };

  return (
    <Dialog open onOpenChange={(open) => !open && !save.isPending && onClose()}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-xl">
        <div className="mb-1 flex items-start gap-3">
          <DialogIcon icon={TagsIcon} />
          <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
            <DialogTitle>{t("title")}</DialogTitle>
            <DialogDescription>{t("help")}</DialogDescription>
          </DialogHeader>
        </div>
        <div className="flex flex-col gap-4" data-testid="library-categories">
          {categories.isPending ? (
            <LoadingRows rows={3} />
          ) : categories.isError ? (
            <ErrorNotice message={errorMessage(categories.error, t("loadFailed"))} onRetry={() => void categories.refetch()} />
          ) : options.length === 0 ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("none")}
            </p>
          ) : (
            <ul className="flex flex-col gap-1.5">
              {options.map((option) => {
                const category = categories.data!.find((c) => c.id === option.id)!;
                return (
                  <li key={option.id} className="flex items-center gap-2 rounded-xl border p-2 ps-3" style={{ marginInlineStart: option.depth * 16 }} data-testid="library-category-row">
                    <span className="min-w-0 flex-1 truncate text-sm font-medium">{option.label}</span>
                    <Button type="button" variant="ghost" size="icon-sm" aria-label={t("rename", { name: option.label })} onClick={() => startEdit(category)}>
                      <PencilIcon aria-hidden />
                    </Button>
                    <Button type="button" variant="ghost" size="icon-sm" aria-label={t("delete", { name: option.label })} disabled={remove.isPending} onClick={() => { setError(null); remove.mutate(category.id); }}>
                      <Trash2Icon aria-hidden />
                    </Button>
                  </li>
                );
              })}
            </ul>
          )}

          {editing ? (
            <form
              noValidate
              className="flex flex-col gap-3 rounded-2xl border border-dashed p-3"
              onSubmit={(event) => {
                event.preventDefault();
                setError(null);
                if (Object.keys(cleanNames(names)).length === 0) {
                  setShowProblem(true);
                  return;
                }
                save.mutate();
              }}
            >
              <p className="text-sm font-semibold">{editing === "new" ? t("newTitle") : t("renameTitle")}</p>
              <LocalizedInputs languages={languages} values={names} onChange={setNames} label={(language) => t("name", { language })} maxLength={NAME_MAX} error={showProblem ? t("nameRequired") : null} />
              {editing === "new" ? (
                <SelectField label={t("parent")} value={parentId} onChange={setParentId} options={options.map((o) => ({ value: o.id, label: `${"– ".repeat(o.depth)}${o.label}` }))} noneLabel={t("noParent")} />
              ) : null}
              <div className="flex flex-wrap gap-2">
                <Button type="submit" disabled={save.isPending}>
                  {t("save")}
                </Button>
                <Button type="button" variant="outline" onClick={() => setEditing(null)} disabled={save.isPending}>
                  {tCancel("cancel")}
                </Button>
              </div>
            </form>
          ) : (
            <div>
              <Button type="button" variant="outline" onClick={() => startEdit("new")} data-testid="library-category-new">
                {t("new")}
              </Button>
            </div>
          )}
          {error ? (
            <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
              {error}
            </p>
          ) : null}
        </div>
        <div className="flex justify-end">
          <Button type="button" variant="outline" onClick={onClose}>
            {tc("close")}
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  );
}
