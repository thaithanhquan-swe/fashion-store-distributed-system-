package com.fashionstore.backend.dto.response;

public record SiteScheduleResponse(
        String siteId,
        String publication,
        boolean enabled,
        String message) {
}
