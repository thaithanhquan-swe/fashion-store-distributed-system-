package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;

public record SiteConflictResponse(
        String id,
        String siteId,
        String siteName,
        String publication,
        String tableName,
        String recordId,
        Integer conflictType,
        String conflictTypeLabel,
        String winnerSummary,
        String loserSummary,
        String reason,
        String originDatasource,
        LocalDateTime occurredAt) {
}
