package com.fashionstore.backend.controller;

import com.fashionstore.backend.dto.ApiResponse;
import com.fashionstore.backend.dto.request.ConcurrencyDemoRequest;
import com.fashionstore.backend.dto.request.DistributedInvoiceStatusRequest;
import com.fashionstore.backend.dto.request.DistributedTransferRequest;
import com.fashionstore.backend.dto.response.ConcurrencyDemoResponse;
import com.fashionstore.backend.dto.response.DistributedInvoiceActionResponse;
import com.fashionstore.backend.dto.response.DistributedInvoiceListResponse;
import com.fashionstore.backend.dto.response.DistributedInvoiceRow;
import com.fashionstore.backend.dto.response.DistributedInvoiceSearchResponse;
import com.fashionstore.backend.dto.response.DistributedTransferResponse;
import com.fashionstore.backend.dto.response.SiteConflictResponse;
import com.fashionstore.backend.dto.response.SiteScheduleResponse;
import com.fashionstore.backend.dto.response.SiteSummaryResponse;
import com.fashionstore.backend.dto.response.SiteSyncAllResponse;
import com.fashionstore.backend.dto.response.SiteSyncAllResponse.SiteSyncItemResult;
import com.fashionstore.backend.service.DistributedLabService;
import com.fashionstore.backend.service.SiteService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SiteControllerTest {

    @Mock
    SiteService siteService;

    @Mock
    DistributedLabService distributedLabService;

    @InjectMocks
    SiteController siteController;

    @Test
    void syncAllSites_allSucceeded() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 9, 21, 25, 0);
        SiteSyncAllResponse payload = new SiteSyncAllResponse(
                now,
                3,
                3,
                0,
                List.of(
                        new SiteSyncItemResult("SITE_Q1", "Site Quận 1", true, true, false, 2, now, "Đã kích hoạt đồng bộ (2 thay đổi)"),
                        new SiteSyncItemResult("SITE_Q7", "Site Quận 7", true, true, false, 0, now, "Đã kích hoạt đồng bộ"),
                        new SiteSyncItemResult("SITE_THUDUC", "Site Thủ Đức", true, true, false, 1, now, "Đã kích hoạt đồng bộ (1 thay đổi)")));
        when(siteService.syncAllSites()).thenReturn(payload);

        ResponseEntity<ApiResponse<SiteSyncAllResponse>> response = siteController.syncAllSites();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("Đã kích hoạt đồng bộ tất cả site", response.getBody().getMessage());
        assertEquals(now, response.getBody().getResult().syncedAt());
        assertEquals(3, response.getBody().getResult().succeededSites());
        verify(siteService).syncAllSites();
    }

    @Test
    void syncAllSites_partialFailure() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 9, 21, 25, 0);
        SiteSyncAllResponse payload = new SiteSyncAllResponse(
                now,
                3,
                2,
                1,
                List.of(
                        new SiteSyncItemResult("SITE_Q1", "Site Quận 1", true, true, false, 0, now, "Đã kích hoạt đồng bộ"),
                        new SiteSyncItemResult("SITE_Q7", "Site Quận 7", false, false, false, 0, now, "Site không phản hồi"),
                        new SiteSyncItemResult("SITE_THUDUC", "Site Thủ Đức", true, true, false, 0, now, "Đã kích hoạt đồng bộ")));
        when(siteService.syncAllSites()).thenReturn(payload);

        ResponseEntity<ApiResponse<SiteSyncAllResponse>> response = siteController.syncAllSites();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("Đã kích hoạt đồng bộ 2/3 site", response.getBody().getMessage());
        assertEquals(1, response.getBody().getResult().failedSites());
    }

    @Test
    void getSummary_includesLastSyncAt() {
        LocalDateTime lastSync = LocalDateTime.of(2026, 12, 9, 21, 10, 40);
        when(siteService.getSummary(null))
                .thenReturn(new SiteSummaryResponse("ONLINE", 0, 0, 0, true, lastSync));

        ResponseEntity<ApiResponse<SiteSummaryResponse>> response = siteController.getSummary(null);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(lastSync, response.getBody().getResult().lastSyncAt());
    }

    @Test
    void toggleSchedule_returnsScheduleState() {
        when(siteService.toggleSchedule("SITE_Q7", false))
                .thenReturn(new SiteScheduleResponse("SITE_Q7", "Pub_Fashion_Store_Q7", false,
                        "Đã tạm dừng đồng bộ tự động (để test Conflict / Offline)"));

        ResponseEntity<ApiResponse<SiteScheduleResponse>> response = siteController.toggleSchedule("SITE_Q7", false);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertFalse(response.getBody().getResult().enabled());
    }

    @Test
    void getConflicts_returnsConflictRows() {
        LocalDateTime at = LocalDateTime.of(2026, 12, 9, 22, 51, 54);
        when(distributedLabService.getConflicts(30)).thenReturn(List.of(
                new SiteConflictResponse(
                        "guid-1|orig-1",
                        "SITE_Q1",
                        "Site Quận 1",
                        "Pub_Fashion_Store_Q1",
                        "KhachHang",
                        "KH001",
                        1,
                        "Cập nhật xung đột (Update)",
                        "Central",
                        "Q1",
                        "The same row was updated at both...",
                        "DESKTOP-BDM6RD6\\FASHION.Fashion_Store",
                        at)));

        ResponseEntity<ApiResponse<List<SiteConflictResponse>>> response = siteController.getConflicts(30);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(1, response.getBody().getResult().size());
        assertEquals("KH001", response.getBody().getResult().getFirst().recordId());
    }

    @Test
    void transferStock2PC_returnsBeforeAfterCounts() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 9, 23, 5, 0);
        DistributedTransferRequest req = new DistributedTransferRequest("CN1", "CN2", "SP001", 5, false);
        when(distributedLabService.transferStock2PC(req)).thenReturn(new DistributedTransferResponse(
                true, false, "CN1", "SITE_Q1", "CN2", "SITE_Q7",
                "SP001", "Áo thun", 5, 30, 25, 40, 45, 120L, now,
                "sp_ChuyenKho_PhanTan (2PC / MSDTC)", "Chuyển kho 2PC thành công"));

        ResponseEntity<ApiResponse<DistributedTransferResponse>> response = siteController.transferStock2PC(req);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().getResult().committed());
        assertEquals(25, response.getBody().getResult().afterFromQuantity());
        assertEquals(45, response.getBody().getResult().afterToQuantity());
    }

    @Test
    void runConcurrencyDemo_returnsBlockingMetrics() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 9, 23, 6, 0);
        ConcurrencyDemoRequest req = new ConcurrencyDemoRequest("CN2", "SP001", 5);
        when(distributedLabService.runConcurrencyDemo(req)).thenReturn(new ConcurrencyDemoResponse(
                "CN2", "SP001", 5, 58, 62, true, "LCK_M_X", 1200, "KEY: 5:...", 5020L, 40, 40, now,
                "Phiên 58 giữ ROWLOCK..."));

        ResponseEntity<ApiResponse<ConcurrencyDemoResponse>> response = siteController.runConcurrencyDemo(req);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().getResult().blockingObserved());
        assertEquals(40, response.getBody().getResult().stockBefore());
        assertEquals(40, response.getBody().getResult().stockAfter());
    }

    @Test
    void distributedInvoiceEndpoints_delegateToLabService() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 12, 15, 50, 0);
        DistributedInvoiceRow row = new DistributedInvoiceRow(
                "SITE_Q1", "CN1-HD001", "CN1", "Q1-KH001", "NV00000001",
                now, new BigDecimal("796000.00"), "TIEN_MAT", "DA_THANH_TOAN");

        when(distributedLabService.listDistributedInvoices())
                .thenReturn(new DistributedInvoiceListResponse(now, "EXEC dbo.sp_DanhSachHoaDon_ToanBo", List.of(), List.of(row)));
        when(distributedLabService.searchDistributedInvoice("CN1-HD001"))
                .thenReturn(new DistributedInvoiceSearchResponse(now, "CN1-HD001", true, "SITE_Q1",
                        "EXEC dbo.sp_TimHoaDon @MaHoaDon", row, "Tìm thấy tại SITE_Q1"));
        when(distributedLabService.updateDistributedInvoiceStatus("CN1-HD001", "DA_HUY"))
                .thenReturn(new DistributedInvoiceActionResponse(now, "CN1-HD001", "UPDATE", "SITE_Q1",
                        "DA_HUY", "EXEC dbo.sp_CapNhatHoaDon", "Đã cập nhật"));
        when(distributedLabService.deleteDistributedInvoice("CN1-HD001"))
                .thenReturn(new DistributedInvoiceActionResponse(now, "CN1-HD001", "DELETE", "SITE_Q1",
                        null, "EXEC dbo.sp_XoaHoaDon", "Đã xóa"));

        var listRes = siteController.listDistributedInvoices();
        var searchRes = siteController.searchDistributedInvoice("CN1-HD001");
        var updateRes = siteController.updateDistributedInvoiceStatus("CN1-HD001", new DistributedInvoiceStatusRequest("DA_HUY"));
        var deleteRes = siteController.deleteDistributedInvoice("CN1-HD001");

        assertEquals(1, listRes.getBody().getResult().invoices().size());
        assertTrue(searchRes.getBody().getResult().found());
        assertEquals("SITE_Q1", searchRes.getBody().getResult().foundAt());
        assertEquals("DA_HUY", updateRes.getBody().getResult().newStatus());
        assertEquals("DELETE", deleteRes.getBody().getResult().action());
    }
}
