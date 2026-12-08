"use client";

import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { toast } from "sonner";
import { errorMessage } from "@/lib/console/errors";
import { copyBank, fetchBank, fetchBankQuestion, fetchBankQuestions, fetchBanks } from "@/lib/exams/staff/bank-queries";
import { EXAM_SECRET_GC_MS, EXAM_STAFF_GC_MS, exk } from "@/lib/exams/staff/keys";
import { createKeyTracker } from "@/lib/exams/staff/op-key";
import type { Bank, BankQuestionStatus, BankQuestionSummary } from "@/lib/exams/staff/types";
import { nextCursorOf } from "@/lib/feed/pages";

const base = { retry: false, staleTime: 20_000 } as const;

export function useBankList(schoolId: string, enabled = true) {
  const query = useInfiniteQuery({
    queryKey: exk.bankList(schoolId),
    queryFn: ({ pageParam }) => fetchBanks(schoolId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    gcTime: EXAM_STAFF_GC_MS,
    enabled,
    ...base,
  });
  const banks = useMemo<Bank[]>(() => query.data?.pages.flatMap((page) => page.items ?? []) ?? [], [query.data]);
  return { query, banks };
}

export function useBank(schoolId: string, bankId: string) {
  return useQuery({ queryKey: exk.bank(schoolId, bankId), queryFn: () => fetchBank(schoolId, bankId), gcTime: EXAM_STAFF_GC_MS, ...base });
}

/** The questions of a bank without options or solutions. `status` and `difficulty` are the API's filters ("" for all). */
export function useBankQuestions(schoolId: string, bankId: string, status: BankQuestionStatus | "", difficulty: string, enabled = true) {
  const query = useInfiniteQuery({
    queryKey: exk.questions(schoolId, bankId, status, difficulty),
    queryFn: ({ pageParam }) =>
      fetchBankQuestions(schoolId, bankId, { ...(status ? { status } : {}), ...(difficulty ? { difficulty: Number(difficulty) } : {}) }, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    gcTime: EXAM_STAFF_GC_MS,
    enabled,
    ...base,
  });
  const questions = useMemo<BankQuestionSummary[]>(() => query.data?.pages.flatMap((page) => page.items ?? []) ?? [], [query.data]);
  return { query, questions };
}

/** One question with its solution: gone from the cache with the dialog that shows it, and not replaced under the editor. */
export function useBankQuestion(schoolId: string, bankId: string, questionId: string) {
  return useQuery({
    queryKey: exk.question(schoolId, bankId, questionId),
    queryFn: () => fetchBankQuestion(schoolId, bankId, questionId),
    gcTime: EXAM_SECRET_GC_MS,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    ...base,
  });
}

export function useKeyTracker() {
  return useState(() => createKeyTracker())[0];
}

/** A private copy of a platform bank in this school, its questions as drafts. */
export function useCopyBank(schoolId: string, onCopied: (bankId: string) => void) {
  const t = useTranslations("school.questionBanks");
  const queryClient = useQueryClient();
  const keys = useKeyTracker();
  const [error, setError] = useState<string | null>(null);
  const copy = useMutation({
    gcTime: 0,
    mutationFn: (bankId: string) => copyBank(schoolId, bankId, keys.keyFor(bankId)),
    onSuccess: async (bank) => {
      keys.done();
      toast.success(t("copied"));
      await queryClient.invalidateQueries({ queryKey: exk.banks(schoolId) });
      onCopied(bank.id);
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });
  return {
    pending: copy.isPending,
    error,
    run: (bankId: string) => {
      setError(null);
      copy.mutate(bankId);
    },
  };
}
