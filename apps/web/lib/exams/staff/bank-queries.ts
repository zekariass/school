import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import { isPlatformScope } from "./keys";
import type { ApproveItem, BankQuestionRequest, BankQuestionStatus, BankRequest, BankUpdate, ComposeRequest } from "./types";

/**
 * Question banks (M42): for teachers and exam managers; the API decides who may read, add and approve. A single question
 * comes with its solution. Creating calls carry an `Idempotency-Key` (the same while the same request is retried).
 *
 * The first argument is the bank scope: a school's id, or `PLATFORM_BANK_SCOPE` for the platform-curated banks the platform console
 * writes (`/api/v1/platform/question-banks`, `platform.questionbank.manage`). The same screens serve both; the API decides each call.
 */
export const BANK_PAGE = 20;
export const QUESTION_PAGE = 25;

const api = () => getBrowserApi();
const keyed = (key: string) => ({ "Idempotency-Key": key });

export const fetchBanks = async (scope: string, cursor?: string) =>
  isPlatformScope(scope)
    ? unwrap(await api().GET("/api/v1/platform/question-banks", { params: { query: { cursor, limit: BANK_PAGE } } }))
    : unwrap(await api().GET("/api/v1/schools/{schoolId}/question-banks", { params: { path: { schoolId: scope }, query: { cursor, limit: BANK_PAGE } } }));

export const fetchBank = async (scope: string, bankId: string) =>
  isPlatformScope(scope)
    ? unwrap(await api().GET("/api/v1/platform/question-banks/{bankId}", { params: { path: { bankId } } }))
    : unwrap(await api().GET("/api/v1/schools/{schoolId}/question-banks/{bankId}", { params: { path: { schoolId: scope, bankId } } }));

export const createBank = async (scope: string, body: BankRequest, key: string) =>
  isPlatformScope(scope)
    ? unwrap(await api().POST("/api/v1/platform/question-banks", { headers: keyed(key), body }))
    : unwrap(await api().POST("/api/v1/schools/{schoolId}/question-banks", { params: { path: { schoolId: scope } }, headers: keyed(key), body }));

export const updateBank = async (scope: string, bankId: string, body: BankUpdate) =>
  isPlatformScope(scope)
    ? unwrap(await api().PATCH("/api/v1/platform/question-banks/{bankId}", { params: { path: { bankId } }, body }))
    : unwrap(await api().PATCH("/api/v1/schools/{schoolId}/question-banks/{bankId}", { params: { path: { schoolId: scope, bankId } }, body }));

/** A school's own copy of a platform bank: school scopes only. */
export const copyBank = async (schoolId: string, bankId: string, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/copy", { params: { path: { schoolId, bankId } }, headers: keyed(key), body: {} }),
  );

export const fetchBankQuestions = async (
  scope: string,
  bankId: string,
  filter: { status?: BankQuestionStatus; difficulty?: number },
  cursor?: string,
) =>
  isPlatformScope(scope)
    ? unwrap(await api().GET("/api/v1/platform/question-banks/{bankId}/questions", { params: { path: { bankId }, query: { ...filter, cursor, limit: QUESTION_PAGE } } }))
    : unwrap(
        await api().GET("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions", {
          params: { path: { schoolId: scope, bankId }, query: { ...filter, cursor, limit: QUESTION_PAGE } },
        }),
      );

export const fetchBankQuestion = async (scope: string, bankId: string, questionId: string) =>
  isPlatformScope(scope)
    ? unwrap(await api().GET("/api/v1/platform/question-banks/{bankId}/questions/{questionId}", { params: { path: { bankId, questionId } } }))
    : unwrap(
        await api().GET("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions/{questionId}", { params: { path: { schoolId: scope, bankId, questionId } } }),
      );

export const addBankQuestion = async (scope: string, bankId: string, body: BankQuestionRequest, key: string) =>
  isPlatformScope(scope)
    ? unwrap(await api().POST("/api/v1/platform/question-banks/{bankId}/questions", { params: { path: { bankId } }, headers: keyed(key), body }))
    : unwrap(
        await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions", {
          params: { path: { schoolId: scope, bankId } },
          headers: keyed(key),
          body,
        }),
      );

export const changeBankQuestion = async (scope: string, bankId: string, questionId: string, question: BankQuestionRequest, expectedVersion: number) =>
  isPlatformScope(scope)
    ? unwrap(
        await api().PUT("/api/v1/platform/question-banks/{bankId}/questions/{questionId}", {
          params: { path: { bankId, questionId } },
          body: { question, expectedVersion },
        }),
      )
    : unwrap(
        await api().PUT("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions/{questionId}", {
          params: { path: { schoolId: scope, bankId, questionId } },
          body: { question, expectedVersion },
        }),
      );

export const approveQuestions = async (scope: string, bankId: string, questions: ApproveItem[]) =>
  isPlatformScope(scope)
    ? unwrap(await api().POST("/api/v1/platform/question-banks/{bankId}/questions/approve", { params: { path: { bankId } }, body: { questions } }))
    : unwrap(
        await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions/approve", {
          params: { path: { schoolId: scope, bankId } },
          body: { questions },
        }),
      );

export const retireQuestion = async (scope: string, bankId: string, questionId: string) =>
  isPlatformScope(scope)
    ? unwrap(await api().POST("/api/v1/platform/question-banks/{bankId}/questions/{questionId}/retire", { params: { path: { bankId, questionId } } }))
    : unwrap(
        await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions/{questionId}/retire", {
          params: { path: { schoolId: scope, bankId, questionId } },
        }),
      );

export const importQuestions = async (scope: string, bankId: string, csv: string, key: string) =>
  isPlatformScope(scope)
    ? unwrap(await api().POST("/api/v1/platform/question-banks/{bankId}/import", { params: { path: { bankId } }, headers: keyed(key), body: { csv } }))
    : unwrap(
        await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/import", {
          params: { path: { schoolId: scope, bankId } },
          headers: keyed(key),
          body: { csv },
        }),
      );

/** The active education systems a platform bank may be meant for (the picker of the console). */
export const fetchBankEducationSystems = async () => unwrap(await api().GET("/api/v1/platform/question-banks/education-systems"));

export const composeFromBanks = async (schoolId: string, classId: string, quizId: string, body: ComposeRequest, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/questions/from-bank", {
      params: { path: { schoolId, classId, quizId } },
      headers: keyed(key),
      body,
    }),
  );
