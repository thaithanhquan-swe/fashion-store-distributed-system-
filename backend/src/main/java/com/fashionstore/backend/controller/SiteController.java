package com.fashionstore.backend.controller;

import com.fashionstore.backend.dto.ApiResponse;
import com.fashionstore.backend.dto.response.SitePingResponse;
import com.fashionstore.backend.dto.response.SiteResponse;
import com.fashionstore.backend.dto.response.SiteSummaryResponse;
import com.fashionstore.backend.dto.response.SiteSyncLogResponse;
import com.fashionstore.backend.dto.response.SiteSyncResponse;
import com.fashionstore.backend.service.SiteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/api/sites", "/sites"})
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Trạng thái site", description = "API giám sát kết nối và đồng bộ giữa Central và các chi nhánh")
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class SiteController {

    SiteService siteService;

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Lấy trạng thái kết nối của Central và các site")
    public ResponseEntity<ApiResponse<List<SiteResponse>>> getSites() {
        List<SiteResponse> result = siteService.getSites();
        return ResponseEntity.ok(ApiResponse.<List<SiteResponse>>builder()
                .message("Lấy trạng thái site thành công")
                .result(result)
                .build());
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Tóm tắt trạng thái đồng bộ cho thanh trên cùng")
    public ResponseEntity<ApiResponse<SiteSummaryResponse>> getSummary(
            @RequestParam(required = false) String branchId) {
        SiteSummaryResponse result = siteService.getSummary(branchId);
        return ResponseEntity.ok(ApiResponse.<SiteSummaryResponse>builder()
                .message("Lấy tóm tắt trạng thái site thành công")
                .result(result)
                .build());
    }

    @GetMapping("/sync-log")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Lấy nhật ký đồng bộ gần đây từ Merge Replication")
    public ResponseEntity<ApiResponse<List<SiteSyncLogResponse>>> getSyncLog(
            @RequestParam(required = false, defaultValue = "30") Integer limit) {
        List<SiteSyncLogResponse> result = siteService.getSyncLog(limit == null ? 30 : limit);
        return ResponseEntity.ok(ApiResponse.<List<SiteSyncLogResponse>>builder()
                .message("Lấy nhật ký đồng bộ thành công")
                .result(result)
                .build());
    }

    @PostMapping("/{siteId}/ping")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Kiểm tra kết nối tới một site qua linked server")
    public ResponseEntity<ApiResponse<SitePingResponse>> pingSite(@PathVariable String siteId) {
        SitePingResponse result = siteService.pingSite(siteId);
        return ResponseEntity.ok(ApiResponse.<SitePingResponse>builder()
                .message(result.ok() ? "Site phản hồi" : "Site không phản hồi")
                .result(result)
                .build());
    }

    @PostMapping("/{siteId}/sync")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Đồng bộ ngay một site (khởi động Merge Agent hoặc chạy procedure thủ công)")
    public ResponseEntity<ApiResponse<SiteSyncResponse>> syncSite(@PathVariable String siteId) {
        SiteSyncResponse result = siteService.syncSite(siteId);
        return ResponseEntity.ok(ApiResponse.<SiteSyncResponse>builder()
                .message("Đã yêu cầu đồng bộ site")
                .result(result)
                .build());
    }
}
