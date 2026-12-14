package com.fashionstore.backend.service;

import com.fashionstore.backend.dto.request.ConcurrencyDemoRequest;
import com.fashionstore.backend.dto.request.DistributedTransferRequest;
import com.fashionstore.backend.dto.response.ConcurrencyDemoResponse;
import com.fashionstore.backend.dto.response.DistributedInvoiceActionResponse;
import com.fashionstore.backend.dto.response.DistributedInvoiceListResponse;
import com.fashionstore.backend.dto.response.DistributedInvoiceRow;
import com.fashionstore.backend.dto.response.DistributedInvoiceSearchResponse;
import com.fashionstore.backend.dto.response.DistributedTransferResponse;
import com.fashionstore.backend.dto.response.FragmentationCheckResponse;
import com.fashionstore.backend.dto.response.FragmentationCheckResponse.ProductStockAcrossSite;
import com.fashionstore.backend.dto.response.FragmentationCheckResponse.SiteFragmentSummary;
import com.fashionstore.backend.dto.response.SiteConflictResponse;
import com.fashionstore.backend.exception.AppException;
import com.fashionstore.backend.exception.ErrorCode;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

// Nghiệp vụ thực nghiệm cơ sở dữ liệu phân tán trên máy Central:
// xem xung đột Merge, kiểm chứng phân mảnh 3 site, chuyển kho 2PC/MSDTC và mô phỏng khóa concurrency.
@Service
@Slf4j
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class DistributedLabService {

    record SiteBranchTarget(String siteId, String name, String branchId, String publication, String conflictKhTable) {
    }

    static final List<SiteBranchTarget> BRANCH_TARGETS = List.of(
            new SiteBranchTarget("SITE_Q1", "Site Quận 1", "CN1", "Pub_Fashion_Store_Q1",
                    "MSmerge_conflict_Pub_Fashion_Store_Q1_KhachHang"),
            new SiteBranchTarget("SITE_Q7", "Site Quận 7", "CN2", "Pub_Fashion_Store_Q7",
                    "MSmerge_conflict_Pub_Fashion_Store_Q7_KhachHang"),
            new SiteBranchTarget("SITE_THUDUC", "Site Thủ Đức", "CN3", "Pub_Fashion_Store_ThuDuc",
                    "MSmerge_conflict_Pub_Fashion_Store_ThuDuc_KhachHang"));

    static final Map<String, SiteBranchTarget> TARGET_BY_BRANCH = Map.of(
            "CN1", BRANCH_TARGETS.get(0),
            "CN2", BRANCH_TARGETS.get(1),
            "CN3", BRANCH_TARGETS.get(2));

    static final Set<String> VALID_INVOICE_STATUSES = Set.of("DA_THANH_TOAN", "DA_HUY", "CHO_XU_LY");

    DataSource dataSource;
    SiteService siteService;

    // ---------------------------------------------------------------- Merge Conflicts

    public List<SiteConflictResponse> getConflicts(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        try (Connection connection = dataSource.getConnection()) {
            if (!isCentral(connection)) {
                return List.of();
            }
            List<SiteBranchTarget> existingKhTables = new ArrayList<>();
            for (SiteBranchTarget target : BRANCH_TARGETS) {
                if (tableExists(connection, target.conflictKhTable())) {
                    existingKhTables.add(target);
                }
            }

            String sql = buildConflictQuery(safeLimit, existingKhTables);
            List<SiteConflictResponse> results = new ArrayList<>();
            try (Statement statement = connection.createStatement();
                    ResultSet rs = statement.executeQuery(sql)) {
                while (rs.next()) {
                    String publication = rs.getString("Publication");
                    SiteBranchTarget target = targetByPublication(publication);
                    String siteId = target != null ? target.siteId() : publication;
                    String siteName = target != null ? target.name() : rs.getString("OriginDatasource");
                    String tableName = rs.getString("TableName");
                    int conflictType = rs.getInt("conflict_type");
                    String rowGuid = rs.getString("RowGuid");
                    String originId = rs.getString("OriginId");
                    String recordId = rs.getString("WinnerId");
                    if (recordId == null) {
                        recordId = rs.getString("LoserId");
                    }
                    String winnerSummary = formatCustomerRow(
                            rs.getString("WinnerName"), rs.getString("WinnerPhone"), rs.getString("WinnerAddr"));
                    String loserSummary = formatCustomerRow(
                            rs.getString("LoserName"), rs.getString("LoserPhone"), rs.getString("LoserAddr"));
                    if (winnerSummary == null && !"KhachHang".equalsIgnoreCase(tableName)) {
                        winnerSummary = "Giữ bản tại Central (Priority 100.0)";
                    }

                    results.add(new SiteConflictResponse(
                            rowGuid + "|" + originId,
                            siteId,
                            siteName,
                            publication,
                            tableName == null ? "Không xác định" : tableName,
                            recordId,
                            conflictType,
                            conflictTypeLabel(conflictType),
                            winnerSummary,
                            loserSummary,
                            rs.getString("ReasonText"),
                            rs.getString("OriginDatasource"),
                            toLocalDateTime(rs.getTimestamp("OccurredAt"))));
                }
            }
            return results;
        } catch (SQLException exception) {
            log.debug("Không đọc được bảng xung đột Merge: {}", exception.getMessage());
            return List.of();
        }
    }

    private String buildConflictQuery(int limit, List<SiteBranchTarget> existingKhTables) {
        StringBuilder select = new StringBuilder();
        select.append("SELECT TOP ").append(limit).append(" ")
                .append("CONVERT(varchar(36), c.rowguid) AS RowGuid, ")
                .append("CONVERT(varchar(36), c.origin_datasource_id) AS OriginId, ")
                .append("p.name AS Publication, ")
                .append("a.name AS TableName, ")
                .append("c.conflict_type, ")
                .append("c.origin_datasource AS OriginDatasource, ")
                .append("c.reason_text AS ReasonText, ")
                .append("c.MSrepl_create_time AS OccurredAt, ")
                .append("w.MaKhachHang AS WinnerId, ")
                .append("w.HoTen AS WinnerName, ")
                .append("w.SoDienThoai AS WinnerPhone, ")
                .append("w.DiaChi AS WinnerAddr, ");

        if (existingKhTables.isEmpty()) {
            select.append("NULL AS LoserId, NULL AS LoserName, NULL AS LoserPhone, NULL AS LoserAddr ");
        } else {
            select.append(coalesceExpr(existingKhTables, "MaKhachHang")).append(" AS LoserId, ")
                    .append(coalesceExpr(existingKhTables, "HoTen")).append(" AS LoserName, ")
                    .append(coalesceExpr(existingKhTables, "SoDienThoai")).append(" AS LoserPhone, ")
                    .append(coalesceExpr(existingKhTables, "DiaChi")).append(" AS LoserAddr ");
        }

        select.append("FROM dbo.MSmerge_conflicts_info c ")
                .append("JOIN dbo.sysmergepublications p ON c.pubid = p.pubid ")
                .append("LEFT JOIN dbo.sysmergearticles a ON c.tablenick = a.nickname AND a.pubid = c.pubid ")
                .append("LEFT JOIN dbo.KhachHang w ON a.name = N'KhachHang' AND w.rowguid = c.rowguid ");

        for (int i = 0; i < existingKhTables.size(); i++) {
            SiteBranchTarget target = existingKhTables.get(i);
            String alias = "l" + i;
            select.append("LEFT JOIN dbo.").append(target.conflictKhTable()).append(" ").append(alias)
                    .append(" ON a.name = N'KhachHang' AND p.name = N'").append(target.publication()).append("'")
                    .append(" AND ").append(alias).append(".rowguid = c.rowguid")
                    .append(" AND ").append(alias).append(".origin_datasource_id = c.origin_datasource_id ");
        }
        select.append("ORDER BY c.MSrepl_create_time DESC");
        return select.toString();
    }

    private static String coalesceExpr(List<SiteBranchTarget> targets, String column) {
        StringBuilder sb = new StringBuilder("COALESCE(");
        for (int i = 0; i < targets.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append("l").append(i).append(".").append(column);
        }
        return sb.append(")").toString();
    }

    // ---------------------------------------------------------------- Fragmentation Check

    public FragmentationCheckResponse checkFragmentation(String requestedProductId) {
        String productId = (requestedProductId == null || requestedProductId.isBlank())
                ? "SP001"
                : requestedProductId.trim().toUpperCase(Locale.ROOT);
        try (Connection connection = dataSource.getConnection()) {
            requireCentral(connection);

            SiteFragmentSummary centralSummary = readCentralFragmentSummary(connection);
            String productName = readProductName(connection, productId);
            Map<String, Integer> centralStockByBranch = readCentralStockByBranch(connection, productId);
            Map<String, String> linkedHosts = readLinkedHosts(connection);

            ExecutorService pool = Executors.newFixedThreadPool(BRANCH_TARGETS.size());
            try {
                List<Future<SiteFragmentSummary>> summaryFutures = BRANCH_TARGETS.stream()
                        .map(target -> pool.submit(() -> readRemoteFragmentSummary(target, linkedHosts.get(target.siteId()))))
                        .toList();
                List<Future<ProductStockAcrossSite>> stockFutures = BRANCH_TARGETS.stream()
                        .map(target -> pool.submit(() -> readRemoteProductStock(
                                target, linkedHosts.get(target.siteId()), productId, centralStockByBranch.get(target.branchId()))))
                        .toList();

                List<SiteFragmentSummary> siteSummaries = new ArrayList<>();
                for (int i = 0; i < BRANCH_TARGETS.size(); i++) {
                    siteSummaries.add(awaitSiteSummary(BRANCH_TARGETS.get(i), summaryFutures.get(i)));
                }
                List<ProductStockAcrossSite> productStocks = new ArrayList<>();
                for (int i = 0; i < BRANCH_TARGETS.size(); i++) {
                    SiteBranchTarget target = BRANCH_TARGETS.get(i);
                    productStocks.add(awaitProductStock(
                            target, centralStockByBranch.get(target.branchId()), stockFutures.get(i)));
                }

                boolean allReachable = siteSummaries.stream().allMatch(SiteFragmentSummary::reachable);
                boolean disjointnessOk = siteSummaries.stream()
                        .filter(SiteFragmentSummary::reachable)
                        .allMatch(s -> s.inventoryForeignCount() == 0
                                && s.invoiceForeignCount() == 0
                                && s.invoiceDetailForeignCount() == 0
                                && s.employeeForeignCount() == 0);
                boolean sumsMatch = allReachable
                        && siteSummaries.stream().mapToInt(SiteFragmentSummary::inventoryCount).sum() == centralSummary.inventoryCount()
                        && siteSummaries.stream().mapToInt(SiteFragmentSummary::invoiceCount).sum() == centralSummary.invoiceCount()
                        && siteSummaries.stream().mapToInt(SiteFragmentSummary::invoiceDetailCount).sum() == centralSummary.invoiceDetailCount()
                        && siteSummaries.stream().mapToInt(SiteFragmentSummary::employeeCount).sum() == centralSummary.employeeCount();

                return new FragmentationCheckResponse(
                        LocalDateTime.now(),
                        productId,
                        productName,
                        allReachable && sumsMatch,
                        disjointnessOk,
                        allReachable && sumsMatch,
                        centralSummary,
                        siteSummaries,
                        productStocks);
            } finally {
                pool.shutdownNow();
            }
        } catch (SQLException exception) {
            log.error("Kiểm tra phân mảnh thất bại", exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }
    }

    private SiteFragmentSummary readCentralFragmentSummary(Connection connection) throws SQLException {
        String sql = "SELECT "
                + "(SELECT COUNT(*) FROM dbo.TonKho WHERE MaChiNhanh IN ('CN1', 'CN2', 'CN3')) AS inv, "
                + "(SELECT COUNT(*) FROM dbo.HoaDon WHERE MaChiNhanh IN ('CN1', 'CN2', 'CN3')) AS hd, "
                + "(SELECT COUNT(*) FROM dbo.ChiTietHoaDon ct JOIN dbo.HoaDon h ON h.MaHoaDon = ct.MaHoaDon WHERE h.MaChiNhanh IN ('CN1', 'CN2', 'CN3')) AS ct, "
                + "(SELECT COUNT(*) FROM dbo.NhanVien WHERE MaChiNhanh IN ('CN1', 'CN2', 'CN3')) AS nv, "
                + "(SELECT COUNT(*) FROM dbo.KhachHang) AS kh, "
                + "(SELECT COUNT(*) FROM dbo.SanPham) AS sp";
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return new SiteFragmentSummary(
                    "CENTRAL", "Central (Tổng hợp)", "CN0", true,
                    rs.getInt("inv"), 0,
                    rs.getInt("hd"), 0,
                    rs.getInt("ct"), 0,
                    rs.getInt("nv"), 0,
                    rs.getInt("kh"), rs.getInt("sp"), null);
        }
    }

    private SiteFragmentSummary readRemoteFragmentSummary(SiteBranchTarget target, String host) {
        if (!isTcpReachable(host)) {
            return new SiteFragmentSummary(
                    target.siteId(), target.name(), target.branchId(), false,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "Máy trạm đang tắt hoặc chưa mở cổng SQL");
        }
        String prefix = "[" + target.siteId() + "].[Fashion_Store].[dbo].";
        String sql = "SELECT "
                + "(SELECT COUNT(*) FROM " + prefix + "[TonKho]) AS inv, "
                + "(SELECT COUNT(*) FROM " + prefix + "[TonKho] WHERE MaChiNhanh <> ?) AS invForeign, "
                + "(SELECT COUNT(*) FROM " + prefix + "[HoaDon]) AS hd, "
                + "(SELECT COUNT(*) FROM " + prefix + "[HoaDon] WHERE MaChiNhanh <> ?) AS hdForeign, "
                + "(SELECT COUNT(*) FROM " + prefix + "[ChiTietHoaDon]) AS ct, "
                + "(SELECT COUNT(*) FROM " + prefix + "[ChiTietHoaDon] ct JOIN " + prefix + "[HoaDon] h ON h.MaHoaDon = ct.MaHoaDon WHERE h.MaChiNhanh <> ?) AS ctForeign, "
                + "(SELECT COUNT(*) FROM " + prefix + "[NhanVien]) AS nv, "
                + "(SELECT COUNT(*) FROM " + prefix + "[NhanVien] WHERE MaChiNhanh <> ?) AS nvForeign, "
                + "(SELECT COUNT(*) FROM " + prefix + "[KhachHang]) AS kh, "
                + "(SELECT COUNT(*) FROM " + prefix + "[SanPham]) AS sp";
        try (Connection connection = dataSource.getConnection();
                PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setQueryTimeout(8);
            for (int i = 1; i <= 4; i++) {
                ps.setString(i, target.branchId());
            }
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new SiteFragmentSummary(
                        target.siteId(), target.name(), target.branchId(), true,
                        rs.getInt("inv"), rs.getInt("invForeign"),
                        rs.getInt("hd"), rs.getInt("hdForeign"),
                        rs.getInt("ct"), rs.getInt("ctForeign"),
                        rs.getInt("nv"), rs.getInt("nvForeign"),
                        rs.getInt("kh"), rs.getInt("sp"), null);
            }
        } catch (SQLException exception) {
            return new SiteFragmentSummary(
                    target.siteId(), target.name(), target.branchId(), false,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, trimError(exception.getMessage()));
        }
    }

    private ProductStockAcrossSite readRemoteProductStock(
            SiteBranchTarget target, String host, String productId, Integer centralQty) {
        if (!isTcpReachable(host)) {
            return new ProductStockAcrossSite(
                    target.siteId(), target.name(), target.branchId(), false, null, centralQty, false);
        }
        String sql = "SELECT SoLuongTon FROM [" + target.siteId() + "].[Fashion_Store].[dbo].[TonKho] "
                + "WHERE MaChiNhanh = ? AND MaSanPham = ?";
        try (Connection connection = dataSource.getConnection();
                PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setQueryTimeout(8);
            ps.setString(1, target.branchId());
            ps.setString(2, productId);
            try (ResultSet rs = ps.executeQuery()) {
                Integer qty = rs.next() ? rs.getInt(1) : null;
                boolean matched = qty != null && qty.equals(centralQty);
                return new ProductStockAcrossSite(
                        target.siteId(), target.name(), target.branchId(), true, qty, centralQty, matched);
            }
        } catch (SQLException exception) {
            return new ProductStockAcrossSite(
                    target.siteId(), target.name(), target.branchId(), false, null, centralQty, false);
        }
    }

    // ---------------------------------------------------------------- 2PC Transfer

    public DistributedTransferResponse transferStock2PC(DistributedTransferRequest request) {
        String fromBranch = normalizeBranch(request.fromBranchId());
        String toBranch = normalizeBranch(request.toBranchId());
        SiteBranchTarget fromTarget = TARGET_BY_BRANCH.get(fromBranch);
        SiteBranchTarget toTarget = TARGET_BY_BRANCH.get(toBranch);
        if (fromTarget == null || toTarget == null) {
            throw new AppException(ErrorCode.BRANCH_INVALID_ID);
        }
        if (fromBranch.equals(toBranch)) {
            throw new AppException(ErrorCode.TRANSFER_SAME_BRANCH);
        }

        String productId = request.productId().trim().toUpperCase(Locale.ROOT);
        int qty = request.quantity();
        long startedAt = System.nanoTime();

        try (Connection connection = dataSource.getConnection()) {
            requireCentral(connection);

            Map<String, String> linkedHosts = readLinkedHosts(connection);
            if (!isTcpReachable(linkedHosts.get(fromTarget.siteId()))
                    || !isTcpReachable(linkedHosts.get(toTarget.siteId()))) {
                throw new AppException(ErrorCode.SITE_UNREACHABLE);
            }

            String productName = readProductName(connection, productId);
            Integer beforeFrom = readRemoteStock(connection, fromTarget, productId);
            Integer beforeTo = readRemoteStock(connection, toTarget, productId);
            if (beforeFrom == null) {
                throw new AppException(ErrorCode.INVENTORY_NOT_FOUND);
            }
            if (beforeTo == null) {
                throw new AppException(ErrorCode.TRANSFER_TARGET_MISSING);
            }
            if (!request.simulateRollback() && beforeFrom < qty) {
                throw new AppException(ErrorCode.TRANSFER_INSUFFICIENT_STOCK);
            }

            boolean usedSp = "CN1".equals(fromBranch) && "CN2".equals(toBranch) && !request.simulateRollback();
            String methodUsed = usedSp
                    ? "sp_ChuyenKho_PhanTan (2PC / MSDTC)"
                    : "BEGIN DISTRIBUTED TRANSACTION (2PC / MSDTC)";

            try {
                if (usedSp) {
                    try (PreparedStatement ps = connection.prepareStatement(
                            "EXEC dbo.sp_ChuyenKho_PhanTan @MaSanPham = ?, @SoLuongChuyen = ?")) {
                        ps.setQueryTimeout(10);
                        ps.setString(1, productId);
                        ps.setInt(2, qty);
                        ps.execute();
                    }
                } else {
                    String sql = buildDistributedTransferSql(fromTarget, toTarget, request.simulateRollback());
                    try (PreparedStatement ps = connection.prepareStatement(sql)) {
                        ps.setQueryTimeout(10);
                        ps.setInt(1, qty);
                        ps.setString(2, fromTarget.branchId());
                        ps.setString(3, productId);
                        ps.setInt(4, qty);
                        ps.setInt(5, qty);
                        ps.setString(6, toTarget.branchId());
                        ps.setString(7, productId);
                        ps.execute();
                    }
                }
            } catch (SQLException exception) {
                log.error("Giao dịch phân tán 2PC {} -> {} thất bại: {}", fromBranch, toBranch, exception.getMessage());
                if (exception.getErrorCode() == 50002) {
                    throw new AppException(ErrorCode.TRANSFER_INSUFFICIENT_STOCK);
                }
                if (exception.getErrorCode() == 50003) {
                    throw new AppException(ErrorCode.TRANSFER_TARGET_MISSING);
                }
                throw new AppException(ErrorCode.DISTRIBUTED_TX_FAILED);
            }

            Integer afterFrom = readRemoteStock(connection, fromTarget, productId);
            Integer afterTo = readRemoteStock(connection, toTarget, productId);
            boolean rolledBack = request.simulateRollback();
            boolean syncedCentral = !rolledBack && syncTransferredSites(fromTarget, toTarget);
            long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
            String message = rolledBack
                    ? String.format("Đã thử 2PC cập nhật %s -> %s rồi ROLLBACK: tồn cả 2 site giữ nguyên (%d và %d).",
                            fromTarget.name(), toTarget.name(),
                            afterFrom == null ? beforeFrom : afterFrom,
                            afterTo == null ? beforeTo : afterTo)
                    : syncedCentral
                            ? String.format("Chuyển kho 2PC thành công %d %s từ %s sang %s (MSDTC Commit & đã đồng bộ về Central).",
                                    qty, productName == null ? productId : productName, fromTarget.name(), toTarget.name())
                            : String.format("Chuyển kho 2PC thành công %d %s từ %s sang %s (MSDTC Commit; hãy bấm Đồng bộ để cập nhật lên Central).",
                                    qty, productName == null ? productId : productName, fromTarget.name(), toTarget.name());

            return new DistributedTransferResponse(
                    !rolledBack,
                    rolledBack,
                    fromBranch,
                    fromTarget.siteId(),
                    toBranch,
                    toTarget.siteId(),
                    productId,
                    productName,
                    qty,
                    beforeFrom,
                    afterFrom == null ? beforeFrom : afterFrom,
                    beforeTo,
                    afterTo == null ? beforeTo : afterTo,
                    durationMs,
                    LocalDateTime.now(),
                    methodUsed,
                    message);
        } catch (SQLException exception) {
            log.error("Lỗi kết nối khi chuẩn bị chuyển kho 2PC", exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }
    }

    private boolean syncTransferredSites(SiteBranchTarget fromTarget, SiteBranchTarget toTarget) {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> f1 = pool.submit(() -> syncOneSiteQuietly(fromTarget.siteId()));
            Future<Boolean> f2 = pool.submit(() -> syncOneSiteQuietly(toTarget.siteId()));
            boolean ok1 = Boolean.TRUE.equals(f1.get(35, TimeUnit.SECONDS));
            boolean ok2 = Boolean.TRUE.equals(f2.get(35, TimeUnit.SECONDS));
            return ok1 && ok2;
        } catch (Exception exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Đồng bộ về Central sau chuyển kho 2PC chưa hoàn tất: {}", exception.getMessage());
            return false;
        } finally {
            pool.shutdownNow();
        }
    }

    private boolean syncOneSiteQuietly(String siteId) {
        try {
            siteService.syncSite(siteId);
            return true;
        } catch (Exception exception) {
            log.warn("Không đồng bộ tự động được {} sau chuyển kho 2PC: {}", siteId, exception.getMessage());
            return false;
        }
    }

    private static String buildDistributedTransferSql(
            SiteBranchTarget from, SiteBranchTarget to, boolean simulateRollback) {
        String actionEnd = simulateRollback ? "ROLLBACK TRANSACTION;" : "COMMIT TRANSACTION;";
        return "SET XACT_ABORT ON; "
                + "BEGIN DISTRIBUTED TRANSACTION; "
                + "UPDATE [" + from.siteId() + "].[Fashion_Store].[dbo].[TonKho] "
                + "SET SoLuongTon = SoLuongTon - ?, NgayCapNhat = GETDATE() "
                + "WHERE MaChiNhanh = ? AND MaSanPham = ? AND SoLuongTon >= ?; "
                + "IF @@ROWCOUNT = 0 BEGIN ROLLBACK TRANSACTION; THROW 50002, N'Nguồn không đủ tồn', 1; END "
                + "UPDATE [" + to.siteId() + "].[Fashion_Store].[dbo].[TonKho] "
                + "SET SoLuongTon = SoLuongTon + ?, NgayCapNhat = GETDATE() "
                + "WHERE MaChiNhanh = ? AND MaSanPham = ?; "
                + "IF @@ROWCOUNT = 0 BEGIN ROLLBACK TRANSACTION; THROW 50003, N'Đích chưa có tồn kho', 1; END "
                + actionEnd;
    }

    // ---------------------------------------------------------------- Concurrency Lock Demo

    public ConcurrencyDemoResponse runConcurrencyDemo(ConcurrencyDemoRequest request) {
        String branchId = normalizeBranch(request.branchId());
        if (!TARGET_BY_BRANCH.containsKey(branchId)) {
            throw new AppException(ErrorCode.BRANCH_INVALID_ID);
        }
        String productId = request.productId().trim().toUpperCase(Locale.ROOT);
        int holdSeconds = request.holdSeconds() == null ? 5 : Math.max(2, Math.min(request.holdSeconds(), 10));

        try (Connection checkConn = dataSource.getConnection()) {
            requireCentral(checkConn);
            Integer stockBefore = readCentralStock(checkConn, branchId, productId);
            if (stockBefore == null) {
                throw new AppException(ErrorCode.INVENTORY_NOT_FOUND);
            }

            CountDownLatch lockAcquired = new CountDownLatch(1);
            CountDownLatch waiterStarted = new CountDownLatch(1);
            java.util.concurrent.atomic.AtomicInteger holderSpidRef = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger waiterSpidRef = new java.util.concurrent.atomic.AtomicInteger();
            ExecutorService pool = Executors.newFixedThreadPool(3);
            try {
                Future<Integer> holderFuture = pool.submit(
                        holdLockTask(branchId, productId, holdSeconds, lockAcquired, holderSpidRef));
                if (!lockAcquired.await(5, TimeUnit.SECONDS)) {
                    throw new AppException(ErrorCode.CONCURRENCY_DEMO_FAILED);
                }

                Future<BlockedResult> waiterFuture = pool.submit(
                        blockedWriterTask(branchId, productId, waiterStarted, waiterSpidRef));
                waiterStarted.await(3, TimeUnit.SECONDS);

                BlockingSnapshot snapshot = observeBlockingSnapshot(waiterFuture, waiterSpidRef.get());
                Integer holderSpid = holderFuture.get(holdSeconds + 10L, TimeUnit.SECONDS);
                BlockedResult blockedResult = waiterFuture.get(holdSeconds + 10L, TimeUnit.SECONDS);

                Integer stockAfter = readCentralStock(checkConn, branchId, productId);
                boolean observed = snapshot != null;
                String msg = observed
                        ? String.format(
                                "Phiên %d giữ ROWLOCK %ds khiến phiên %d bị chặn (%s ~ %d ms). Sau ROLLBACK, tồn kho vẫn là %d.",
                                snapshot.blockingSessionId(), holdSeconds, snapshot.sessionId(),
                                snapshot.waitType(), blockedResult.durationMs(),
                                stockAfter == null ? stockBefore : stockAfter)
                        : String.format(
                                "Phiên B chờ %d ms để ghi cùng dòng (%s, %s). Sau ROLLBACK, tồn kho giữ nguyên %d.",
                                blockedResult.durationMs(), branchId, productId,
                                stockAfter == null ? stockBefore : stockAfter);

                return new ConcurrencyDemoResponse(
                        branchId,
                        productId,
                        holdSeconds,
                        observed ? snapshot.blockingSessionId() : holderSpid,
                        observed ? snapshot.sessionId() : blockedResult.sessionId(),
                        observed,
                        observed ? snapshot.waitType() : null,
                        observed ? snapshot.waitTimeMs() : null,
                        observed ? snapshot.waitResource() : null,
                        blockedResult.durationMs(),
                        stockBefore,
                        stockAfter == null ? stockBefore : stockAfter,
                        LocalDateTime.now(),
                        msg);
            } finally {
                pool.shutdownNow();
            }
        } catch (AppException exception) {
            throw exception;
        } catch (Exception exception) {
            log.error("Chạy mô phỏng concurrency thất bại", exception);
            throw new AppException(ErrorCode.CONCURRENCY_DEMO_FAILED);
        }
    }

    private Callable<Integer> holdLockTask(
            String branchId,
            String productId,
            int holdSeconds,
            CountDownLatch lockAcquired,
            java.util.concurrent.atomic.AtomicInteger holderSpidRef) {
        return () -> {
            try (Connection conn = dataSource.getConnection()) {
                conn.setAutoCommit(false);
                int spid = readSessionId(conn);
                holderSpidRef.set(spid);
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE dbo.TonKho WITH (ROWLOCK) SET SoLuongTon = SoLuongTon "
                                + "WHERE MaChiNhanh = ? AND MaSanPham = ?")) {
                    ps.setString(1, branchId);
                    ps.setString(2, productId);
                    ps.executeUpdate();
                }
                lockAcquired.countDown();
                Thread.sleep(holdSeconds * 1000L);
                conn.rollback();
                return spid;
            } catch (Exception exception) {
                lockAcquired.countDown();
                throw exception;
            }
        };
    }

    private Callable<BlockedResult> blockedWriterTask(
            String branchId,
            String productId,
            CountDownLatch waiterStarted,
            java.util.concurrent.atomic.AtomicInteger waiterSpidRef) {
        return () -> {
            try (Connection conn = dataSource.getConnection()) {
                conn.setAutoCommit(false);
                int spid = readSessionId(conn);
                waiterSpidRef.set(spid);
                long startedAt = System.nanoTime();
                waiterStarted.countDown();
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE dbo.TonKho WITH (ROWLOCK) SET SoLuongTon = SoLuongTon "
                                + "WHERE MaChiNhanh = ? AND MaSanPham = ?")) {
                    ps.setQueryTimeout(15);
                    ps.setString(1, branchId);
                    ps.setString(2, productId);
                    ps.executeUpdate();
                }
                long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
                conn.rollback();
                return new BlockedResult(spid, durationMs);
            }
        };
    }

    private BlockingSnapshot observeBlockingSnapshot(Future<BlockedResult> waiterFuture, int waiterSpid)
            throws InterruptedException {
        String sql = waiterSpid > 0
                ? "SELECT TOP 1 r.session_id, r.blocking_session_id, r.wait_type, r.wait_time, r.wait_resource "
                        + "FROM sys.dm_exec_requests r "
                        + "WHERE r.session_id = ? AND r.blocking_session_id <> 0"
                : "SELECT TOP 1 r.session_id, r.blocking_session_id, r.wait_type, r.wait_time, r.wait_resource "
                        + "FROM sys.dm_exec_requests r "
                        + "WHERE r.blocking_session_id <> 0 AND r.wait_type LIKE 'LCK%' "
                        + "ORDER BY r.wait_time DESC";
        for (int attempt = 0; attempt < 20; attempt++) {
            Thread.sleep(200);
            try (Connection conn = dataSource.getConnection();
                    PreparedStatement ps = conn.prepareStatement(sql)) {
                if (waiterSpid > 0) {
                    ps.setInt(1, waiterSpid);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return new BlockingSnapshot(
                                rs.getInt("session_id"),
                                rs.getInt("blocking_session_id"),
                                rs.getString("wait_type"),
                                rs.getInt("wait_time"),
                                rs.getString("wait_resource"));
                    }
                }
            } catch (SQLException exception) {
                log.debug("Lỗi đọc sys.dm_exec_requests: {}", exception.getMessage());
            }
            if (waiterFuture.isDone()) {
                break;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- Distributed Invoice SPs (distributed-sp.sql)

    public DistributedInvoiceListResponse listDistributedInvoices() {
        try (Connection connection = dataSource.getConnection()) {
            requireCentral(connection);
            Map<String, String> linkedHosts = readLinkedHosts(connection);
            List<String> offlineSites = new ArrayList<>();
            for (SiteBranchTarget target : BRANCH_TARGETS) {
                if (!isTcpReachable(linkedHosts.get(target.siteId()))) {
                    offlineSites.add(target.siteId());
                }
            }

            boolean hasProc = procedureExists(connection, "sp_DanhSachHoaDon_ToanBo");
            List<DistributedInvoiceRow> rows;
            String methodUsed;

            if (hasProc && offlineSites.isEmpty()) {
                rows = execSpListInvoices(connection);
                methodUsed = "EXEC dbo.sp_DanhSachHoaDon_ToanBo (UNION ALL)";
            } else {
                rows = queryInvoicesDirectlyPerOnlineSite(connection, linkedHosts, offlineSites);
                methodUsed = hasProc
                        ? "sp_DanhSachHoaDon_ToanBo (fallback các site online)"
                        : "Truy vấn 4 phần UNION ALL (chưa cài sp_DanhSachHoaDon_ToanBo)";
            }

            return new DistributedInvoiceListResponse(LocalDateTime.now(), methodUsed, offlineSites, rows);
        } catch (AppException exception) {
            throw exception;
        } catch (SQLException exception) {
            log.error("Truy vấn danh sách hóa đơn phân tán thất bại", exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }
    }

    public DistributedInvoiceSearchResponse searchDistributedInvoice(String rawInvoiceId) {
        String invoiceId = rawInvoiceId == null ? "" : rawInvoiceId.trim();
        if (invoiceId.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        try (Connection connection = dataSource.getConnection()) {
            requireCentral(connection);
            boolean hasProc = procedureExists(connection, "sp_TimHoaDon");
            DistributedInvoiceRow found = null;
            String methodUsed;

            if (hasProc) {
                methodUsed = "EXEC dbo.sp_TimHoaDon @MaHoaDon";
                try (PreparedStatement ps = connection.prepareStatement("EXEC dbo.sp_TimHoaDon @MaHoaDon = ?")) {
                    ps.setQueryTimeout(12);
                    ps.setString(1, invoiceId);
                    boolean hasResult = ps.execute();
                    while (!hasResult && ps.getUpdateCount() != -1) {
                        hasResult = ps.getMoreResults();
                    }
                    if (hasResult) {
                        try (ResultSet rs = ps.getResultSet()) {
                            if (rs.next()) {
                                found = mapInvoiceRow(rs, "NoiTimThay");
                            }
                        }
                    }
                }
            } else {
                methodUsed = "Truy vấn 4 phần xuyên site (chưa cài sp_TimHoaDon)";
                found = searchInvoiceFallback(connection, invoiceId);
            }

            if (found != null) {
                return new DistributedInvoiceSearchResponse(
                        LocalDateTime.now(),
                        invoiceId,
                        true,
                        found.sourceSite(),
                        methodUsed,
                        found,
                        String.format("Tìm thấy hóa đơn %s tại %s.", invoiceId, found.sourceSite()));
            }
            return new DistributedInvoiceSearchResponse(
                    LocalDateTime.now(),
                    invoiceId,
                    false,
                    null,
                    methodUsed,
                    null,
                    String.format("Không tìm thấy hóa đơn %s trên Central hoặc bất kỳ site nào đang online.", invoiceId));
        } catch (AppException exception) {
            throw exception;
        } catch (SQLException exception) {
            log.error("Tìm hóa đơn phân tán {} thất bại", invoiceId, exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }
    }

    public DistributedInvoiceActionResponse updateDistributedInvoiceStatus(String rawInvoiceId, String rawStatus) {
        String invoiceId = rawInvoiceId == null ? "" : rawInvoiceId.trim();
        String status = rawStatus == null ? "" : rawStatus.trim().toUpperCase(Locale.ROOT);
        if (invoiceId.isEmpty() || !VALID_INVOICE_STATUSES.contains(status)) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        try (Connection connection = dataSource.getConnection()) {
            requireCentral(connection);
            String targetSite = locateInvoiceSite(connection, invoiceId);
            boolean hasProc = procedureExists(connection, "sp_CapNhatHoaDon");
            String methodUsed;

            if (hasProc) {
                methodUsed = "EXEC dbo.sp_CapNhatHoaDon @MaHoaDon, @TrangThai";
                try (PreparedStatement ps = connection.prepareStatement(
                        "EXEC dbo.sp_CapNhatHoaDon @MaHoaDon = ?, @TrangThai = ?")) {
                    ps.setQueryTimeout(12);
                    ps.setString(1, invoiceId);
                    ps.setString(2, status);
                    ps.execute();
                } catch (SQLException exception) {
                    if (exception.getErrorCode() == 50004) {
                        throw new AppException(ErrorCode.INVOICE_NOT_FOUND);
                    }
                    throw exception;
                }
            } else {
                methodUsed = "UPDATE 4 phần xuyên site (chưa cài sp_CapNhatHoaDon)";
                if (targetSite == null) {
                    throw new AppException(ErrorCode.INVOICE_NOT_FOUND);
                }
                String sql = targetSite.startsWith("LOCAL")
                        ? "UPDATE dbo.HoaDon SET TrangThai = ?, LastModified = SYSUTCDATETIME() WHERE MaHoaDon = ?"
                        : "UPDATE [" + targetSite + "].[Fashion_Store].[dbo].[HoaDon] SET TrangThai = ?, LastModified = SYSUTCDATETIME() WHERE MaHoaDon = ?";
                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    ps.setQueryTimeout(10);
                    ps.setString(1, status);
                    ps.setString(2, invoiceId);
                    if (ps.executeUpdate() == 0) {
                        throw new AppException(ErrorCode.INVOICE_NOT_FOUND);
                    }
                }
            }

            boolean synced = targetSite != null && targetSite.startsWith("SITE_") && syncOneSiteQuietly(targetSite);
            String siteLabel = targetSite != null ? targetSite : "site sở hữu";
            String msg = synced
                    ? String.format("Đã cập nhật hóa đơn %s sang %s tại %s và đồng bộ về Central.", invoiceId, status, siteLabel)
                    : String.format("Đã cập nhật hóa đơn %s sang %s tại %s.", invoiceId, status, siteLabel);

            return new DistributedInvoiceActionResponse(
                    LocalDateTime.now(), invoiceId, "UPDATE", siteLabel, status, methodUsed, msg);
        } catch (AppException exception) {
            throw exception;
        } catch (SQLException exception) {
            log.error("Cập nhật hóa đơn phân tán {} thất bại", invoiceId, exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }
    }

    public DistributedInvoiceActionResponse deleteDistributedInvoice(String rawInvoiceId) {
        String invoiceId = rawInvoiceId == null ? "" : rawInvoiceId.trim();
        if (invoiceId.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        try (Connection connection = dataSource.getConnection()) {
            requireCentral(connection);
            String targetSite = locateInvoiceSite(connection, invoiceId);
            boolean hasProc = procedureExists(connection, "sp_XoaHoaDon");
            String methodUsed;

            if (hasProc) {
                methodUsed = "EXEC dbo.sp_XoaHoaDon @MaHoaDon";
                try (PreparedStatement ps = connection.prepareStatement("EXEC dbo.sp_XoaHoaDon @MaHoaDon = ?")) {
                    ps.setQueryTimeout(12);
                    ps.setString(1, invoiceId);
                    ps.execute();
                } catch (SQLException exception) {
                    if (exception.getErrorCode() == 50005) {
                        throw new AppException(ErrorCode.INVOICE_NOT_FOUND);
                    }
                    throw exception;
                }
            } else {
                methodUsed = "DELETE 4 phần xuyên site (chưa cài sp_XoaHoaDon)";
                if (targetSite == null) {
                    throw new AppException(ErrorCode.INVOICE_NOT_FOUND);
                }
                String prefix = targetSite.startsWith("LOCAL")
                        ? "dbo."
                        : "[" + targetSite + "].[Fashion_Store].[dbo].";
                try (PreparedStatement ps1 = connection.prepareStatement(
                        "DELETE FROM " + prefix + "[ChiTietHoaDon] WHERE MaHoaDon = ?")) {
                    ps1.setQueryTimeout(10);
                    ps1.setString(1, invoiceId);
                    ps1.executeUpdate();
                }
                try (PreparedStatement ps2 = connection.prepareStatement(
                        "DELETE FROM " + prefix + "[HoaDon] WHERE MaHoaDon = ?")) {
                    ps2.setQueryTimeout(10);
                    ps2.setString(1, invoiceId);
                    if (ps2.executeUpdate() == 0) {
                        throw new AppException(ErrorCode.INVOICE_NOT_FOUND);
                    }
                }
            }

            boolean synced = targetSite != null && targetSite.startsWith("SITE_") && syncOneSiteQuietly(targetSite);
            String siteLabel = targetSite != null ? targetSite : "site sở hữu";
            String msg = synced
                    ? String.format("Đã xóa hóa đơn %s (kèm chi tiết) tại %s và đồng bộ về Central.", invoiceId, siteLabel)
                    : String.format("Đã xóa hóa đơn %s (kèm chi tiết) tại %s.", invoiceId, siteLabel);

            return new DistributedInvoiceActionResponse(
                    LocalDateTime.now(), invoiceId, "DELETE", siteLabel, null, methodUsed, msg);
        } catch (AppException exception) {
            throw exception;
        } catch (SQLException exception) {
            log.error("Xóa hóa đơn phân tán {} thất bại", invoiceId, exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }
    }

    private List<DistributedInvoiceRow> execSpListInvoices(Connection connection) throws SQLException {
        List<DistributedInvoiceRow> rows = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("EXEC dbo.sp_DanhSachHoaDon_ToanBo")) {
            ps.setQueryTimeout(12);
            boolean hasResult = ps.execute();
            while (!hasResult && ps.getUpdateCount() != -1) {
                hasResult = ps.getMoreResults();
            }
            if (hasResult) {
                try (ResultSet rs = ps.getResultSet()) {
                    while (rs.next()) {
                        rows.add(mapInvoiceRow(rs, "NguonSite"));
                    }
                }
            }
        }
        return rows;
    }

    private List<DistributedInvoiceRow> queryInvoicesDirectlyPerOnlineSite(
            Connection connection, Map<String, String> linkedHosts, List<String> offlineSites) {
        List<DistributedInvoiceRow> rows = new ArrayList<>();
        for (SiteBranchTarget target : BRANCH_TARGETS) {
            if (offlineSites.contains(target.siteId()) || !isTcpReachable(linkedHosts.get(target.siteId()))) {
                continue;
            }
            String sql = "SELECT N'" + target.siteId() + "' AS NguonSite, "
                    + "MaHoaDon, MaChiNhanh, MaKhachHang, MaNhanVien, NgayLap, TongTien, PhuongThucTT, TrangThai "
                    + "FROM [" + target.siteId() + "].[Fashion_Store].[dbo].[HoaDon]";
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setQueryTimeout(8);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(mapInvoiceRow(rs, "NguonSite"));
                    }
                }
            } catch (SQLException exception) {
                log.warn("Bỏ qua {} khi gom hóa đơn phân tán: {}", target.siteId(), exception.getMessage());
                if (!offlineSites.contains(target.siteId())) {
                    offlineSites.add(target.siteId());
                }
            }
        }
        rows.sort(Comparator.comparing(
                DistributedInvoiceRow::createdAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(DistributedInvoiceRow::invoiceId, Comparator.nullsLast(Comparator.naturalOrder())));
        return rows;
    }

    private DistributedInvoiceRow searchInvoiceFallback(Connection connection, String invoiceId) throws SQLException {
        String localSql = "SELECT N'LOCAL (' + DB_NAME() + N')' AS NoiTimThay, "
                + "MaHoaDon, MaChiNhanh, MaKhachHang, MaNhanVien, NgayLap, TongTien, PhuongThucTT, TrangThai "
                + "FROM dbo.HoaDon WHERE MaHoaDon = ?";
        try (PreparedStatement ps = connection.prepareStatement(localSql)) {
            ps.setString(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapInvoiceRow(rs, "NoiTimThay");
                }
            }
        }
        Map<String, String> linkedHosts = readLinkedHosts(connection);
        for (SiteBranchTarget target : BRANCH_TARGETS) {
            if (!isTcpReachable(linkedHosts.get(target.siteId()))) {
                continue;
            }
            String remoteSql = "SELECT N'" + target.siteId() + "' AS NoiTimThay, "
                    + "MaHoaDon, MaChiNhanh, MaKhachHang, MaNhanVien, NgayLap, TongTien, PhuongThucTT, TrangThai "
                    + "FROM [" + target.siteId() + "].[Fashion_Store].[dbo].[HoaDon] WHERE MaHoaDon = ?";
            try (PreparedStatement ps = connection.prepareStatement(remoteSql)) {
                ps.setQueryTimeout(6);
                ps.setString(1, invoiceId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return mapInvoiceRow(rs, "NoiTimThay");
                    }
                }
            } catch (SQLException exception) {
                log.debug("Bỏ qua {} khi tìm hóa đơn {}: {}", target.siteId(), invoiceId, exception.getMessage());
            }
        }
        return null;
    }

    private String locateInvoiceSite(Connection connection, String invoiceId) throws SQLException {
        Map<String, String> linkedHosts = readLinkedHosts(connection);
        for (SiteBranchTarget target : BRANCH_TARGETS) {
            if (!isTcpReachable(linkedHosts.get(target.siteId()))) {
                continue;
            }
            String sql = "SELECT 1 FROM [" + target.siteId() + "].[Fashion_Store].[dbo].[HoaDon] WHERE MaHoaDon = ?";
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setQueryTimeout(6);
                ps.setString(1, invoiceId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return target.siteId();
                    }
                }
            } catch (SQLException exception) {
                log.debug("Bỏ qua {} khi định vị hóa đơn {}: {}", target.siteId(), invoiceId, exception.getMessage());
            }
        }
        try (PreparedStatement ps = connection.prepareStatement("SELECT 1 FROM dbo.HoaDon WHERE MaHoaDon = ?")) {
            ps.setString(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return "LOCAL (Fashion_Central)";
                }
            }
        }
        return null;
    }

    private static DistributedInvoiceRow mapInvoiceRow(ResultSet rs, String sourceCol) throws SQLException {
        return new DistributedInvoiceRow(
                rs.getString(sourceCol),
                rs.getString("MaHoaDon"),
                rs.getString("MaChiNhanh"),
                rs.getString("MaKhachHang"),
                rs.getString("MaNhanVien"),
                toLocalDateTime(rs.getTimestamp("NgayLap")),
                rs.getBigDecimal("TongTien"),
                rs.getString("PhuongThucTT"),
                rs.getString("TrangThai"));
    }

    // ---------------------------------------------------------------- Helpers

    private void requireCentral(Connection connection) throws SQLException {
        if (!isCentral(connection)) {
            throw new AppException(ErrorCode.DISTRIBUTED_CENTRAL_ONLY);
        }
    }

    private boolean isCentral(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT DB_NAME()")) {
            if (!rs.next()) {
                return false;
            }
            String dbName = rs.getString(1);
            return dbName != null && dbName.toLowerCase(Locale.ROOT).contains("central");
        }
    }

    private boolean tableExists(Connection connection, String tableName) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT OBJECT_ID(?, N'U')")) {
            ps.setString(1, "dbo." + tableName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getObject(1) != null;
            }
        }
    }

    private boolean procedureExists(Connection connection, String procName) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT OBJECT_ID(?, N'P')")) {
            ps.setString(1, "dbo." + procName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getObject(1) != null;
            }
        }
    }

    private String readProductName(Connection connection, String productId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT TenSanPham FROM dbo.SanPham WHERE MaSanPham = ?")) {
            ps.setString(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private Map<String, Integer> readCentralStockByBranch(Connection connection, String productId) throws SQLException {
        Map<String, Integer> map = new java.util.HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT MaChiNhanh, SoLuongTon FROM dbo.TonKho WHERE MaSanPham = ?")) {
            ps.setString(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    map.put(rs.getString("MaChiNhanh"), rs.getInt("SoLuongTon"));
                }
            }
        }
        return map;
    }

    private Integer readCentralStock(Connection connection, String branchId, String productId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT SoLuongTon FROM dbo.TonKho WHERE MaChiNhanh = ? AND MaSanPham = ?")) {
            ps.setString(1, branchId);
            ps.setString(2, productId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : null;
            }
        }
    }

    private Integer readRemoteStock(Connection connection, SiteBranchTarget target, String productId)
            throws SQLException {
        String sql = "SELECT SoLuongTon FROM [" + target.siteId() + "].[Fashion_Store].[dbo].[TonKho] "
                + "WHERE MaChiNhanh = ? AND MaSanPham = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setQueryTimeout(4);
            ps.setString(1, target.branchId());
            ps.setString(2, productId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : null;
            }
        }
    }

    private Map<String, String> readLinkedHosts(Connection connection) throws SQLException {
        Map<String, String> hosts = new java.util.HashMap<>();
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT name, ISNULL(data_source, '') AS ds FROM sys.servers WHERE is_linked = 1")) {
            while (rs.next()) {
                hosts.put(rs.getString("name"), rs.getString("ds"));
            }
        }
        return hosts;
    }

    private static boolean isTcpReachable(String dataSourceHost) {
        if (dataSourceHost == null || !dataSourceHost.contains(",")) {
            return true;
        }
        String[] parts = dataSourceHost.split(",", 2);
        String host = parts[0].trim();
        int port;
        try {
            port = Integer.parseInt(parts[1].trim());
        } catch (NumberFormatException exception) {
            return true;
        }
        if (host.isEmpty() || port <= 0 || port > 65535) {
            return true;
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 1200);
            return true;
        } catch (IOException exception) {
            return false;
        }
    }

    private int readSessionId(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT @@SPID")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private SiteFragmentSummary awaitSiteSummary(SiteBranchTarget target, Future<SiteFragmentSummary> future) {
        try {
            return future.get(9, TimeUnit.SECONDS);
        } catch (TimeoutException | InterruptedException | ExecutionException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new SiteFragmentSummary(
                    target.siteId(), target.name(), target.branchId(), false,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "Không phản hồi trong 9 giây");
        }
    }

    private ProductStockAcrossSite awaitProductStock(
            SiteBranchTarget target, Integer centralQty, Future<ProductStockAcrossSite> future) {
        try {
            return future.get(9, TimeUnit.SECONDS);
        } catch (TimeoutException | InterruptedException | ExecutionException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new ProductStockAcrossSite(
                    target.siteId(), target.name(), target.branchId(), false, null, centralQty, false);
        }
    }

    private static SiteBranchTarget targetByPublication(String publication) {
        if (publication == null) {
            return null;
        }
        return BRANCH_TARGETS.stream()
                .filter(t -> t.publication().equalsIgnoreCase(publication))
                .findFirst()
                .orElse(null);
    }

    private static String normalizeBranch(String branchId) {
        if (branchId == null) {
            return "";
        }
        return branchId.trim().replaceFirst("^CN0+", "CN").toUpperCase(Locale.ROOT);
    }

    private static String conflictTypeLabel(int conflictType) {
        return switch (conflictType) {
            case 1 -> "Cập nhật xung đột (Update)";
            case 2, 3, 4 -> "Xóa / cập nhật xung đột";
            case 5 -> "Lỗi chèn trùng khóa (Insert)";
            case 6 -> "Lỗi cập nhật ràng buộc";
            default -> "Xung đột #" + conflictType;
        };
    }

    private static String formatCustomerRow(String name, String phone, String address) {
        if (name == null && phone == null && address == null) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        if (name != null) {
            parts.add(name);
        }
        if (phone != null) {
            parts.add(phone);
        }
        if (address != null) {
            parts.add(address);
        }
        return String.join(" · ", parts);
    }

    private static LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toLocalDateTime();
    }

    private static String trimError(String message) {
        if (message == null) {
            return "";
        }
        String trimmed = message.trim();
        return trimmed.length() > 160 ? trimmed.substring(0, 160) : trimmed;
    }

    private record BlockedResult(int sessionId, long durationMs) {
    }

    private record BlockingSnapshot(
            int sessionId, int blockingSessionId, String waitType, int waitTimeMs, String waitResource) {
    }
}
