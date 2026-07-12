package com.scheduler.repository;

import com.scheduler.entity.Job;
import com.scheduler.entity.JobStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface JobRepository extends JpaRepository<Job, Long> {

    Page<Job> findByUserId(Long userId, Pageable pageable);

    Optional<Job> findByIdAndUserId(Long id, Long userId);

    /**
     * Poller query: find PENDING jobs whose scheduled_at is due (or null = run now).
     *
     * SKIP LOCKED lets multiple scheduler instances (Phase 3+) run concurrently
     * without stepping on each other — each instance grabs a disjoint slice.
     * In Phase 1 with a single instance it's still cheap and correct.
     *
     * Locking is done via the raw "FOR UPDATE SKIP LOCKED" SQL below, not via
     * @Lock — Hibernate does not allow setting a JPA lock mode on a native
     * query, so no @Lock annotation here (it would throw at runtime).
     */
    @Query(value = """
            SELECT * FROM jobs
             WHERE status = 'PENDING'
               AND (scheduled_at IS NULL OR scheduled_at <= :now)
             ORDER BY COALESCE(scheduled_at, created_at) ASC
             LIMIT :limit
             FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Job> findDueJobsForUpdate(@Param("now") Instant now, @Param("limit") int limit);

    long countByStatus(JobStatus status);
}