/**
 * Notifications of the tutor inquiries (TUTOR_INQUIRY_RECEIVED, TUTOR_INQUIRY_REPLY, TUTOR_INQUIRY_CLOSED). The push has generic
 * text (never a message, a name or the subject) and its `data.path` is `/tutor-inquiries/{inquiryId}`. Pure: the path mapper
 * (`lib/notifications/routes.ts`) and the foreground handler use this.
 */

const UUID = '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}';
export const INQUIRY_PATH = new RegExp(`^/tutor-inquiries/(${UUID})$`);

/** The inquiry a path opens, or null. */
export function inquiryIdFromPath(path: unknown): string | null {
  if (typeof path !== 'string') return null;
  return INQUIRY_PATH.exec(path)?.[1] ?? null;
}

export const TUTOR_INQUIRY_NOTIFICATION_TYPES = ['TUTOR_INQUIRY_RECEIVED', 'TUTOR_INQUIRY_REPLY', 'TUTOR_INQUIRY_CLOSED'] as const;
