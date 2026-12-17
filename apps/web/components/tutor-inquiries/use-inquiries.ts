"use client";

import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { hasProblemCode } from "@/lib/console/errors";
import { usePollInterval } from "@/components/messaging/use-messaging";
import {
  blockInquiryPerson,
  closeInquiry,
  fetchInbox,
  fetchInquiry,
  fetchInquiryBlocks,
  fetchInquiryCapabilities,
  fetchInquiryMessages,
  liftInquiryBlock,
  markInquiryRead,
  sendInquiryMessage,
  startInquiry,
} from "@/lib/tutor-inquiries/queries";
import { CAPABILITIES_STALE_MS, INQUIRY_GC_MS, MESSAGES_GC_MS, tik } from "@/lib/tutor-inquiries/keys";
import type { InboxRole, InquiryView, SendRequest, StartRequest } from "@/lib/tutor-inquiries/types";

/**
 * What the caller may do with tutor inquiries. A 404 (a child's account, a country where the directory is off) is the
 * API's way of saying there is nothing here: the answer is not retried and is kept only briefly.
 */
export function useInquiryCapabilities() {
  return useQuery({
    queryKey: tik.capabilities,
    queryFn: fetchInquiryCapabilities,
    gcTime: INQUIRY_GC_MS,
    staleTime: CAPABILITIES_STALE_MS,
    retry: false,
  });
}

/** One side of the inbox, most recent activity first, keyset paged. Memory only, short `gcTime`. */
export function useInquiryInbox(role: InboxRole) {
  const interval = usePollInterval();
  return useInfiniteQuery({
    queryKey: tik.inbox(role),
    queryFn: ({ pageParam }) => fetchInbox(role, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    staleTime: 15_000,
    gcTime: INQUIRY_GC_MS,
    retry: false,
    refetchInterval: interval,
  });
}

/** One inquiry: the summary, what the caller may do now and the safety notice for the top. */
export function useInquiry(inquiryId: string) {
  const interval = usePollInterval();
  return useQuery({
    queryKey: tik.inquiry(inquiryId),
    queryFn: () => fetchInquiry(inquiryId),
    staleTime: 15_000,
    gcTime: INQUIRY_GC_MS,
    retry: false,
    refetchInterval: interval,
  });
}

/** The messages, newest page first (`getNextPageParam` goes to older ones); gone from memory as soon as the screen is left. */
export function useInquiryMessages(inquiryId: string) {
  const interval = usePollInterval();
  return useInfiniteQuery({
    queryKey: tik.messages(inquiryId),
    queryFn: ({ pageParam }) => fetchInquiryMessages(inquiryId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    staleTime: 5_000,
    gcTime: MESSAGES_GC_MS,
    retry: false,
    refetchInterval: interval,
  });
}

/** The blocks the caller made (the other person by role label only). */
export function useInquiryBlocks(enabled: boolean) {
  return useQuery({ queryKey: tik.blocks, queryFn: fetchInquiryBlocks, enabled, staleTime: 15_000, gcTime: INQUIRY_GC_MS, retry: false });
}

/** Starts an inquiry. The request (with the person's words) is forgotten at once (`gcTime: 0`). */
export function useStartInquiry() {
  const queryClient = useQueryClient();
  return useMutation({
    gcTime: 0,
    mutationFn: (request: StartRequest) => startInquiry(request),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: tik.inboxAll });
    },
    // The notice in force changed since it was shown: load the new one, so the box unticks and the person reads it again.
    onError: (error) => {
      if (hasProblemCode(error, "tutor_inquiry.notice_required")) void queryClient.invalidateQueries({ queryKey: tik.capabilities });
    },
  });
}

/** Sends a later message; the answer's message is merged by a refetch of the conversation. */
export function useSendInquiryMessage(inquiryId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    gcTime: 0,
    mutationFn: (request: SendRequest) => sendInquiryMessage(inquiryId, request),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: tik.messages(inquiryId) });
      void queryClient.invalidateQueries({ queryKey: tik.inquiry(inquiryId) });
      void queryClient.invalidateQueries({ queryKey: tik.inboxAll });
    },
  });
}

/** Marks the conversation read for the caller, then refreshes the numbers that show it. */
export function useMarkInquiryRead(inquiryId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    gcTime: 0,
    mutationFn: () => markInquiryRead(inquiryId),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: tik.inquiry(inquiryId) });
      void queryClient.invalidateQueries({ queryKey: tik.inboxAll });
      void queryClient.invalidateQueries({ queryKey: ["messaging", "unread"] });
    },
  });
}

/** Close or block: both answer with what the caller may do now (block answers the block itself, so the inquiry is asked again). */
export function useCloseInquiry(inquiryId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    gcTime: 0,
    mutationFn: () => closeInquiry(inquiryId),
    onSuccess: (view: InquiryView) => {
      queryClient.setQueryData(tik.inquiry(inquiryId), view);
      void queryClient.invalidateQueries({ queryKey: tik.inboxAll });
    },
  });
}

export function useBlockInquiryPerson(inquiryId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    gcTime: 0,
    mutationFn: () => blockInquiryPerson(inquiryId),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: tik.inquiry(inquiryId) });
      void queryClient.invalidateQueries({ queryKey: tik.inboxAll });
      void queryClient.invalidateQueries({ queryKey: tik.blocks });
    },
  });
}

export function useLiftInquiryBlock() {
  const queryClient = useQueryClient();
  return useMutation({
    gcTime: 0,
    mutationFn: (blockId: string) => liftInquiryBlock(blockId),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: tik.blocks });
    },
  });
}
