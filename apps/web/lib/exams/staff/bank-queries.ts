import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import type { ApproveItem, BankQuestionRequest, BankQuestionStatus, BankRequest, BankUpdate, ComposeRequest } from "./types";

/**
 * Question banks (M42): for teachers and exam managers; the API decides who may read, add and approve. A single question
 * comes with its solution. Creating calls carry an `Idempotency-Key` (the same while the same request is retried).
 */
export const BANK_PAGE = 20;
export const QUESTION_PAGE = 25;

const api = () => getBrowserApi();
const keyed = (key: string) => ({ "Idempotency-Key": key });

export const fetchBanks = async (schoolId: string, cursor?: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/question-banks", { params: { path: { schoolId }, query: { cursor, limit: BANK_PAGE } } }));

export const fetchBank = async (schoolId: string, bankId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/question-banks/{bankId}", { params: { path: { schoolId, bankId } } }));

export const createBank = async (schoolId: string, body: BankRequest, key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/question-banks", { params: { path: { schoolId } }, headers: keyed(key), body }));

export const updateBank = async (schoolId: string, bankId: string, body: BankUpdate) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/question-banks/{bankId}", { params: { path: { schoolId, bankId } }, body }));

export const copyBank = async (schoolId: string, bankId: string, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/copy", { params: { path: { schoolId, bankId } }, headers: keyed(key), body: {} }),
  );

export const fetchBankQuestions = async (
  schoolId: string,
  bankId: string,
  filter: { status?: BankQuestionStatus; difficulty?: number },
  cursor?: string,
) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions", {
      params: { path: { schoolId, bankId }, query: { ...filter, cursor, limit: QUESTION_PAGE } },
    }),
  );

export const fetchBankQuestion = async (schoolId: string, bankId: string, questionId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions/{questionId}", { params: { path: { schoolId, bankId, questionId } } }),
  );

export const addBankQuestion = async (schoolId: string, bankId: string, body: BankQuestionRequest, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions", { params: { path: { schoolId, bankId } }, headers: keyed(key), body }),
  );

export const changeBankQuestion = async (schoolId: string, bankId: string, questionId: string, question: BankQuestionRequest, expectedVersion: number) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions/{questionId}", {
      params: { path: { schoolId, bankId, questionId } },
      body: { question, expectedVersion },
    }),
  );

export const approveQuestions = async (schoolId: string, bankId: string, questions: ApproveItem[]) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions/approve", { params: { path: { schoolId, bankId } }, body: { questions } }),
  );

export const retireQuestion = async (schoolId: string, bankId: string, questionId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/questions/{questionId}/retire", {
      params: { path: { schoolId, bankId, questionId } },
    }),
  );

export const importQuestions = async (schoolId: string, bankId: string, csv: string, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/question-banks/{bankId}/import", { params: { path: { schoolId, bankId } }, headers: keyed(key), body: { csv } }),
  );

export const composeFromBanks = async (schoolId: string, classId: string, quizId: string, body: ComposeRequest, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/questions/from-bank", {
      params: { path: { schoolId, classId, quizId } },
      headers: keyed(key),
      body,
    }),
  );
