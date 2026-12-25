package com.tomato.live.dispatch;

import java.util.UUID;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="dispatch.enabled",matchIfMissing=true)
class DispatchQueue {
    static final String NAME = "tomato.dispatch.v1";
    private final JdbcTemplate db;
    private final RabbitTemplate broker;
    private final DispatchService dispatch;

    DispatchQueue(JdbcTemplate db, RabbitTemplate broker, DispatchService dispatch) {
        this.db = db;
        this.broker = broker;
        this.dispatch = dispatch;
    }

    @Bean static Queue dispatchOrders() { return new Queue(NAME,true); }

    @Scheduled(fixedDelay=250)
    public void publishDue() {
        // Lease before publishing. A crash, missing message or worker failure leaves a retry.
        var batch = db.queryForList("""
            WITH due AS (
                SELECT order_id FROM dispatch_outbox WHERE due_at <= now()
                ORDER BY due_at LIMIT 100 FOR UPDATE SKIP LOCKED
            )
            UPDATE dispatch_outbox d SET due_at=clock_timestamp()+interval '5 seconds'
            FROM due WHERE d.order_id=due.order_id RETURNING d.order_id
            """, UUID.class);
        for (UUID id : batch) broker.convertAndSend(NAME,id.toString());
    }

    @RabbitListener(queues=NAME, concurrency="3", ackMode="AUTO")
    public void consume(String message) {
        try {
            dispatch.offer(UUID.fromString(message));
        } catch (RuntimeException ex) {
            // Avoid a hot requeue loop. The durable outbox will retry.
            throw new org.springframework.amqp.AmqpRejectAndDontRequeueException("Dispatch failed",ex);
        }
    }
}
