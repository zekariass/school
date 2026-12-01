package com.nemaz.school.media.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.media.domain.Media;
import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MediaRepository extends JpaRepository<Media, UUID> {

	/** The row, locked until the transaction ends (state transitions of one media are serialized). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from Media m where m.id = :id")
	Optional<Media> lockById(@Param("id") UUID id);

	@Query("select m from Media m where m.status = com.nemaz.school.media.MediaStatus.PENDING_UPLOAD and m.createdAt < :before order by m.createdAt")
	List<Media> findStalePending(@Param("before") Instant before, Pageable page);

	/** Files whose scan is due: nobody holds the lease (it expired) or the back-off after an error has passed. Oldest first. */
	@Query("""
			select m.id from Media m
			where m.status = com.nemaz.school.media.MediaStatus.SCANNING and (m.scanNextAt is null or m.scanNextAt <= :now)
			order by m.scanStartedAt, m.id""")
	List<UUID> findScanDue(@Param("now") Instant now, Pageable page);

	/** Quarantined files whose object is still stored although the retention period has passed. */
	@Query("""
			select m from Media m
			where m.status = com.nemaz.school.media.MediaStatus.QUARANTINED and m.quarantinedAt is not null
			  and m.quarantinedAt <= :before and m.originalPurgedAt is null
			order by m.quarantinedAt""")
	List<Media> findQuarantinedToPurge(@Param("before") Instant before, Pageable page);

	long countByStatus(com.nemaz.school.media.MediaStatus status);

	/** When the oldest file still waiting for a scan entered it (for the backlog gauge). */
	@Query("select min(m.scanStartedAt) from Media m where m.status = com.nemaz.school.media.MediaStatus.SCANNING")
	Instant oldestScanStart();

}
