import { useInfiniteQuery, useQuery } from '@tanstack/react-query';

import { getDataSaver } from '@/lib/data-saver/state';
import { scaledInterval } from '@/lib/data-saver/rules';
import { TUTORING_GC_MS } from '@/lib/tutoring/keys';

import { BOOKING_STALE_MS, bookingKey, bookingsKey, lessonKey, lessonsKey, noticeKey, receiptKey, walletEntriesKey, walletKey } from './keys';
import { fetchBooking, fetchBookings, fetchFamilyNotice, fetchLesson, fetchLessons, fetchReceipt, fetchWallet, fetchWalletEntries } from './requests';
import { HOLD_CHECK_MS, HOLD_REFRESH_MS, holdRemainingMs, nextPage, windowNeedsRefresh } from './rules';
import type { Booking, BookingPage, LessonPage, Scope, WalletPage } from './types';

const MEMORY = { gcTime: TUTORING_GC_MS, networkMode: 'online', retry: false } as const;

/** The family's lessons of one scope (optionally of one learner), a page at a time. */
export const useBookings = (scope: Scope, learnerId: string | undefined) =>
  useInfiniteQuery({
    queryKey: bookingsKey(scope, learnerId ?? ''),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: BookingPage, all) => nextPage(last, all.length),
    queryFn: ({ pageParam }) => fetchBookings(scope, learnerId, pageParam),
    ...MEMORY,
    staleTime: BOOKING_STALE_MS,
    refetchOnWindowFocus: false,
  });

/**
 * One lesson of the family. While it is held (and while a paid lesson's join window is about to open) the page reads it again every 30 seconds (doubled with the data saver) so the
 * countdown and the pay step follow the server; `refetchInterval` is off for every other state.
 */
export const useBooking = (bookingId: string | undefined, enabled = true) =>
  useQuery({
    queryKey: bookingKey(bookingId ?? ''),
    queryFn: () => fetchBooking(bookingId!),
    enabled: enabled && !!bookingId,
    ...MEMORY,
    staleTime: BOOKING_STALE_MS,
    refetchOnWindowFocus: false,
    refetchInterval: (query) => {
      const booking = query.state.data as Booking | undefined;
      // A paid lesson whose join window is about to open (or just did) is read again, so Join and Watch follow the API (M46b).
      if (booking && windowNeedsRefresh(booking, Date.now())) return scaledInterval(HOLD_REFRESH_MS, getDataSaver());
      if (booking?.status !== 'HELD') return false;
      // Once the countdown is at zero the server is asked often, until it says EXPIRED or that the payment arrived.
      return scaledInterval(holdRemainingMs(booking.holdExpiresAt, Date.now()) <= 0 ? HOLD_CHECK_MS : HOLD_REFRESH_MS, getDataSaver());
    },
  });

/** The receipt of a paid lesson: read when its screen opens, kept in memory for the usual three minutes. */
export const useReceipt = (bookingId: string | undefined) => useQuery({ queryKey: receiptKey(bookingId ?? ''), queryFn: () => fetchReceipt(bookingId!), enabled: !!bookingId, ...MEMORY, staleTime: 0, refetchOnWindowFocus: false });

export const useFamilyNotice = (enabled: boolean) => useQuery({ queryKey: noticeKey, queryFn: fetchFamilyNotice, enabled, ...MEMORY, staleTime: 0 });

// --- the tutor -------------------------------------------------------------------------------------------------------------------

export const useLessons = (scope: Scope) =>
  useInfiniteQuery({
    queryKey: lessonsKey(scope),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: LessonPage, all) => nextPage(last, all.length),
    queryFn: ({ pageParam }) => fetchLessons(scope, pageParam),
    ...MEMORY,
    staleTime: BOOKING_STALE_MS,
    refetchOnWindowFocus: false,
  });

export const useLesson = (bookingId: string | undefined, enabled = true) =>
  useQuery({ queryKey: lessonKey(bookingId ?? ''), queryFn: () => fetchLesson(bookingId!), enabled: enabled && !!bookingId, ...MEMORY, staleTime: BOOKING_STALE_MS });

export const useWallet = () => useQuery({ queryKey: walletKey, queryFn: fetchWallet, ...MEMORY, staleTime: 30_000 });

export const useWalletEntries = () =>
  useInfiniteQuery({
    queryKey: walletEntriesKey,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: WalletPage, all) => nextPage(last, all.length),
    queryFn: ({ pageParam }) => fetchWalletEntries(pageParam),
    ...MEMORY,
    staleTime: 30_000,
    refetchOnWindowFocus: false,
  });
