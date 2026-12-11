package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;

// Trạng thái một node trong hệ thống phân tán (Central hoặc một site chi nhánh).
// latencyMs/pending/lastSyncAt/autoSyncEnabled có thể null khi máy hiện tại không đọc được
// số liệu replication (ví dụ backend đang chạy trên máy site).
public record SiteResponse(
        String siteId,
        String name,
        String kind,
        String branchId,
        String host,
        String status,
        Integer latencyMs,
        LocalDateTime lastSyncAt,
        Integer pending,
        Boolean autoSyncEnabled) {
}
