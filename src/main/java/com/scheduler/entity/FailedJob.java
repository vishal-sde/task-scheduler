package com.scheduler.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Dead-Letter Queue row. A job ends up here once max_attempts is exhausted.
 * Kept as a separate table (not a status flag) so operators can inspect,
 * retry, or purge failed jobs independently of the live jobs table.
 */
@Entity
@Table(name = "failed_jobs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FailedJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false)
    private Long jobId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "json")
    @Builder.Default
    private Map<String, Object> payload = new HashMap<>();

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "total_attempts", nullable = false)
    private Integer totalAttempts;

    @CreationTimestamp
    @Column(name = "failed_at", nullable = false, updatable = false)
    private Instant failedAt;
}
