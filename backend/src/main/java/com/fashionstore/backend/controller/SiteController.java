package com.fashionstore.backend.controller;

import com.fashionstore.backend.dto.ApiResponse;
import com.fashionstore.backend.dto.request.ConcurrencyDemoRequest;
import com.fashionstore.backend.dto.request.DistributedInvoiceStatusRequest;
import com.fashionstore.backend.dto.request.DistributedTransferRequest;
import com.fashionstore.backend.dto.response.ConcurrencyDemoResponse;
import com.fashionstore.backend.dto.response.DistributedInvoiceActionResponse;
import com.fashionstore.backend.dto.response.DistributedInvoiceListResponse;
import com.fashionstore.backend.dto.response.DistributedInvoiceSearchResponse;
import com.fashionstore.backend.dto.response.DistributedTransferResponse;
import com.fashionstore.backend.dto.response.FragmentationCheckResponse;
import com.fashionstore.backend.dto.response.SiteConflictResponse;
import com.fashionstore.backend.dto.response.SitePingResponse;
import com.fashionstore.backend.dto.response.SiteResponse;
import com.fashionstore.backend.dto.response.SiteScheduleResponse;
import com.fashionstore.backend.dto.response.SiteSummaryResponse;
import com.fashionstore.backend.dto.response.SiteSyncAllResponse;
import com.fashionstore.backend.dto.response.SiteSyncLogResponse;
import com.fashionstore.backend.dto.response.SiteSyncResponse;
import com.fashionstore.backend.service.DistributedLabService;
import com.fashionstore.backend.service.SiteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    DistributedLabService distributedLabService;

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

    @PostMapping("/sync-all")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Đồng bộ tất cả các site chi nhánh cùng lúc")
    public ResponseEntity<ApiResponse<SiteSyncAllResponse>> syncAllSites() {
        SiteSyncAllResponse result = siteService.syncAllSites();
        String message = result.failedSites() == 0
                ? "Đã kích hoạt đồng bộ tất cả site"
                : String.format("Đã kích hoạt đồng bộ %d/%d site", result.succeededSites(), result.totalSites());
        return ResponseEntity.ok(ApiResponse.<SiteSyncAllResponse>builder()
                .message(message)
                .result(result)
                .build());
    }

    @PostMapping("/{siteId}/schedule")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Bật hoặc tạm dừng lịch đồng bộ tự động (Merge Agent) của một site")
    public ResponseEntity<ApiResponse<SiteScheduleResponse>> toggleSchedule(
            @PathVariable String siteId,
            @RequestParam boolean enabled) {
        SiteScheduleResponse result = siteService.toggleSchedule(siteId, enabled);
        return ResponseEntity.ok(ApiResponse.<SiteScheduleResponse>builder()
                .message(result.message())
                .result(result)
                .build());
    }

    @GetMapping("/conflicts")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Lấy danh sách xung đột đồng bộ Merge Replication trên Central")
    public ResponseEntity<ApiResponse<List<SiteConflictResponse>>> getConflicts(
            @RequestParam(required = false, defaultValue = "30") Integer limit) {
        List<SiteConflictResponse> result = distributedLabService.getConflicts(limit == null ? 30 : limit);
        return ResponseEntity.ok(ApiResponse.<List<SiteConflictResponse>>builder()
                .message("Lấy danh sách xung đột đồng bộ thành công")
                .result(result)
                .build());
    }

    @GetMapping("/fragmentation-check")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Kiểm chứng phân mảnh ngang, dẫn xuất và truy vấn phân tán 3 site")
    public ResponseEntity<ApiResponse<FragmentationCheckResponse>> checkFragmentation(
            @RequestParam(required = false, defaultValue = "SP001") String productId) {
        FragmentationCheckResponse result = distributedLabService.checkFragmentation(productId);
        return ResponseEntity.ok(ApiResponse.<FragmentationCheckResponse>builder()
                .message("Kiểm chứng phân mảnh và truy vấn phân tán thành công")
                .result(result)
                .build());
    }

    @PostMapping("/transfer-stock")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Chuyển tồn kho liên chi nhánh bằng giao dịch phân tán 2PC / MSDTC")
    public ResponseEntity<ApiResponse<DistributedTransferResponse>> transferStock2PC(
            @Valid @RequestBody DistributedTransferRequest request) {
        DistributedTransferResponse result = distributedLabService.transferStock2PC(request);
        return ResponseEntity.ok(ApiResponse.<DistributedTransferResponse>builder()
                .message(result.message())
                .result(result)
                .build());
    }

    @PostMapping("/concurrency-demo")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Mô phỏng tranh chấp ghi đồng thời (blocking/lock) trên TonKho")
    public ResponseEntity<ApiResponse<ConcurrencyDemoResponse>> runConcurrencyDemo(
            @Valid @RequestBody ConcurrencyDemoRequest request) {
        ConcurrencyDemoResponse result = distributedLabService.runConcurrencyDemo(request);
        return ResponseEntity.ok(ApiResponse.<ConcurrencyDemoResponse>builder()
                .message(result.message())
                .result(result)
                .build());
    }

    @GetMapping("/distributed-invoices")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Gom danh sách hóa đơn 3 site bằng sp_DanhSachHoaDon_ToanBo (UNION ALL)")
    public ResponseEntity<ApiResponse<DistributedInvoiceListResponse>> listDistributedInvoices() {
        DistributedInvoiceListResponse result = distributedLabService.listDistributedInvoices();
        return ResponseEntity.ok(ApiResponse.<DistributedInvoiceListResponse>builder()
                .message("Truy vấn danh sách hóa đơn phân tán thành công")
                .result(result)
                .build());
    }

    @GetMapping("/distributed-invoices/search")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Tìm hóa đơn xuyên 3 site bằng sp_TimHoaDon")
    public ResponseEntity<ApiResponse<DistributedInvoiceSearchResponse>> searchDistributedInvoice(
            @RequestParam String invoiceId) {
        DistributedInvoiceSearchResponse result = distributedLabService.searchDistributedInvoice(invoiceId);
        return ResponseEntity.ok(ApiResponse.<DistributedInvoiceSearchResponse>builder()
                .message(result.message())
                .result(result)
                .build());
    }

    @PutMapping("/distributed-invoices/{invoiceId}/status")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Cập nhật trạng thái hóa đơn trên đúng site bằng sp_CapNhatHoaDon")
    public ResponseEntity<ApiResponse<DistributedInvoiceActionResponse>> updateDistributedInvoiceStatus(
            @PathVariable String invoiceId,
            @Valid @RequestBody DistributedInvoiceStatusRequest request) {
        DistributedInvoiceActionResponse result =
                distributedLabService.updateDistributedInvoiceStatus(invoiceId, request.status());
        return ResponseEntity.ok(ApiResponse.<DistributedInvoiceActionResponse>builder()
                .message(result.message())
                .result(result)
                .build());
    }

    @DeleteMapping("/distributed-invoices/{invoiceId}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Xóa hóa đơn (và chi tiết) trên đúng site bằng sp_XoaHoaDon")
    public ResponseEntity<ApiResponse<DistributedInvoiceActionResponse>> deleteDistributedInvoice(
            @PathVariable String invoiceId) {
        DistributedInvoiceActionResponse result = distributedLabService.deleteDistributedInvoice(invoiceId);
        return ResponseEntity.ok(ApiResponse.<DistributedInvoiceActionResponse>builder()
                .message(result.message())
                .result(result)
                .build());
    }
}
