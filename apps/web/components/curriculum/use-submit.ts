"use client";

import { useMutation, useQueryClient, type QueryKey } from "@tanstack/react-query";
import { useState } from "react";
import { toast } from "sonner";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { ApiRequestError } from "@/lib/api-error";

interface Options<TVars, TData> {
  /** Receives the variables and an `Idempotency-Key` (the same while the same submission is retried). */
  mutationFn: (vars: TVars, idempotencyKey: string) => Promise<TData>;
  /** Query keys (prefixes) to refetch after success. */
  invalidate?: readonly QueryKey[];
  /** A fixed sentence from the catalog (never a text of the answer). */
  successMessage?: string;
  onSuccess?: (data: TData, vars: TVars) => void;
}

/**
 * A curriculum mutation: dropped from memory at once (`gcTime: 0`: a mastery decision is about a child), the failure is
 * shown by the form with the API's own sentence (never toasted), a success toasts only a fixed sentence, and the
 * `Idempotency-Key` stays the same while the same submission is retried and is renewed after a success.
 */
export function useCurriculumSubmit<TVars, TData>(options: Options<TVars, TData>) {
  const queryClient = useQueryClient();
  const [key, setKey] = useState(newIdempotencyKey);
  return useMutation({
    gcTime: 0,
    mutationFn: (vars: TVars) => options.mutationFn(vars, key),
    onSuccess: async (data, vars) => {
      setKey(newIdempotencyKey());
      if (options.successMessage) toast.success(options.successMessage);
      await Promise.all((options.invalidate ?? []).map((queryKey) => queryClient.invalidateQueries({ queryKey })));
      options.onSuccess?.(data, vars);
    },
  });
}

/** The API's problem code of a failed call (e.g. `curriculum.mastery_denied`), or undefined. */
export function problemCodeOf(error: unknown): string | undefined {
  return error instanceof ApiRequestError ? error.problem?.code : undefined;
}
