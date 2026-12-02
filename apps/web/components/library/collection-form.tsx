"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { FolderIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { MAX_DESCRIPTION, MAX_TITLE } from "@/lib/library/form";
import { createCollection, lk, updateCollection } from "@/lib/library/queries";
import type { CollectionVisibility, LibraryCollection } from "@/lib/library/types";

/** A new collection or the edit of one's own: a title, a description and who may see it (only the owner, or the whole school). */
export function CollectionFormDialog({
  schoolId,
  collection,
  onClose,
  onDone,
}: {
  schoolId: string;
  collection?: LibraryCollection;
  onClose: () => void;
  onDone?: (collection: LibraryCollection) => void;
}) {
  const t = useTranslations("school.library.collectionForm");
  const queryClient = useQueryClient();
  const editing = !!collection;
  const [title, setTitle] = useState(collection?.title ?? "");
  const [description, setDescription] = useState(collection?.description ?? "");
  const [visibility, setVisibility] = useState<CollectionVisibility>(collection?.visibility ?? "PRIVATE");
  const [showProblem, setShowProblem] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const trimmed = title.trim();
  const problem = !trimmed ? "required" : [...trimmed].length > MAX_TITLE ? "tooLong" : [...description.trim()].length > MAX_DESCRIPTION ? "descriptionLong" : null;

  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      const body = { title: trimmed, description: description.trim(), visibility };
      if (collection) return updateCollection(schoolId, collection.id, body);
      const fingerprint = JSON.stringify(body);
      if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
      return createCollection(schoolId, body, key.current.key);
    },
    onSuccess: async (saved) => {
      key.current = null;
      toast.success(t(editing ? "saved" : "created"));
      await queryClient.invalidateQueries({ queryKey: lk.all });
      onDone?.(saved);
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t(editing ? "editTitle" : "newTitle")}
      description={t("help")}
      icon={FolderIcon}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (problem) {
          setShowProblem(true);
          return;
        }
        save.mutate();
      }}
      onClose={onClose}
    >
      <div className="flex flex-col gap-4" data-testid="library-collection-form">
        <FormField label={t("title")} error={showProblem && (problem === "required" || problem === "tooLong") ? t(problem === "required" ? "titleRequired" : "titleTooLong", { max: MAX_TITLE }) : null}>
          {(props) => <Input {...props} value={title} maxLength={MAX_TITLE} onChange={(e) => setTitle(e.target.value)} data-testid="library-collection-title" />}
        </FormField>
        <FormField label={t("description")} error={showProblem && problem === "descriptionLong" ? t("descriptionTooLong", { max: MAX_DESCRIPTION }) : null}>
          {(props) => <Textarea {...props} rows={3} value={description} onChange={(e) => setDescription(e.target.value)} />}
        </FormField>
        <SelectField
          label={t("visibility")}
          value={visibility}
          onChange={(value) => setVisibility(value === "SCHOOL" ? "SCHOOL" : "PRIVATE")}
          options={[
            { value: "PRIVATE", label: t("private") },
            { value: "SCHOOL", label: t("school") },
          ]}
          hint={t("visibilityHint")}
        />
      </div>
    </FormDialog>
  );
}
