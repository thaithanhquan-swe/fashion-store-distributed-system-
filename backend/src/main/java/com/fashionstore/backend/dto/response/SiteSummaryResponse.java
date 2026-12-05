package com.fashionstore.backend.dto.response;

public record SiteSummaryResponse(
        String status,
        int offline,
        int degraded,
        int pending,
        boolean centralNode) {
}
