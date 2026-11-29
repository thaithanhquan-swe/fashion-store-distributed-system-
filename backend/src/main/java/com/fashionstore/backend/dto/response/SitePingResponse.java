package com.fashionstore.backend.dto.response;

public record SitePingResponse(
        boolean ok,
        Integer latencyMs) {
}
