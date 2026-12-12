package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;

public record DistributedInvoiceActionResponse(
        LocalDateTime executedAt,
        String invoiceId,
        String action,
        String targetSite,
        String newStatus,
        String methodUsed,
        String message) {
}
