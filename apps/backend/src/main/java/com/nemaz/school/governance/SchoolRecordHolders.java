package com.nemaz.school.governance;

import java.util.Set;
import java.util.UUID;

/**
 * Which schools hold a school record about a person (current or former staff or student membership, a guardian link the school
 * verified): each of them must approve an erasure of that person (M21a), and a legal hold on any of them holds the request.
 * Every bean is asked and the answers are united; implemented by the modules that own memberships ({@code people},
 * {@code guardians}).
 */
public interface SchoolRecordHolders {

	Set<UUID> schoolsHoldingRecordsOf(UUID userId);

}
