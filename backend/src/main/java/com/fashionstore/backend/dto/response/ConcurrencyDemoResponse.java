package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;

public record ConcurrencyDemoResponse(
        String branchId,
        String productId,
        int holdSeconds,
        Integer holderSessionId,
        Integer blockedSessionId,
        boolean blockingObserved,
        String waitType,
        Integer waitTimeMs,
        String waitResource,
        long blockedDurationMs,
        int stockBefore,
        int stockAfter,
        LocalDateTime executedAt,
        String message) {
}
