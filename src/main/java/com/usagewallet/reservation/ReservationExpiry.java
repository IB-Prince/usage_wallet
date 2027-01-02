package com.usagewallet.reservation;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Safe to run in several app instances at once, because only one of them can close a given reservation. */
@Component
class ReservationExpiry {

    // ponytail: at most 1000 per run, loop until empty if more expire per second
    private static final Limit BATCH = Limit.of(1000);
    private static final Logger log = LoggerFactory.getLogger(ReservationExpiry.class);

    private final ReservationRepository reservations;
    private final ReservationService service;

    ReservationExpiry(ReservationRepository reservations, ReservationService service) {
        this.reservations = reservations;
        this.service = service;
    }

    /**
     * One transaction per reservation, so a failure affects only that one and is retried on the next run.
     * An overdue hold blocks its credits until the job runs. An empty run is one small index lookup.
     */
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.SECONDS)
    void expireOverdue() {
        int expired = 0;
        for (UUID id : reservations.findOverdue(BATCH)) {
            try {
                if (service.expire(id)) {
                    expired++;
                }
            } catch (RuntimeException e) {
                log.error("Could not expire reservation {}", id, e);
            }
        }
        if (expired > 0) {
            log.info("Expired {} reservations", expired);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class Scheduling {
    }
}
