package com.scheduler.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Entity
@Table(name = "jobs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Job {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "text")
    private String description;

    /** Handler discriminator, e.g. HTTP_CALL, SHELL, LOG. */
    @Column(name = "job_type", nullable = false, length = 64)
    private String jobType;

    /** Arbitrary JSON args passed to the handler. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "json")
    @Builder.Default
    private Map<String, Object> payload = new HashMap<>();

    /** When to run next. Null = run immediately (one-shot). */
    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    /** Optional cron for recurring jobs (later phase). */
    @Column(name = "cron_expression", length = 128)
    private String cronExpression;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32, columnDefinition = "varchar(32)")
    @Builder.Default
    private JobStatus status = JobStatus.PENDING;

    // ---- Retry policy (Phase 2 fields, wired in Phase 1 with safe defaults) ----
    @Column(name = "max_attempts", nullable = false)
    @Builder.Default
    private Integer maxAttempts = 3;

    @Column(name = "attempt_count", nullable = false)
    @Builder.Default
    private Integer attemptCount = 0;

    @Column(name = "retry_delay_sec", nullable = false)
    @Builder.Default
    private Integer retryDelaySec = 10;

    /** Optimistic locking so schedulers/workers can't double-claim a row. */
    @Version
    @Column(nullable = false)
    @Builder.Default
    private Long version = 0L;

    // ---- Worker coordination (Phase 3/4 fields) ----
    @Column(name = "locked_by", length = 128)
    private String lockedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}