package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;

public record DistributedTransferResponse(
        boolean committed,
        boolean rolledBack,
        String fromBranchId,
        String fromSiteId,
        String toBranchId,
        String toSiteId,
        String productId,
        String productName,
        int quantity,
        int beforeFromQuantity,
        int afterFromQuantity,
        int beforeToQuantity,
        int afterToQuantity,
        long durationMs,
        LocalDateTime executedAt,
        String methodUsed,
        String message) {
}
