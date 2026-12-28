package com.ecommerce.project.repository;

import com.ecommerce.project.model.ProcessedWebhookEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;

@Repository
public interface ProcessedWebhookEventRepository extends JpaRepository<ProcessedWebhookEvent, Long> {

    /**
     * Claims an event: 1 if this call recorded it, 0 if it was already there.
     *
     * <p>{@code ON CONFLICT DO NOTHING} rather than an insert that throws. A
     * constraint violation marks the surrounding transaction rollback-only, so
     * catching it does not help: the commit fails and Stripe gets a 500 for a
     * harmless duplicate. A concurrent duplicate waits here for the first
     * delivery to commit, and takes over if that one rolls back.
     */
    @Modifying
    @Query(value = """
            INSERT INTO processed_webhook_events (event_id, event_type, payload, processed_at)
            VALUES (:eventId, :eventType, :payload, :processedAt)
            ON CONFLICT (event_id) DO NOTHING
            """, nativeQuery = true)
    int claim(@Param("eventId") String eventId, @Param("eventType") String eventType,
              @Param("payload") String payload, @Param("processedAt") Instant processedAt);
}
