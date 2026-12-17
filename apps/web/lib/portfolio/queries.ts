import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";

type S = components["schemas"];

export type PortfolioItem = S["PortfolioItemView"];
export type PortfolioStatus = PortfolioItem["status"];
export type PortfolioVisibility = PortfolioItem["visibility"];
export type PortfolioItemType = PortfolioItem["itemType"];
export type PortfolioMedia = S["PortfolioMediaView"];
export type PortfolioItemCapabilities = S["PortfolioItemCapabilities"];
export type PortfolioCapabilities = S["PortfolioCapabilities"];
export type PortfolioHistoryEntry = S["PortfolioHistoryEntry"];
export type PortfolioComment = S["PortfolioCommentView"];
export type PortfolioItemCreate = S["PortfolioItemRequest"];
export type PortfolioItemUpdate = S["PortfolioItemUpdateRequest"];
export type PortfolioQuickCapture = S["PortfolioQuickCaptureRequest"];
export type PortfolioReview = S["PortfolioReviewRequest"];
export type PortfolioStoryShare = S["PortfolioStoryShareView"];
export type PortfolioDecision = PortfolioReview["decision"];
export type PortfolioFeatureScope = NonNullable<PortfolioItem["featuredScope"]>;
export type PortfolioCollection = S["PortfolioCollectionView"];
export type PortfolioCollectionType = PortfolioCollection["collectionType"];
export type PortfolioCollectionCreate = S["PortfolioCollectionRequest"];
export type PortfolioCollectionUpdate = S["PortfolioCollectionUpdateRequest"];
export type PortfolioFeedback = S["PortfolioFeedbackView"];
export type PortfolioFeedbackBody = S["PortfolioFeedbackRequest"];

/** Page size of the lists ("Load more"). */
export const PORTFOLIO_PAGE = 12;
const COMMENT_PAGE = 20;
const FEEDBACK_PAGE = 20;

/**
 * Portfolio data is a child's own work: it lives in TanStack memory only, and only briefly after the screen that
 * used it is gone (three minutes), never in storage, a URL, a title or a log.
 */
export const PORTFOLIO_GC_MS = 3 * 60_000;

const api = () => getBrowserApi();

/** Query keys. They hold titles, notes and comments in memory only and never appear in a URL. */
export const pfk = {
  all: ["portfolio"] as const,
  capabilities: (schoolId: string) => ["portfolio", schoolId, "capabilities"] as const,
  mine: (schoolId: string, status: string) => ["portfolio", schoolId, "mine", status] as const,
  queue: (schoolId: string, classId: string) => ["portfolio", schoolId, "queue", classId] as const,
  classGallery: (schoolId: string, classId: string) => ["portfolio", schoolId, "gallery", "class", classId] as const,
  schoolGallery: (schoolId: string) => ["portfolio", schoolId, "gallery", "school"] as const,
  family: (studentId: string | null) => ["portfolio", "family", studentId ?? "all"] as const,
  item: (schoolId: string, itemId: string) => ["portfolio", schoolId, "item", itemId] as const,
  history: (schoolId: string, itemId: string) => ["portfolio", schoolId, "item", itemId, "history"] as const,
  comments: (schoolId: string, itemId: string) => ["portfolio", schoolId, "item", itemId, "comments"] as const,
  myClasses: ["portfolio", "my-classes"] as const,
  classShowcase: (schoolId: string, classId: string) => ["portfolio", schoolId, "showcase", "class", classId] as const,
  schoolShowcase: (schoolId: string) => ["portfolio", schoolId, "showcase", "school"] as const,
  /** The student's own work, as offered in the collection builder. */
  pickItems: (schoolId: string, studentId: string) => ["portfolio", schoolId, "pick", studentId] as const,
  collections: (schoolId: string, studentId: string) => ["portfolio", schoolId, "collections", studentId] as const,
  collectionQueue: (schoolId: string, classId: string) => ["portfolio", schoolId, "collection-queue", classId] as const,
  collection: (schoolId: string, collectionId: string) => ["portfolio", schoolId, "collection", collectionId] as const,
  collectionHistory: (schoolId: string, collectionId: string) => ["portfolio", schoolId, "collection", collectionId, "history"] as const,
  feedback: (schoolId: string, itemId: string) => ["portfolio", schoolId, "item", itemId, "feedback"] as const,
  /** The rubrics the teacher may use in feedback (the school's own texts, no child data). */
  rubrics: (schoolId: string) => ["portfolio", schoolId, "rubrics"] as const,
};

export const fetchCapabilities = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/portfolio/capabilities", { params: { path: { schoolId } } }));

export const fetchMyClasses = async () => unwrap(await api().GET("/api/v1/me/classes", { params: { query: {} } }));

export const fetchMine = async (schoolId: string, status?: PortfolioStatus, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/portfolio/mine", {
      params: { path: { schoolId }, query: { status, cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

export const fetchQueue = async (schoolId: string, classId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/portfolio/review-queue", {
      params: { path: { schoolId, classId }, query: { cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

export const fetchClassGallery = async (schoolId: string, classId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/portfolio/gallery", {
      params: { path: { schoolId, classId }, query: { cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

export const fetchSchoolGallery = async (schoolId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/portfolio/gallery", {
      params: { path: { schoolId }, query: { cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

export const fetchFamilyPortfolio = async (studentId: string | null, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/me/portfolio", {
      params: { query: { studentId: studentId ?? undefined, cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

export const fetchItem = async (schoolId: string, itemId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/portfolio/items/{itemId}", { params: { path: { schoolId, itemId } } }));

export const fetchHistory = async (schoolId: string, itemId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/history", { params: { path: { schoolId, itemId } } }));

export const fetchComments = async (schoolId: string, itemId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/comments", {
      params: { path: { schoolId, itemId }, query: { cursor, limit: COMMENT_PAGE } },
    }),
  );

// --- writes ------------------------------------------------------------------------------------

/** Creates carry an `Idempotency-Key` (the key stays the same while the same submission is retried). */
export const createItem = async (schoolId: string, body: PortfolioItemCreate, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/items", {
      params: { path: { schoolId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const quickCapture = async (schoolId: string, classId: string, body: PortfolioQuickCapture, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/portfolio/quick-capture", {
      params: { path: { schoolId, classId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updateItem = async (schoolId: string, itemId: string, body: PortfolioItemUpdate) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/portfolio/items/{itemId}", { params: { path: { schoolId, itemId } }, body }));

export const submitItem = async (schoolId: string, itemId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/submit", { params: { path: { schoolId, itemId } } }));

export const deleteItem = async (schoolId: string, itemId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/portfolio/items/{itemId}", { params: { path: { schoolId, itemId } } }));

export const reviewItem = async (schoolId: string, itemId: string, body: PortfolioReview) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/review", { params: { path: { schoolId, itemId } }, body }));

export const archiveItem = async (schoolId: string, itemId: string, note?: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/archive", {
      params: { path: { schoolId, itemId } },
      body: { note },
    }),
  );

export const unarchiveItem = async (schoolId: string, itemId: string, note?: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/unarchive", {
      params: { path: { schoolId, itemId } },
      body: { note },
    }),
  );

/**
 * Shares an approved item to the class story (U-26). `confirm` is the sharer's statement that nobody without media consent appears,
 * sent only when the API asked for it; the same share keeps its `Idempotency-Key` while it is retried.
 */
export const shareItemToStory = async (schoolId: string, itemId: string, confirm: boolean, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/share-to-story", {
      params: { path: { schoolId, itemId } },
      headers: { "Idempotency-Key": key },
      body: { confirmNoUnconsentedStudents: confirm || undefined },
    }),
  );

/** `scope` is left out for an ordinary (class) feature; the school's reviewers send SCHOOL, or CLASS to lower a school feature. */
export const setFeatured = async (schoolId: string, itemId: string, featured: boolean, scope?: PortfolioFeatureScope) =>
  unwrap(
    featured
      ? await api().PUT("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/featured", {
          params: { path: { schoolId, itemId }, query: { scope } },
        })
      : await api().DELETE("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/featured", { params: { path: { schoolId, itemId } } }),
  );

export const createComment = async (schoolId: string, itemId: string, body: string, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/comments", {
      params: { path: { schoolId, itemId } },
      headers: { "Idempotency-Key": key },
      body: { body },
    }),
  );

export const hideComment = async (schoolId: string, itemId: string, commentId: string, reason: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/comments/{commentId}/hide", {
      params: { path: { schoolId, itemId, commentId } },
      body: { reason },
    }),
  );

export const deleteComment = async (schoolId: string, itemId: string, commentId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/comments/{commentId}", {
      params: { path: { schoolId, itemId, commentId } },
    }),
  );

// --- showcases (M20) ---------------------------------------------------------------------------

export const fetchClassShowcase = async (schoolId: string, classId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/portfolio/featured", {
      params: { path: { schoolId, classId }, query: { cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

export const fetchSchoolShowcase = async (schoolId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/portfolio/featured", {
      params: { path: { schoolId }, query: { cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

// --- collections (M20) -------------------------------------------------------------------------

export const fetchStudentItems = async (schoolId: string, studentId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/students/{studentId}/portfolio", {
      params: { path: { schoolId, studentId }, query: { cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

export const fetchStudentCollections = async (schoolId: string, studentId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/students/{studentId}/portfolio/collections", {
      params: { path: { schoolId, studentId }, query: { cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

export const fetchCollectionQueue = async (schoolId: string, classId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/portfolio/collections/review-queue", {
      params: { path: { schoolId, classId }, query: { cursor, limit: PORTFOLIO_PAGE } },
    }),
  );

export const fetchCollection = async (schoolId: string, collectionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/portfolio/collections/{collectionId}", { params: { path: { schoolId, collectionId } } }));

export const fetchCollectionHistory = async (schoolId: string, collectionId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/portfolio/collections/{collectionId}/history", {
      params: { path: { schoolId, collectionId } },
    }),
  );

export const createCollection = async (schoolId: string, body: PortfolioCollectionCreate, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/collections", {
      params: { path: { schoolId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updateCollection = async (schoolId: string, collectionId: string, body: PortfolioCollectionUpdate) =>
  unwrap(
    await api().PATCH("/api/v1/schools/{schoolId}/portfolio/collections/{collectionId}", {
      params: { path: { schoolId, collectionId } },
      body,
    }),
  );

export const submitCollection = async (schoolId: string, collectionId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/collections/{collectionId}/submit", {
      params: { path: { schoolId, collectionId } },
    }),
  );

export const reopenCollection = async (schoolId: string, collectionId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/collections/{collectionId}/reopen", {
      params: { path: { schoolId, collectionId } },
    }),
  );

export const reviewCollection = async (schoolId: string, collectionId: string, body: PortfolioReview) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/collections/{collectionId}/review", {
      params: { path: { schoolId, collectionId } },
      body,
    }),
  );

export const archiveCollection = async (schoolId: string, collectionId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/collections/{collectionId}/archive", {
      params: { path: { schoolId, collectionId } },
      body: {},
    }),
  );

export const unarchiveCollection = async (schoolId: string, collectionId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/collections/{collectionId}/unarchive", {
      params: { path: { schoolId, collectionId } },
      body: {},
    }),
  );

export const deleteCollection = async (schoolId: string, collectionId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/portfolio/collections/{collectionId}", {
      params: { path: { schoolId, collectionId } },
    }),
  );

// --- formal feedback (M20) ---------------------------------------------------------------------

export const fetchFeedback = async (schoolId: string, itemId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/feedback", {
      params: { path: { schoolId, itemId }, query: { cursor, limit: FEEDBACK_PAGE } },
    }),
  );

export const fetchRubricChoices = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/grading/rubrics", { params: { path: { schoolId } } }));

export const createFeedback = async (schoolId: string, itemId: string, body: PortfolioFeedbackBody, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/feedback", {
      params: { path: { schoolId, itemId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updateFeedback = async (schoolId: string, itemId: string, feedbackId: string, body: PortfolioFeedbackBody) =>
  unwrap(
    await api().PATCH("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/feedback/{feedbackId}", {
      params: { path: { schoolId, itemId, feedbackId } },
      body,
    }),
  );

export const retractFeedback = async (schoolId: string, itemId: string, feedbackId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/portfolio/items/{itemId}/feedback/{feedbackId}", {
      params: { path: { schoolId, itemId, feedbackId } },
    }),
  );
