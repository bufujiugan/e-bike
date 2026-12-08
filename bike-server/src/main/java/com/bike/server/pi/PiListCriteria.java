package com.bike.server.pi;

import java.time.LocalDateTime;
import java.util.List;

public record PiListCriteria(LocalDateTime createdFrom, LocalDateTime createdBefore,
        List<String> statuses, List<String> paymentStatuses, LocalDateTime dailyMonthStart,
        LocalDateTime dailyNextMonthStart, Boolean fulfillmentCompleted, Long linkedOrderId, List<Long> completedPiIds) {
    public PiListCriteria(LocalDateTime createdFrom, LocalDateTime createdBefore, List<String> statuses,
            List<String> paymentStatuses, LocalDateTime dailyMonthStart, LocalDateTime dailyNextMonthStart,
            Boolean fulfillmentCompleted, Long linkedOrderId) {
        this(createdFrom, createdBefore, statuses, paymentStatuses, dailyMonthStart, dailyNextMonthStart,
                fulfillmentCompleted, linkedOrderId, null);
    }

    PiListCriteria withCompletedPiIds(List<Long> ids) {
        return new PiListCriteria(createdFrom, createdBefore, statuses, paymentStatuses, dailyMonthStart,
                dailyNextMonthStart, fulfillmentCompleted, linkedOrderId, ids);
    }
}
