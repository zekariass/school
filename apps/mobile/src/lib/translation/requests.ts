import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { fromItemView, fromTextView, type TranslatedContent } from './logic';

/**
 * One call per translate endpoint, each answering in the one shape the Translate control shows. The language is a query
 * parameter of a POST (a language code, never text); the answer is handed to the component's state and never cached.
 */

export const fetchTranslationCapabilities = (schoolId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/translation/capabilities', { params: { path: { schoolId } } })));

export const translatePostText = (schoolId: string, postId: string, language: string): Promise<TranslatedContent> =>
  request(async () =>
    fromTextView(
      unwrap(await api.POST('/api/v1/schools/{schoolId}/posts/{postId}/translation', { params: { path: { schoolId, postId }, query: { language } } })),
    ),
  );

export const translateCommentText = (schoolId: string, postId: string, commentId: string, language: string): Promise<TranslatedContent> =>
  request(async () =>
    fromTextView(
      unwrap(
        await api.POST('/api/v1/schools/{schoolId}/posts/{postId}/comments/{commentId}/translation', {
          params: { path: { schoolId, postId, commentId }, query: { language } },
        }),
      ),
    ),
  );

export const translateStoryCaption = (schoolId: string, storyId: string, language: string): Promise<TranslatedContent> =>
  request(async () =>
    fromItemView(
      unwrap(await api.POST('/api/v1/schools/{schoolId}/stories/{storyId}/translation', { params: { path: { schoolId, storyId }, query: { language } } })),
    ),
  );

export const translateMessageText = (conversationId: string, messageId: string, language: string): Promise<TranslatedContent> =>
  request(async () =>
    fromTextView(
      unwrap(
        await api.POST('/api/v1/conversations/{conversationId}/messages/{messageId}/translation', {
          params: { path: { conversationId, messageId }, query: { language } },
        }),
      ),
    ),
  );

export const translateAnnouncementText = (schoolId: string, announcementId: string, language: string): Promise<TranslatedContent> =>
  request(async () =>
    fromItemView(
      unwrap(
        await api.POST('/api/v1/schools/{schoolId}/announcements/{announcementId}/translation', {
          params: { path: { schoolId, announcementId }, query: { language } },
        }),
      ),
    ),
  );

export const translateEventText = (eventId: string, language: string): Promise<TranslatedContent> =>
  request(async () => fromItemView(unwrap(await api.POST('/api/v1/events/{eventId}/translation', { params: { path: { eventId }, query: { language } } }))));

export const translateAssignmentText = (schoolId: string, assignmentId: string, language: string): Promise<TranslatedContent> =>
  request(async () =>
    fromItemView(
      unwrap(
        await api.POST('/api/v1/schools/{schoolId}/assignments/{assignmentId}/translation', {
          params: { path: { schoolId, assignmentId }, query: { language } },
        }),
      ),
    ),
  );
