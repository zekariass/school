package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.nemaz.school.fees.application.FeeModels.InstallmentShare;

/** Splits an invoice total over the shares of a payment plan (pure). */
final class Installments {

	private Installments() {
	}

	/** One planned instalment. */
	record Planned(int number, LocalDate dueDate, long amountMinor) {
	}

	/**
	 * Each instalment is the floor of its share of the total; the rounding remainder goes to the last one, so the amounts add up to
	 * the total exactly. Returns an empty list (the invoice then has no instalments and one due date) when a share would be zero,
	 * which only happens for a tiny total.
	 */
	static List<Planned> split(long totalMinor, List<InstallmentShare> shares, LocalDate issueDate) {
		List<Planned> planned = new ArrayList<>();
		long assigned = 0;
		for (int i = 0; i < shares.size(); i++) {
			InstallmentShare share = shares.get(i);
			long amount = Math.multiplyExact(totalMinor, (long) share.shareBps()) / 10_000L;
			if (i == shares.size() - 1) {
				amount = totalMinor - assigned;
			}
			if (amount <= 0) {
				return List.of();
			}
			assigned += amount;
			planned.add(new Planned(i + 1, issueDate.plusDays(share.dueOffsetDays()), amount));
		}
		return planned;
	}

	/** True when the shares are a usable plan: 1 to 12 instalments, 1 to 10,000 bps each, adding up to 10,000, due dates not going back. */
	static boolean valid(List<InstallmentShare> shares) {
		if (shares == null || shares.isEmpty() || shares.size() > 12) {
			return false;
		}
		int sum = 0;
		int previousOffset = 0;
		for (InstallmentShare share : shares) {
			if (share.shareBps() < 1 || share.shareBps() > 10_000 || share.dueOffsetDays() < 0 || share.dueOffsetDays() > 365
					|| share.dueOffsetDays() < previousOffset) {
				return false;
			}
			previousOffset = share.dueOffsetDays();
			sum += share.shareBps();
		}
		return sum == 10_000;
	}

}
