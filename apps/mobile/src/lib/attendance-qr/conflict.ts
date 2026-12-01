import { markFromEntry } from '@/lib/attendance/conflicts';
import type { QueuedAttendance, QueuedCheckin } from '@/lib/sync/types';

/**
 * A card scan that clashed with a colleague's mark (the roll holds another status; nothing was overwritten) is settled on the
 * same screen as a clash of the roll: "keep theirs" forgets it, "use mine" sends the mark again as a NEW `ATTENDANCE_MARK`
 * that names the version just seen. The clash entry (student id, the stored mark, what the scan would have written) was read
 * from the API's answer, so this only gives the settled scan the shape `resolveConflict` works on. Null when the scan has no
 * clash to settle.
 */
export function checkinAsAttendance(op: QueuedCheckin): QueuedAttendance | null {
  const conflict = op.conflict;
  if (!conflict || conflict.entries.length === 0) return null;
  const { volatile: _token, payload, ...rest } = op;
  return {
    ...rest,
    type: 'ATTENDANCE_MARK',
    payload: {
      date: payload.date,
      slot: payload.slot,
      ...(payload.subjectId !== undefined ? { subjectId: payload.subjectId } : {}),
      records: conflict.entries.map(markFromEntry),
    },
  };
}
