"use client";

import { useQueryClient } from "@tanstack/react-query";
import { ImagesIcon, PencilIcon, PlusIcon, PowerIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ImageUploader } from "@/components/media/image-uploader";
import { MediaImage } from "@/components/media/media-image";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { getBrowserApi } from "@/lib/api-client";
import { ck, createArt, deleteArt, updateArt, type CertificateArt, type CertificateArtKind } from "@/lib/certificates/queries";
import { errorMessage } from "@/lib/console/errors";
import { useArt } from "./use-certificates";

export const ART_KINDS: readonly CertificateArtKind[] = ["BACKGROUND", "EMBLEM", "SIGNATURE"];
const NAME_MAX = 80;

/**
 * The school's picture library for certificates: backgrounds, seals and scanned signatures. Uploads go straight to storage
 * through `<ImageUploader purpose="CERTIFICATE_ART">`, then the picture is registered with its kind and name. Lists show small
 * previews (THUMB). A picture a template uses cannot be deleted (409 `certificate.art_in_use`, shown in the API's words).
 */
export function ArtPanel() {
  const t = useTranslations("school.certificates.art");
  const tKind = useTranslations("school.certificates.art.kind");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const art = useArt();
  const [adding, setAdding] = useState(false);
  const [renaming, setRenaming] = useState<CertificateArt | null>(null);
  const [deleting, setDeleting] = useState<CertificateArt | null>(null);
  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: ck.art(school.id) });
    void queryClient.invalidateQueries({ queryKey: ck.templates(school.id) });
  };

  const toggle = useSubmit({
    mutationFn: (item: CertificateArt) => updateArt(school.id, item.id, { active: !item.active }),
    successMessage: t("switched"),
    errorFallback: t("failed"),
    onSuccess: refresh,
  });
  const remove = useSubmit({
    mutationFn: (item: CertificateArt) => deleteArt(school.id, item.id),
    successMessage: t("deleted"),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: () => {
      setDeleting(null);
      refresh();
    },
  });

  return (
    <section className="flex flex-col gap-4" aria-labelledby="cert-art-title" data-testid="certificate-art">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 id="cert-art-title" className="text-lg font-bold">
            {t("title")}
          </h2>
          <p className="text-muted-foreground">{t("intro")}</p>
        </div>
        <Button onClick={() => setAdding(true)} data-testid="certificate-art-add">
          <PlusIcon aria-hidden />
          {t("add")}
        </Button>
      </div>
      {art.isPending ? (
        <LoadingRows rows={2} />
      ) : art.isError ? (
        <ErrorNotice message={errorMessage(art.error, t("loadFailed"))} onRetry={() => void art.refetch()} />
      ) : art.data.length === 0 ? (
        <EmptyNotice
          icon={ImagesIcon}
          action={
            <Button onClick={() => setAdding(true)}>
              <PlusIcon aria-hidden />
              {t("add")}
            </Button>
          }
        >
          {t("empty")}
        </EmptyNotice>
      ) : (
        <ul className="grid gap-3 sm:grid-cols-2" aria-label={t("title")}>
          {art.data.map((item) => (
            <li key={item.id} className="flex items-center gap-3 rounded-2xl border bg-card p-3" data-testid={`certificate-art-${item.id}`}>
              <span className="grid size-20 shrink-0 place-items-center overflow-hidden rounded-xl border bg-white">
                <MediaImage mediaId={item.mediaId} variant="THUMB" alt="" width={80} height={80} className="size-20 object-contain" />
              </span>
              <div className="min-w-0 flex-1">
                <p className="font-semibold break-words">{item.name}</p>
                <p className="flex flex-wrap items-center gap-1.5 pt-1 text-xs">
                  <Badge variant="secondary">{tKind(item.kind)}</Badge>
                  {item.inUse ? <Badge>{t("inUse")}</Badge> : <Badge variant="outline">{t("unused")}</Badge>}
                  {item.active ? null : <Badge variant="outline">{t("switchedOff")}</Badge>}
                </p>
                <div className="flex flex-wrap gap-1 pt-2">
                  <Button variant="ghost" size="sm" className="min-h-11" onClick={() => setRenaming(item)} aria-label={t("renameFor", { name: item.name })}>
                    <PencilIcon aria-hidden />
                    {t("rename")}
                  </Button>
                  <Button variant="ghost" size="sm" className="min-h-11" disabled={toggle.isPending} onClick={() => toggle.mutate(item)} aria-label={item.active ? t("deactivateFor", { name: item.name }) : t("activateFor", { name: item.name })}>
                    <PowerIcon aria-hidden />
                    {item.active ? t("deactivate") : t("activate")}
                  </Button>
                  <Button variant="ghost" size="sm" className="min-h-11 text-destructive" onClick={() => setDeleting(item)} aria-label={t("deleteFor", { name: item.name })}>
                    <Trash2Icon aria-hidden />
                    {t("delete")}
                  </Button>
                </div>
              </div>
            </li>
          ))}
        </ul>
      )}
      {adding ? <AddArtDialog onClose={() => setAdding(false)} onAdded={refresh} /> : null}
      {renaming ? <RenameArtDialog item={renaming} onClose={() => setRenaming(null)} onDone={refresh} /> : null}
      {deleting ? (
        <ConfirmDialog
          title={t("deleteTitle")}
          description={t("deleteBody", { name: deleting.name })}
          confirmLabel={t("delete")}
          pending={remove.isPending}
          error={remove.isError ? errorMessage(remove.error, t("failed")) : null}
          onConfirm={() => remove.mutate(deleting)}
          onClose={() => {
            remove.reset();
            setDeleting(null);
          }}
        />
      ) : null}
    </section>
  );
}

function AddArtDialog({ onClose, onAdded }: { onClose: () => void; onAdded: () => void }) {
  const t = useTranslations("school.certificates.art");
  const tKind = useTranslations("school.certificates.art.kind");
  const tHint = useTranslations("school.certificates.art.hint");
  const { school } = useSchool();
  const [kind, setKind] = useState<CertificateArtKind>("BACKGROUND");
  const [name, setName] = useState("");
  const [mediaId, setMediaId] = useState<string | null>(null);
  const [problem, setProblem] = useState<"name" | "nameTooLong" | "file" | null>(null);
  const registered = useRef(false);

  const add = useSubmit({
    mutationFn: async (_: void, key) => {
      if (!mediaId) throw new Error("file");
      return createArt(school.id, { kind, name: name.trim(), mediaId }, key);
    },
    successMessage: t("added"),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: () => {
      registered.current = true;
      onAdded();
      onClose();
    },
  });

  /** Closing without adding throws the upload away (best effort: the API lets the uploader delete an unregistered upload). */
  function close() {
    if (mediaId && !registered.current) void getBrowserApi().DELETE("/api/v1/media/{id}", { params: { path: { id: mediaId } } }).catch(() => undefined);
    onClose();
  }

  function submit() {
    const trimmed = name.trim();
    const next = !trimmed ? "name" : [...trimmed].length > NAME_MAX ? "nameTooLong" : !mediaId ? "file" : null;
    setProblem(next);
    if (!next) add.mutate();
  }

  return (
    <FormDialog
      title={t("addTitle")}
      description={t("addIntro")}
      icon={ImagesIcon}
      submitLabel={t("addSubmit")}
      pending={add.isPending}
      error={add.isError && add.error.message !== "file" ? errorMessage(add.error, t("failed")) : null}
      onSubmit={submit}
      onClose={close}
    >
      <SelectField label={t("kindLabel")} value={kind} onChange={(v) => setKind(v as CertificateArtKind)} options={ART_KINDS.map((k) => ({ value: k, label: tKind(k) }))} hint={tHint(kind)} />
      {kind === "SIGNATURE" ? (
        <p role="note" className="rounded-xl bg-warning/15 p-3 text-sm font-medium">
          {t("signatureWarning")}
        </p>
      ) : null}
      <FormField label={t("name")} error={problem === "name" ? t("nameRequired") : problem === "nameTooLong" ? t("nameTooLong", { max: NAME_MAX }) : null}>
        {(props) => <Input {...props} autoComplete="off" maxLength={NAME_MAX + 20} value={name} onChange={(e) => setName(e.target.value)} />}
      </FormField>
      <div className="flex flex-col gap-2">
        <ImageUploader
          purpose="CERTIFICATE_ART"
          context={{ type: "SCHOOL", id: school.id }}
          hasImage={mediaId !== null}
          onUploaded={async (id) => {
            setMediaId(id);
            setProblem(null);
          }}
          labels={{ choose: t("choose"), change: t("change"), remove: t("remove") }}
        />
        {mediaId ? (
          <span className="grid size-28 place-items-center overflow-hidden rounded-xl border bg-white">
            <MediaImage mediaId={mediaId} variant="THUMB" alt="" width={112} height={112} className="size-28 object-contain" />
          </span>
        ) : null}
        {problem === "file" ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {t("needsFile")}
          </p>
        ) : null}
      </div>
    </FormDialog>
  );
}

function RenameArtDialog({ item, onClose, onDone }: { item: CertificateArt; onClose: () => void; onDone: () => void }) {
  const t = useTranslations("school.certificates.art");
  const { school } = useSchool();
  const [name, setName] = useState(item.name);
  const [problem, setProblem] = useState<"required" | "tooLong" | null>(null);
  const rename = useSubmit({
    mutationFn: () => updateArt(school.id, item.id, { name: name.trim() }),
    successMessage: t("renamed"),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: () => {
      onDone();
      onClose();
    },
  });
  return (
    <FormDialog
      title={t("renameTitle")}
      icon={PencilIcon}
      pending={rename.isPending}
      error={rename.isError ? errorMessage(rename.error, t("failed")) : null}
      onSubmit={() => {
        const trimmed = name.trim();
        const next = !trimmed ? "required" : [...trimmed].length > NAME_MAX ? "tooLong" : null;
        setProblem(next);
        if (!next) rename.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("name")} error={problem === "required" ? t("nameRequired") : problem === "tooLong" ? t("nameTooLong", { max: NAME_MAX }) : null}>
        {(props) => <Input {...props} autoComplete="off" maxLength={NAME_MAX + 20} value={name} onChange={(e) => setName(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}
