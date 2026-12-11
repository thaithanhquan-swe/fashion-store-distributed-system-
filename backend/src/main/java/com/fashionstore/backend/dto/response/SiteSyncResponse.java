package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;

// started = true khi mới yêu cầu Merge Agent chạy (đồng bộ bất đồng bộ),
// started = false khi đã chạy xong các procedure đồng bộ thủ công tại site.
public record SiteSyncResponse(
        int records,
        boolean started,
        boolean alreadyRunning,
        LocalDateTime syncedAt) {
}
