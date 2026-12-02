package com.nemaz.school.fees.application;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;

/** Keyset paging over the UUIDv7 id, newest first, for the hand-written SQL of the fee lists (compared in the database). */
final class FeePaging {

	private FeePaging() {
	}

	/** The id a cursor points after; null for the first page. */
	static UUID after(String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return null;
		}
		try {
			return UUID.fromString(Cursors.decode(cursor, 1).getFirst());
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	/** A page from {@code limit + 1} fetched rows. */
	static <T> CursorPage<T> page(List<T> rows, int limit, Function<T, UUID> idOf) {
		return CursorPage.fromOverfetch(rows, limit, (row) -> Cursors.encode(idOf.apply(row).toString()));
	}

}
