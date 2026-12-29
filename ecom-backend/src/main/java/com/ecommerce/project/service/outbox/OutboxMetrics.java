package com.ecommerce.project.service.outbox;

import com.ecommerce.project.model.OutboxStatus;
import com.ecommerce.project.repository.OutboxEventRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * How many outbox events are waiting and how many were given up on.
 *
 * <p>A dead event is a refund, an email or a chargeback warning that will not
 * happen unless a person steps in, and until now the only sign of it was one
 * line in the log. Counted when Prometheus asks, so the numbers are never stale.
 */
@Component
public class OutboxMetrics {

    public OutboxMetrics(OutboxEventRepository repository, MeterRegistry meterRegistry) {
        register(repository, meterRegistry, "pending", OutboxStatus.PENDING);
        register(repository, meterRegistry, "dead", OutboxStatus.DEAD);
    }

    private static void register(OutboxEventRepository repository, MeterRegistry meterRegistry,
                                 String label, OutboxStatus status) {
        Gauge.builder("outbox.events", repository, r -> r.countByStatus(status))
                .tag("status", label)
                .description("Outbox events by status")
                .register(meterRegistry);
    }
}
