package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;

public record DistributedInvoiceSearchResponse(
        LocalDateTime queriedAt,
        String invoiceId,
        boolean found,
        String foundAt,
        String methodUsed,
        DistributedInvoiceRow invoice,
        String message) {
}
