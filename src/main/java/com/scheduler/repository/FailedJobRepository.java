package com.scheduler.repository;

import com.scheduler.entity.FailedJob;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface FailedJobRepository extends JpaRepository<FailedJob, Long> {
    Page<FailedJob> findAllByOrderByFailedAtDesc(Pageable pageable);

    /**
     * DLQ rows are scoped through the owning job's user_id (failed_jobs has
     * no user_id column of its own — the job is the source of truth for
     * ownership), so this is a join rather than a plain finder.
     */
    @Query("""
            SELECT fj FROM FailedJob fj JOIN Job j ON j.id = fj.jobId
             WHERE j.userId = :userId
             ORDER BY fj.failedAt DESC
            """)
    Page<FailedJob> findAllForUser(@Param("userId") Long userId, Pageable pageable);

    @Query("""
            SELECT fj FROM FailedJob fj JOIN Job j ON j.id = fj.jobId
             WHERE fj.id = :id AND j.userId = :userId
            """)
    Optional<FailedJob> findByIdForUser(@Param("id") Long id, @Param("userId") Long userId);
}
