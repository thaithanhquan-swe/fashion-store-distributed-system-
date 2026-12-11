package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;
import java.util.List;

// Kết quả khi bấm đồng bộ tất cả các site cùng lúc từ Central (hoặc site hiện tại).
public record SiteSyncAllResponse(
        LocalDateTime syncedAt,
        int totalSites,
        int succeededSites,
        int failedSites,
        List<SiteSyncItemResult> results) {

    public record SiteSyncItemResult(
            String siteId,
            String name,
            boolean ok,
            boolean started,
            boolean alreadyRunning,
            int records,
            LocalDateTime syncedAt,
            String message) {
    }
}
