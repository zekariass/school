"use client";

import { useQuery } from "@tanstack/react-query";
import { DoorOpenIcon, PencilIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage, fieldErrors } from "@/lib/console/errors";
import { NAME_MAX, ROOM_TYPES, roomRequest, validateCapacity, validateName } from "@/lib/timetable/forms";
import { createRoom, fetchRooms, TIMETABLE_GC_MS, tk, updateRoom, type Room, type RoomType } from "@/lib/timetable/queries";

/** The rooms lessons can be held in. A room is deactivated, never deleted (old lessons keep their room). */
export function RoomsPanel() {
  const t = useTranslations("school.timetable.rooms");
  const { school } = useSchool();
  const rooms = useQuery({ queryKey: tk.rooms(school.id), queryFn: () => fetchRooms(school.id), gcTime: TIMETABLE_GC_MS });
  const [editing, setEditing] = useState<Room | "new" | null>(null);

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-muted-foreground">{t("intro")}</p>
        <Button onClick={() => setEditing("new")}>
          <PlusIcon className="size-4" aria-hidden />
          {t("add")}
        </Button>
      </div>
      {rooms.isPending ? (
        <LoadingRows rows={3} />
      ) : rooms.isError ? (
        <ErrorNotice message={errorMessage(rooms.error, t("loadFailed"))} onRetry={() => void rooms.refetch()} />
      ) : rooms.data.length === 0 ? (
        <EmptyNotice icon={DoorOpenIcon} action={<Button onClick={() => setEditing("new")}>{t("add")}</Button>}>
          {t("empty")}
        </EmptyNotice>
      ) : (
        <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          {rooms.data.map((room) => (
            <li key={room.id} className="flex items-center justify-between gap-3 rounded-2xl border bg-card p-4">
              <div className="min-w-0">
                <p className="truncate font-bold">{room.name}</p>
                <p className="text-sm text-muted-foreground">
                  {t(`types.${room.roomType}`)}
                  {room.capacity ? ` · ${t("seats", { count: room.capacity })}` : ""}
                </p>
                {!room.active ? (
                  <Badge variant="outline" className="mt-1">
                    {t("inactive")}
                  </Badge>
                ) : null}
              </div>
              <Button size="icon-sm" variant="ghost" aria-label={t("edit", { name: room.name })} onClick={() => setEditing(room)}>
                <PencilIcon className="size-4" aria-hidden />
              </Button>
            </li>
          ))}
        </ul>
      )}
      {editing ? <RoomDialog room={editing === "new" ? null : editing} onClose={() => setEditing(null)} /> : null}
    </div>
  );
}

function RoomDialog({ room, onClose }: { room: Room | null; onClose: () => void }) {
  const t = useTranslations("school.timetable.rooms");
  const tv = useTranslations("school.timetable.validation");
  const { school } = useSchool();
  const [name, setName] = useState(room?.name ?? "");
  const [roomType, setRoomType] = useState<RoomType>(room?.roomType ?? "CLASSROOM");
  const [capacity, setCapacity] = useState(room?.capacity ? String(room.capacity) : "");
  const [active, setActive] = useState(room?.active ?? true);
  const [shown, setShown] = useState(false);
  const save = useSubmit({
    mutationFn: async (_: void, key) =>
      room
        ? updateRoom(school.id, room.id, { name: name.trim(), roomType, active, ...(capacity.trim() ? { capacity: Number(capacity) } : {}) })
        : createRoom(school.id, roomRequest({ name, roomType, capacity }), key),
    invalidate: [tk.rooms(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const nameProblem = validateName(name);
  const capacityProblem = validateCapacity(capacity);
  const server = fieldErrors(save.error);
  return (
    <FormDialog
      title={room ? t("editTitle") : t("createTitle")}
      icon={DoorOpenIcon}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={() => {
        setShown(true);
        if (!nameProblem && !capacityProblem) save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("name")} error={shown && nameProblem ? tv(nameProblem) : (server.name ?? null)}>
        {(props) => <Input {...props} value={name} maxLength={NAME_MAX} onChange={(e) => setName(e.target.value)} />}
      </FormField>
      <SelectField label={t("type")} value={roomType} onChange={(v) => setRoomType(v as RoomType)} options={ROOM_TYPES.map((r) => ({ value: r, label: t(`types.${r}`) }))} />
      <FormField label={t("capacity")} error={shown && capacityProblem ? tv(capacityProblem) : (server.capacity ?? null)}>
        {(props) => <Input {...props} type="number" inputMode="numeric" min={1} max={2000} value={capacity} onChange={(e) => setCapacity(e.target.value)} />}
      </FormField>
      {room ? <CheckboxField label={t("active")} checked={active} onChange={setActive} hint={t("activeHint")} /> : null}
    </FormDialog>
  );
}
