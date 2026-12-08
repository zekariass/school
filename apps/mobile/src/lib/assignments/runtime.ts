import type { QueryClient } from '@tanstack/react-query';
import { useMemo, useSyncExternalStore } from 'react';

import { ApiRequestError } from '@/lib/api-error';
import { UPLOAD_MIME_TYPE } from '@/lib/media/image-plan';
import { UploadError, deletePrepared, discardUpload, uploadImage } from '@/lib/media/upload';
import { queryClient } from '@/lib/query/query-client';

import { ASSIGNMENTS_ROOT, attemptsKey } from './keys';
import { HandInOutbox, lineOf, mediaIdsOf, pendingPhotos, type HandInEntry, type SendHooks, type SendOutcome } from './outbox';
import { outcomeOfApi, outcomeOfUpload } from './outcome';
import { createSubmission, submitSubmission, updateSubmission } from './requests';
import type { Submission } from './types';

/**
 * The device wiring of the hand-in outbox: the one memory-only outbox of the app, the transport that uploads the pictures and
 * hands the work in, and what happens to the caches when a hand-in is accepted. Nothing here is persisted: the converted pictures
 * live in the app's cache folder until they are sent (or given up), and `clearAssignmentsMemory()` runs at sign-out and when the
 * session ends.
 */

/** Sorts a failure of the upload or of the hand-in into retry or final. */
function outcomeOfFailure(error: unknown): SendOutcome {
  if (error instanceof UploadError) return outcomeOfUpload(error.reason, error.problem);
  if (error instanceof ApiRequestError) return outcomeOfApi(error);
  return { kind: 'retry' };
}

/** Uploads what is still on the phone, then hands the work in (a new attempt, or the draft started elsewhere). */
async function send(entry: HandInEntry, hooks: SendHooks): Promise<SendOutcome> {
  try {
    const uploaded = { ...entry.uploaded };
    for (const photo of pendingPhotos(entry)) {
      hooks.stage('uploading');
      const mediaId = await uploadImage({
        purpose: 'SUBMISSION',
        context: { type: 'SCHOOL', id: entry.schoolId },
        image: { uri: photo.uri, fileName: photo.fileName, mimeType: UPLOAD_MIME_TYPE, sizeBytes: photo.sizeBytes },
        onStage: (stage) => {
          if (stage === 'scanning') hooks.stage('scanning');
        },
      });
      uploaded[photo.key] = mediaId;
      hooks.uploaded(photo.key, mediaId);
    }
    hooks.stage('sending');
    const mediaIds = mediaIdsOf({ keptMediaIds: entry.keptMediaIds, photos: entry.photos, uploaded });
    const text = entry.text.trim();
    if (entry.draftSubmissionId) {
      if (!entry.patched) {
        await updateSubmission(entry.schoolId, entry.assignmentId, entry.draftSubmissionId, {
          textContent: text,
          mediaIds,
          ...(entry.draftVersion !== undefined ? { expectedVersion: entry.draftVersion } : {}),
        });
        hooks.patched();
      }
      return { kind: 'sent', result: await submitSubmission(entry.schoolId, entry.assignmentId, entry.draftSubmissionId) };
    }
    const result = await createSubmission(entry.schoolId, entry.assignmentId, {
      clientOpId: entry.clientOpId,
      mode: 'SUBMIT',
      ...(entry.studentId ? { studentId: entry.studentId } : {}),
      ...(entry.groupId ? { groupId: entry.groupId } : {}),
      ...(text ? { textContent: text } : {}),
      mediaIds,
    });
    return { kind: 'sent', result };
  } catch (error) {
    return outcomeOfFailure(error);
  }
}

export const handInOutbox = new HandInOutbox({
  transport: { send },
  now: () => Date.now(),
  scheduler: { set: (fn, ms) => setTimeout(fn, ms), clear: (handle) => clearTimeout(handle as ReturnType<typeof setTimeout>) },
  onSent: (entry, result) => {
    // The stored attempt is in the caches at once; every list and page starts again from the server.
    // A group's hand-in has no studentId of its own: the line's student keys it.
    queryClient.setQueryData<Submission[]>(attemptsKey(entry.schoolId, entry.assignmentId, result.studentId ?? entry.studentId ?? ''), (current) => upsertAttempt(current, result));
    void queryClient.invalidateQueries({ queryKey: [ASSIGNMENTS_ROOT] });
  },
  onRelease: (entry, reason) => {
    // A picture that was never handed in is not the school's to keep: the phone's copy goes, and an upload nobody attached too.
    if (reason !== 'edited') for (const photo of entry.photos) deletePrepared(photo.uri);
    if (reason === 'discarded' || reason === 'edited') for (const mediaId of Object.values(entry.uploaded)) void discardUpload(mediaId);
  },
});

/** The attempts of a student with `result` in its place (or added), oldest first. */
export function upsertAttempt(current: Submission[] | undefined, result: Submission): Submission[] {
  if (!current) return [result];
  const found = current.some((attempt) => attempt.id === result.id);
  const next = found ? current.map((attempt) => (attempt.id === result.id ? result : attempt)) : [...current, result];
  return next.sort((a, b) => (a.attemptNumber ?? 0) - (b.attemptNumber ?? 0));
}

/** The outbox entries (every line), re-read when something changes. */
export function useHandInEntries(): readonly HandInEntry[] {
  return useSyncExternalStore(handInOutbox.subscribe, handInOutbox.getSnapshot, handInOutbox.getSnapshot);
}

/** The live hand-in of one assignment for one student (`undefined` for a student's own line), if any. */
export function useHandInEntry(assignmentId: string | undefined, studentId?: string): HandInEntry | undefined {
  const entries = useHandInEntries();
  return useMemo(() => {
    if (!assignmentId) return undefined;
    const line = lineOf(assignmentId, studentId);
    return entries.find((entry) => lineOf(entry.assignmentId, entry.studentId) === line);
  }, [entries, assignmentId, studentId]);
}

/** Sign-out and end of the session: unsent hand-ins and their pictures, every cached page, everything of the assignments goes. */
export function clearAssignmentsMemory(client: QueryClient = queryClient): void {
  handInOutbox.clear();
  client.removeQueries({ queryKey: [ASSIGNMENTS_ROOT] });
}
