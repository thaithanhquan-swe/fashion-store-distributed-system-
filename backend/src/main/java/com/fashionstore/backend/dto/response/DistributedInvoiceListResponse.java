package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;
import java.util.List;

public record DistributedInvoiceListResponse(
        LocalDateTime queriedAt,
        String methodUsed,
        List<String> offlineSites,
        List<DistributedInvoiceRow> invoices) {
}
