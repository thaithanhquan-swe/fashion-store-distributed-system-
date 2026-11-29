package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;

public record SiteSyncLogResponse(
        String id,
        LocalDateTime at,
        String siteId,
        String mode,
        int records,
        long durationMs,
        String result,
        String message) {
}
