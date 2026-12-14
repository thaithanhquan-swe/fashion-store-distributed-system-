package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;

public record SiteSummaryResponse(
        String status,
        int offline,
        int degraded,
        int pending,
        boolean centralNode,
        LocalDateTime lastSyncAt) {
}
