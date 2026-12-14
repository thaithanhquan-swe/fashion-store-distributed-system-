package com.fashionstore.backend.service;

import com.fashionstore.backend.dto.response.SitePingResponse;
import com.fashionstore.backend.dto.response.SiteResponse;
import com.fashionstore.backend.dto.response.SiteScheduleResponse;
import com.fashionstore.backend.dto.response.SiteSummaryResponse;
import com.fashionstore.backend.dto.response.SiteSyncAllResponse;
import com.fashionstore.backend.dto.response.SiteSyncAllResponse.SiteSyncItemResult;
import com.fashionstore.backend.dto.response.SiteSyncLogResponse;
import com.fashionstore.backend.dto.response.SiteSyncResponse;
import com.fashionstore.backend.exception.AppException;
import com.fashionstore.backend.exception.ErrorCode;
import jakarta.annotation.PreDestroy;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

// Giám sát các node phân tán bằng linked server và metadata của Merge Replication.
// Chạy được ở cả Central và site: node không đọc được metadata replication
// (máy site không có database `distribution`) sẽ trả null cho pending/lastSyncAt
// thay vì báo lỗi, để trang giám sát vẫn hiển thị được tình trạng kết nối.
@Service
@Slf4j
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class SiteService {

    static final int SLOW_MS = 300;
    static final int PING_TIMEOUT_SECONDS = 3;
    static final int TCP_PRECHECK_TIMEOUT_MS = 600;
    static final long CACHE_TTL_NANOS = TimeUnit.SECONDS.toNanos(10);
    static final long SYNC_WAIT_TIMEOUT_MILLIS = TimeUnit.SECONDS.toMillis(25);
    static final long SYNC_POLL_INTERVAL_MILLIS = 400L;
    static final int SESSION_STATUS_SUCCEEDED = 2;
    static final int SESSION_STATUS_IDLE = 4;
    static final int SESSION_STATUS_FAILED = 6;
    static final String CENTRAL = "CENTRAL";
    static final String STATUS_ONLINE = "ONLINE";
    static final String STATUS_DEGRADED = "DEGRADED";
    static final String STATUS_OFFLINE = "OFFLINE";

    // 3 site cố định theo quy ước linked server + publication của dự án.
    static final List<SiteDefinition> KNOWN_SITES = List.of(
            new SiteDefinition("SITE_Q1", "Site Quận 1", "CN1", "Pub_Fashion_Store_Q1"),
            new SiteDefinition("SITE_Q7", "Site Quận 7", "CN2", "Pub_Fashion_Store_Q7"),
            new SiteDefinition("SITE_THUDUC", "Site Thủ Đức", "CN3", "Pub_Fashion_Store_ThuDuc"));

    DataSource dataSource;

    ExecutorService pingExecutor = Executors.newCachedThreadPool();

    AtomicReference<CachedSites> cachedSites = new AtomicReference<>();

    @PreDestroy
    void shutdown() {
        pingExecutor.shutdownNow();
    }

    // ---------------------------------------------------------------- danh sách

    public List<SiteResponse> getSites() {
        return loadOrGetCachedSites().sites();
    }

    private CachedSites loadOrGetCachedSites() {
        CachedSites cache = cachedSites.get();
        if (cache != null && System.nanoTime() < cache.expiresAtNanos()) {
            return cache;
        }
        synchronized (this) {
            cache = cachedSites.get();
            if (cache != null && System.nanoTime() < cache.expiresAtNanos()) {
                return cache;
            }
            CachedSites fresh = loadSitesWithRole();
            cachedSites.set(fresh);
            return fresh;
        }
    }

    public SiteSummaryResponse getSummary(String branchId) {
        CachedSites cached = loadOrGetCachedSites();
        List<SiteResponse> sites = cached.sites();
        String branch = normalizeBranch(branchId);
        List<SiteResponse> relevant = sites.stream()
                .filter(site -> branch == null
                        || "central".equals(site.kind())
                        || branch.equals(normalizeBranch(site.branchId())))
                .toList();

        int offline = (int) relevant.stream().filter(s -> STATUS_OFFLINE.equals(s.status())).count();
        int degraded = (int) relevant.stream().filter(s -> STATUS_DEGRADED.equals(s.status())).count();
        int pending = relevant.stream()
                .map(SiteResponse::pending)
                .filter(value -> value != null)
                .mapToInt(Integer::intValue)
                .sum();
        String status = offline > 0 ? STATUS_OFFLINE : degraded > 0 ? STATUS_DEGRADED : STATUS_ONLINE;
        LocalDateTime lastSyncAt = relevant.stream()
                .filter(site -> "branch".equals(site.kind()))
                .map(SiteResponse::lastSyncAt)
                .filter(Objects::nonNull)
                .max(LocalDateTime::compareTo)
                .orElse(null);
        return new SiteSummaryResponse(status, offline, degraded, pending, cached.centralRole(), lastSyncAt);
    }

    public SitePingResponse pingSite(String siteId) {
        SiteNode node = findNode(siteId);
        cachedSites.set(null);
        PingResult ping = pingWithTimeout(node);
        return new SitePingResponse(ping.ok(), ping.latencyMs());
    }

    // ---------------------------------------------------------------- đồng bộ

    public SiteSyncResponse syncSite(String siteId) {
        SiteNode node = findNode(siteId);
        if ("central".equals(node.kind())) {
            throw new AppException(ErrorCode.SITE_CANNOT_SYNC);
        }
        cachedSites.set(null);
        PingResult ping = pingWithTimeout(node);
        if (!ping.ok()) {
            throw new AppException(ErrorCode.SITE_UNREACHABLE);
        }
        try {
            return syncNode(node, isCentralRole());
        } finally {
            cachedSites.set(null);
        }
    }

    public SiteScheduleResponse toggleSchedule(String siteId, boolean enabled) {
        if (!isCentralRole()) {
            throw new AppException(ErrorCode.DISTRIBUTED_CENTRAL_ONLY);
        }
        SiteNode node = findNode(siteId);
        if ("central".equals(node.kind()) || node.publication() == null) {
            throw new AppException(ErrorCode.SITE_CANNOT_SYNC);
        }
        cachedSites.set(null);
        try (Connection connection = dataSource.getConnection()) {
            AgentInfo agent = readAgents(connection).stream()
                    .filter(item -> node.publication().equalsIgnoreCase(item.publication()))
                    .findFirst()
                    .orElse(null);
            if (agent == null) {
                throw new AppException(ErrorCode.SITE_SYNC_FAILED);
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "EXEC msdb.dbo.sp_update_job @job_id = ?, @enabled = ?")) {
                statement.setString(1, agent.jobId());
                statement.setInt(2, enabled ? 1 : 0);
                statement.execute();
            }
            String msg = enabled
                    ? "Đã bật lại đồng bộ tự động (Merge Agent)"
                    : "Đã tạm dừng đồng bộ tự động (để test Conflict / Offline)";
            return new SiteScheduleResponse(node.siteId(), node.publication(), enabled, msg);
        } catch (SQLException exception) {
            log.error("Không thay đổi được trạng thái job đồng bộ cho {}", node.siteId(), exception);
            throw new AppException(ErrorCode.SITE_SYNC_FAILED);
        }
    }

    public SiteSyncAllResponse syncAllSites() {
        cachedSites.set(null);
        Environment environment;
        try {
            environment = readEnvironment();
        } catch (SQLException exception) {
            log.error("Không đọc được môi trường site", exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }

        boolean centralRole = environment.centralRole();
        List<SiteNode> branchNodes = buildNodes(environment, centralRole).stream()
                .filter(node -> "branch".equals(node.kind()))
                .toList();

        List<Future<SiteSyncItemResult>> futures = branchNodes.stream()
                .map(node -> pingExecutor.submit(() -> syncOneSafely(node, centralRole)))
                .toList();

        List<SiteSyncItemResult> results = new ArrayList<>(branchNodes.size());
        for (int i = 0; i < branchNodes.size(); i++) {
            SiteNode node = branchNodes.get(i);
            results.add(awaitSyncItem(node, futures.get(i)));
        }

        cachedSites.set(null);
        int succeeded = (int) results.stream().filter(SiteSyncItemResult::ok).count();
        int failed = results.size() - succeeded;
        return new SiteSyncAllResponse(LocalDateTime.now(), results.size(), succeeded, failed, results);
    }

    private SiteSyncItemResult syncOneSafely(SiteNode node, boolean centralRole) {
        try {
            PingResult ping = pingNow(node);
            if (!ping.ok()) {
                return new SiteSyncItemResult(
                        node.siteId(), node.name(), false, false, false, 0, LocalDateTime.now(),
                        ErrorCode.SITE_UNREACHABLE.getMessage());
            }
            SiteSyncResponse res = syncNode(node, centralRole);
            String msg;
            if (res.alreadyRunning()) {
                msg = "Đang đồng bộ";
            } else if (res.started()) {
                msg = res.records() > 0
                        ? String.format("Đã kích hoạt đồng bộ (%d thay đổi)", res.records())
                        : "Đã kích hoạt đồng bộ";
            } else {
                msg = res.records() > 0
                        ? String.format("Đã đồng bộ %d thay đổi", res.records())
                        : "Đã đồng bộ xong";
            }
            return new SiteSyncItemResult(
                    node.siteId(),
                    node.name(),
                    true,
                    res.started(),
                    res.alreadyRunning(),
                    res.records(),
                    res.syncedAt(),
                    msg);
        } catch (AppException exception) {
            return new SiteSyncItemResult(
                    node.siteId(), node.name(), false, false, false, 0, LocalDateTime.now(),
                    exception.getMessage());
        } catch (RuntimeException exception) {
            log.error("Đồng bộ site {} thất bại", node.siteId(), exception);
            return new SiteSyncItemResult(
                    node.siteId(), node.name(), false, false, false, 0, LocalDateTime.now(),
                    ErrorCode.SITE_SYNC_FAILED.getMessage());
        }
    }

    private SiteSyncItemResult awaitSyncItem(SiteNode node, Future<SiteSyncItemResult> future) {
        try {
            return future.get(35, TimeUnit.SECONDS);
        } catch (TimeoutException exception) {
            future.cancel(true);
            return new SiteSyncItemResult(
                    node.siteId(), node.name(), false, false, false, 0, LocalDateTime.now(),
                    "Hết thời gian chờ đồng bộ");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return new SiteSyncItemResult(
                    node.siteId(), node.name(), false, false, false, 0, LocalDateTime.now(),
                    "Bị gián đoạn khi đồng bộ");
        } catch (ExecutionException exception) {
            return new SiteSyncItemResult(
                    node.siteId(), node.name(), false, false, false, 0, LocalDateTime.now(),
                    ErrorCode.SITE_SYNC_FAILED.getMessage());
        }
    }

    private SiteSyncResponse syncNode(SiteNode node, boolean centralRole) {
        if (centralRole) {
            return startMergeAgent(node);
        }
        return runLocalSync(node);
    }

    // Central: khởi động job Merge Agent của đúng publication/site và chờ hoàn tất
    // để dữ liệu (hóa đơn, tồn kho, khách hàng) có mặt ngay trên Central trước khi trả về.
    private SiteSyncResponse startMergeAgent(SiteNode node) {
        try (Connection connection = dataSource.getConnection()) {
            AgentInfo agent = readAgents(connection).stream()
                    .filter(item -> node.publication() != null
                            && node.publication().equalsIgnoreCase(item.publication()))
                    .findFirst()
                    .orElse(null);
            if (agent == null) {
                throw new AppException(ErrorCode.SITE_SYNC_FAILED);
            }

            int pending = 0;
            try {
                pending = readPendingByPublication(connection).getOrDefault(node.publication(), 0);
            } catch (SQLException exception) {
                log.debug("Không đọc được số thay đổi chờ cho {}: {}", node.siteId(), exception.getMessage());
            }

            int beforeSessionId = readLatestSession(connection, agent.name())
                    .map(Session::sessionId)
                    .orElse(0);
            JobActivity beforeActivity = readLatestJobActivity(connection, agent.jobId());
            boolean alreadyRunning = startAgentJob(connection, agent.jobId());
            return waitForMergeAgentCompletion(
                    connection, node, agent, beforeSessionId, beforeActivity, alreadyRunning, pending);
        } catch (SQLException exception) {
            log.error("Không khởi động được Merge Agent cho {}", node.siteId(), exception);
            throw new AppException(ErrorCode.SITE_SYNC_FAILED);
        }
    }

    private boolean startAgentJob(Connection connection, String jobId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "EXEC msdb.dbo.sp_start_job @job_id = ?")) {
            statement.setString(1, jobId);
            statement.execute();
            return false;
        } catch (SQLException exception) {
            if (isJobAlreadyRunning(exception)) {
                return true;
            }
            throw exception;
        }
    }

    private SiteSyncResponse waitForMergeAgentCompletion(
            Connection connection,
            SiteNode node,
            AgentInfo agent,
            int initialBeforeSessionId,
            JobActivity initialBeforeActivity,
            boolean initialAlreadyRunning,
            int pending) throws SQLException {
        int beforeSessionId = initialBeforeSessionId;
        JobActivity beforeActivity = initialBeforeActivity;
        boolean alreadyRunning = initialAlreadyRunning;
        boolean retriggeredAfterInFlight = false;
        long startedNanos = System.nanoTime();
        long deadlineNanos = startedNanos + TimeUnit.MILLISECONDS.toNanos(SYNC_WAIT_TIMEOUT_MILLIS);

        while (System.nanoTime() < deadlineNanos) {
            try {
                Thread.sleep(SYNC_POLL_INTERVAL_MILLIS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return new SiteSyncResponse(pending, true, alreadyRunning, LocalDateTime.now());
            }

            Session latest = readLatestSession(connection, agent.name()).orElse(null);
            JobActivity activity = readLatestJobActivity(connection, agent.jobId());

            if (!alreadyRunning) {
                if (latest != null && latest.sessionId() > beforeSessionId) {
                    if (isSessionFailed(latest)) {
                        log.error("Merge Agent cho {} thất bại: {}", node.siteId(), latest.lastMessage());
                        throw new AppException(ErrorCode.SITE_SYNC_FAILED);
                    }
                    if (isSessionCompleted(latest)) {
                        return new SiteSyncResponse(
                                sessionRecords(latest),
                                false,
                                false,
                                latest.endTime() != null ? latest.endTime() : LocalDateTime.now());
                    }
                }
                if (hasNewCompletedJobRun(beforeActivity, activity)) {
                    Session finalSession = readLatestSession(connection, agent.name()).orElse(latest);
                    if (finalSession != null && finalSession.sessionId() > beforeSessionId) {
                        if (isSessionFailed(finalSession)) {
                            log.error("Merge Agent cho {} thất bại: {}", node.siteId(), finalSession.lastMessage());
                            throw new AppException(ErrorCode.SITE_SYNC_FAILED);
                        }
                        return new SiteSyncResponse(
                                sessionRecords(finalSession),
                                false,
                                false,
                                finalSession.endTime() != null ? finalSession.endTime() : LocalDateTime.now());
                    }
                    return new SiteSyncResponse(pending, false, false, LocalDateTime.now());
                }
                continue;
            }

            // Job đang chạy sẵn khi bấm đồng bộ: chờ phiên đang chạy kết thúc,
            // sau đó kích hoạt thêm 1 lượt mới để chắc chắn lấy đủ hóa đơn vừa tạo.
            if (activity != null && !activity.running()) {
                if (!retriggeredAfterInFlight) {
                    beforeSessionId = latest != null ? Math.max(beforeSessionId, latest.sessionId()) : beforeSessionId;
                    beforeActivity = activity;
                    retriggeredAfterInFlight = true;
                    alreadyRunning = startAgentJob(connection, agent.jobId());
                    continue;
                }
                int records = (latest != null && latest.sessionId() > beforeSessionId)
                        ? sessionRecords(latest)
                        : pending;
                return new SiteSyncResponse(records, false, false, LocalDateTime.now());
            }

            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            if (activity == null && elapsedMillis >= 1500L && latest != null && isSessionCompleted(latest)) {
                return new SiteSyncResponse(
                        sessionRecords(latest),
                        false,
                        false,
                        latest.endTime() != null ? latest.endTime() : LocalDateTime.now());
            }
        }

        return new SiteSyncResponse(pending, true, alreadyRunning, LocalDateTime.now());
    }

    private java.util.Optional<Session> readLatestSession(Connection connection, String agentName) {
        try {
            return readSessions(connection, agentName).stream()
                    .max(Comparator.comparingInt(Session::sessionId));
        } catch (SQLException exception) {
            log.debug("Không đọc được phiên Merge Agent mới nhất cho {}: {}", agentName, exception.getMessage());
            return java.util.Optional.empty();
        }
    }

    private JobActivity readLatestJobActivity(Connection connection, String jobId) {
        String sql = "SELECT TOP 1 a.start_execution_date, a.stop_execution_date "
                + "FROM msdb.dbo.sysjobactivity a "
                + "WHERE a.job_id = CONVERT(uniqueidentifier, ?) "
                + "AND a.session_id = (SELECT MAX(session_id) FROM msdb.dbo.syssessions) "
                + "ORDER BY a.start_execution_date DESC";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, jobId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return new JobActivity(null, null);
                }
                return new JobActivity(
                        toLocalDateTime(resultSet.getTimestamp("start_execution_date")),
                        toLocalDateTime(resultSet.getTimestamp("stop_execution_date")));
            }
        } catch (SQLException exception) {
            log.debug("Không đọc được trạng thái SQL Agent job {}: {}", jobId, exception.getMessage());
            return null;
        }
    }

    static boolean isSessionCompleted(Session session) {
        return session != null
                && (session.status() == SESSION_STATUS_SUCCEEDED || session.status() == SESSION_STATUS_IDLE);
    }

    static boolean isSessionFailed(Session session) {
        return session != null && session.status() == SESSION_STATUS_FAILED;
    }

    static int sessionRecords(Session session) {
        if (session == null) {
            return 0;
        }
        return Math.max(0, session.uploadedCommands() + session.downloadedCommands());
    }

    static boolean hasNewCompletedJobRun(JobActivity before, JobActivity current) {
        if (current == null || current.startDate() == null || current.stopDate() == null) {
            return false;
        }
        if (before == null || before.startDate() == null) {
            return true;
        }
        if (current.startDate().isAfter(before.startDate())) {
            return true;
        }
        return before.stopDate() != null && current.stopDate().isAfter(before.stopDate());
    }

    private static boolean isJobAlreadyRunning(SQLException exception) {
        if (exception.getErrorCode() == 22022) {
            return true;
        }
        String message = exception.getMessage();
        return message != null && message.toLowerCase(Locale.ROOT).contains("already running");
    }

    // Site: chạy đồng bộ thủ công qua linked server CENTRAL (fallback của Merge Replication).
    private SiteSyncResponse runLocalSync(SiteNode node) {
        if (!node.local()) {
            throw new AppException(ErrorCode.SITE_NOT_FOUND);
        }
        SiteNode central = new SiteNode(CENTRAL, "Central", "central", null, null, CENTRAL, null, false);
        if (!pingWithTimeout(central).ok()) {
            throw new AppException(ErrorCode.CENTRAL_UNREACHABLE);
        }
        try (Connection connection = dataSource.getConnection()) {
            int records = 0;
            try {
                records = countInvoicesWaitingAtCentral(connection);
            } catch (SQLException exception) {
                // Chỉ là số liệu hiển thị; không chặn đồng bộ nếu Central chưa cho đọc chéo.
                log.debug("Không đếm được hóa đơn chờ tại Central: {}", exception.getMessage());
            }
            try (Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(30);
                statement.execute("EXEC dbo.sp_DongBoKhachHang");
                statement.execute("EXEC dbo.sp_DongBoNhanVien_TaiKhoan");
                statement.execute("EXEC dbo.sp_DongBoHoaDon");
            }
            return new SiteSyncResponse(records, false, false, LocalDateTime.now());
        } catch (SQLException exception) {
            log.error("Đồng bộ thủ công tại {} thất bại", node.siteId(), exception);
            throw new AppException(ErrorCode.SITE_SYNC_FAILED);
        }
    }

    private int countInvoicesWaitingAtCentral(Connection connection) throws SQLException {
        String sql = "SELECT COUNT(*) FROM dbo.HoaDon h "
                + "WHERE NOT EXISTS (SELECT 1 FROM [CENTRAL].[Fashion_Central].[dbo].[HoaDon] c "
                + "WHERE c.MaHoaDon = h.MaHoaDon)";
        try (Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery(sql)) {
            return resultSet.next() ? resultSet.getInt(1) : 0;
        }
    }

    // ---------------------------------------------------------------- nhật ký

    public List<SiteSyncLogResponse> getSyncLog(int limit) {
        if (!isCentralRole()) {
            return List.of();
        }
        int safeLimit = Math.max(1, Math.min(limit, 100));
        try (Connection connection = dataSource.getConnection()) {
            List<SiteSyncLogResponse> entries = new ArrayList<>();
            for (AgentInfo agent : readAgents(connection)) {
                String siteId = siteIdOf(agent.publication());
                for (Session session : readSessions(connection, agent.name())) {
                    LocalDateTime at = session.endTime() != null ? session.endTime() : session.startTime();
                    if (at == null) {
                        continue;
                    }
                    String result = session.status() == 6 ? "FAILED"
                            : session.status() == 5 ? "RETRY" : "OK";
                    boolean hasIssue = !"OK".equals(result);
                    entries.add(new SiteSyncLogResponse(
                            siteId + "-" + session.sessionId(),
                            at,
                            siteId,
                            "Tự động",
                            session.uploadedCommands() + session.downloadedCommands(),
                            session.durationSeconds() * 1000L,
                            result,
                            hasIssue ? trimMessage(session.lastMessage()) : ""));
                }
            }
            return entries.stream()
                    .sorted(Comparator.comparing(SiteSyncLogResponse::at).reversed())
                    .limit(safeLimit)
                    .toList();
        } catch (SQLException exception) {
            log.debug("Không đọc được nhật ký replication: {}", exception.getMessage());
            return List.of();
        }
    }

    // ---------------------------------------------------------------- dữ liệu nền

    private CachedSites loadSitesWithRole() {
        Environment environment;
        try {
            environment = readEnvironment();
        } catch (SQLException exception) {
            log.error("Không đọc được môi trường site", exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }

        boolean centralRole = environment.centralRole();
        List<SiteNode> nodes = buildNodes(environment, centralRole);
        Monitoring monitoring = centralRole ? loadMonitoring() : Monitoring.unavailable();

        List<Future<PingResult>> pings = nodes.stream()
                .map(node -> pingExecutor.submit(() -> pingNow(node)))
                .toList();

        List<SiteResponse> sites = new ArrayList<>(nodes.size());
        for (int index = 0; index < nodes.size(); index++) {
            SiteNode node = nodes.get(index);
            PingResult ping = awaitPing(pings.get(index));
            Integer pending = null;
            LocalDateTime lastSyncAt = null;
            Boolean autoSyncEnabled = null;
            if (monitoring.available() && node.publication() != null) {
                if (monitoring.pendingByPublication() != null) {
                    pending = monitoring.pendingByPublication().getOrDefault(node.publication(), 0);
                }
                Session latest = monitoring.latestByPublication().get(node.publication());
                lastSyncAt = latest == null ? null : latest.endTime() != null ? latest.endTime() : latest.startTime();
                autoSyncEnabled = monitoring.enabledByPublication().get(node.publication());
            }

            String status = !ping.ok() ? STATUS_OFFLINE
                    : ping.latencyMs() != null && ping.latencyMs() >= SLOW_MS ? STATUS_DEGRADED : STATUS_ONLINE;
            Integer pendingValue = "central".equals(node.kind()) ? Integer.valueOf(0) : pending;
            sites.add(new SiteResponse(
                    node.siteId(),
                    node.name(),
                    node.kind(),
                    node.branchId(),
                    node.host(),
                    status,
                    ping.ok() ? ping.latencyMs() : null,
                    lastSyncAt,
                    pendingValue,
                    autoSyncEnabled));
        }

        // Central hiển thị lần tổng hợp gần nhất = lần đồng bộ mới nhất của các site.
        LocalDateTime centralLastSync = sites.stream()
                .filter(site -> "branch".equals(site.kind()))
                .map(SiteResponse::lastSyncAt)
                .filter(value -> value != null)
                .max(LocalDateTime::compareTo)
                .orElse(null);
        List<SiteResponse> result = sites.stream()
                .map(site -> "central".equals(site.kind())
                        ? new SiteResponse(site.siteId(), site.name(), site.kind(), site.branchId(), site.host(),
                                site.status(), site.latencyMs(), centralLastSync, 0, null)
                        : site)
                .toList();
        return new CachedSites(System.nanoTime() + CACHE_TTL_NANOS, centralRole, result);
    }

    private List<SiteNode> buildNodes(Environment environment, boolean centralRole) {
        List<SiteNode> nodes = new ArrayList<>();
        if (centralRole) {
            nodes.add(new SiteNode(CENTRAL, "Central", "central", null, environment.serverName(), null, null, true));
            for (SiteDefinition definition : KNOWN_SITES) {
                String host = environment.linkedServers().get(definition.siteId());
                if (host != null) {
                    nodes.add(new SiteNode(definition.siteId(), definition.name(), "branch", definition.branchId(),
                            host, definition.siteId(), definition.publication(), false));
                }
            }
            return nodes;
        }

        // Máy site: chỉ thấy chính nó và Central.
        SiteDefinition localDefinition = KNOWN_SITES.stream()
                .filter(definition -> definition.branchId().equals(environment.localBranch()))
                .findFirst()
                .orElse(null);
        if (localDefinition == null) {
            nodes.add(new SiteNode("LOCAL", "Site cục bộ", "branch", environment.localBranch(),
                    environment.serverName(), null, null, true));
        } else {
            nodes.add(new SiteNode(localDefinition.siteId(), localDefinition.name(), "branch",
                    localDefinition.branchId(), environment.serverName(), localDefinition.siteId(),
                    localDefinition.publication(), true));
        }

        String centralHost = environment.linkedServers().get(CENTRAL);
        if (centralHost != null) {
            nodes.add(new SiteNode(CENTRAL, "Central", "central", null, centralHost, CENTRAL, null, false));
        }
        return nodes;
    }

    private SiteNode findNode(String siteId) {
        String normalized = siteId == null ? "" : siteId.trim().toUpperCase(Locale.ROOT);
        return getNodes().stream()
                .filter(node -> node.siteId().equalsIgnoreCase(normalized))
                .findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.SITE_NOT_FOUND));
    }

    private List<SiteNode> getNodes() {
        try {
            Environment environment = readEnvironment();
            return buildNodes(environment, environment.centralRole());
        } catch (SQLException exception) {
            log.error("Không đọc được môi trường site", exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }
    }

    private Environment readEnvironment() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            String databaseName = readString(connection, "SELECT DB_NAME()");
            String serverName = readString(connection, "SELECT CAST(SERVERPROPERTY('ServerName') AS nvarchar(128))");
            String localBranch = null;
            try {
                localBranch = readString(connection, "SELECT TOP (1) MaChiNhanh FROM dbo.ChiNhanh");
            } catch (SQLException exception) {
                log.debug("Không đọc được chi nhánh cục bộ: {}", exception.getMessage());
            }

            Map<String, String> linkedServers = new LinkedHashMap<>();
            try (Statement statement = connection.createStatement();
                    ResultSet resultSet = statement.executeQuery(
                            "SELECT name, ISNULL(data_source, '') FROM sys.servers WHERE is_linked = 1")) {
                while (resultSet.next()) {
                    linkedServers.put(resultSet.getString(1), resultSet.getString(2));
                }
            }

            boolean centralRole = databaseName != null
                    && databaseName.toLowerCase(Locale.ROOT).contains("central");
            return new Environment(centralRole, serverName, normalizeBranch(localBranch), linkedServers);
        }
    }

    private String readString(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery(sql)) {
            return resultSet.next() ? resultSet.getString(1) : null;
        }
    }

    // ---------------------------------------------------------------- ping

    private PingResult pingWithTimeout(SiteNode node) {
        Future<PingResult> future = pingExecutor.submit(() -> pingNow(node));
        return awaitPing(future);
    }

    private PingResult awaitPing(Future<PingResult> future) {
        try {
            return future.get(PING_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException exception) {
            future.cancel(true);
            return new PingResult(false, null);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return new PingResult(false, null);
        } catch (ExecutionException exception) {
            log.debug("Ping site thất bại: {}", exception.getCause() == null ? exception.getMessage()
                    : exception.getCause().getMessage());
            return new PingResult(false, null);
        }
    }

    private PingResult pingNow(SiteNode node) {
        long startedAt = System.nanoTime();
        if (!node.local() && !isTcpReachableIfPortSpecified(node.host())) {
            return new PingResult(false, null);
        }
        try (Connection connection = dataSource.getConnection()) {
            if (node.local()) {
                readString(connection, "SELECT 1");
            } else if (node.linkedServer() != null && node.linkedServer().matches("[A-Za-z0-9_]+")) {
                try (Statement statement = connection.createStatement()) {
                    statement.setQueryTimeout(2);
                    statement.execute("EXEC master.dbo.sp_testlinkedserver N'" + node.linkedServer() + "'");
                }
            } else {
                return new PingResult(false, null);
            }
            int latencyMs = (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt));
            return new PingResult(true, latencyMs);
        } catch (SQLException exception) {
            log.debug("Ping {} thất bại: {}", node.siteId(), exception.getMessage());
            return new PingResult(false, null);
        }
    }

    // Nếu data_source có dạng "<host>,<port>" thì kiểm tra TCP nhanh trước khi gọi sp_testlinkedserver
    // để tránh chờ timeout lâu của OLE DB khi máy site đang tắt.
    private boolean isTcpReachableIfPortSpecified(String dataSourceHost) {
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
            socket.connect(new InetSocketAddress(host, port), TCP_PRECHECK_TIMEOUT_MS);
            return true;
        } catch (IOException exception) {
            log.debug("TCP {}:{} không phản hồi: {}", host, port, exception.getMessage());
            return false;
        }
    }

    // ---------------------------------------------------------------- replication metadata

    private Monitoring loadMonitoring() {
        try (Connection connection = dataSource.getConnection()) {
            List<AgentInfo> agents = readAgents(connection);
            Map<String, Session> latestByPublication = new HashMap<>();
            Map<String, Boolean> enabledByPublication = new HashMap<>();
            for (AgentInfo agent : agents) {
                enabledByPublication.put(agent.publication(), agent.enabled());
                Session latest = readSessions(connection, agent.name()).stream()
                        .max(Comparator.comparing(Session::startTime,
                                Comparator.nullsFirst(Comparator.naturalOrder())))
                        .orElse(null);
                if (latest != null) {
                    latestByPublication.put(agent.publication(), latest);
                }
            }
            Map<String, Integer> pending = null;
            try {
                pending = readPendingByPublication(connection);
            } catch (SQLException exception) {
                // Thiếu quyền đọc số thay đổi chờ không nên làm mất luôn lần đồng bộ gần nhất.
                log.debug("Không đọc được số thay đổi chờ: {}", exception.getMessage());
            }
            return new Monitoring(true, latestByPublication, enabledByPublication, pending);
        } catch (SQLException exception) {
            log.debug("Không đọc được metadata replication: {}", exception.getMessage());
            return Monitoring.unavailable();
        }
    }

    private List<AgentInfo> readAgents(Connection connection) throws SQLException {
        String sql = "SELECT a.name, a.publication, a.publisher_db, "
                + "CONVERT(varchar(36), CONVERT(uniqueidentifier, a.job_id)) AS job_id, "
                + "ISNULL(j.enabled, 1) AS job_enabled "
                + "FROM distribution.dbo.MSmerge_agents a "
                + "LEFT JOIN msdb.dbo.sysjobs j ON a.job_id = j.job_id "
                + "WHERE a.local_job = 1";
        List<AgentInfo> agents = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery(sql)) {
            while (resultSet.next()) {
                agents.add(new AgentInfo(
                        resultSet.getString("name"),
                        resultSet.getString("publication"),
                        resultSet.getString("publisher_db"),
                        resultSet.getString("job_id"),
                        resultSet.getInt("job_enabled") == 1));
            }
        }
        return agents;
    }

    // sp_replmonitorhelpmergesession mặc định chỉ trả phiên "retry hoặc thành công";
    // gọi thêm @session_type = 0 để nhật ký có cả các phiên thất bại.
    private List<Session> readSessions(Connection connection, String agentName) throws SQLException {
        Map<Integer, Session> sessions = new LinkedHashMap<>();
        for (int sessionType : new int[] {1, 0}) {
            for (Session session : readSessions(connection, agentName, sessionType)) {
                sessions.putIfAbsent(session.sessionId(), session);
            }
        }
        return new ArrayList<>(sessions.values());
    }

    private List<Session> readSessions(Connection connection, String agentName, int sessionType)
            throws SQLException {
        String sql = "EXEC distribution.dbo.sp_replmonitorhelpmergesession "
                + "@agent_name = ?, @hours = -1, @session_type = ?";
        List<Session> sessions = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, agentName);
            statement.setInt(2, sessionType);
            try (ResultSet resultSet = firstResultSet(statement)) {
                if (resultSet == null) {
                    return sessions;
                }
                while (resultSet.next()) {
                    sessions.add(new Session(
                            resultSet.getInt("Session_id"),
                            resultSet.getInt("Status"),
                            toLocalDateTime(resultSet.getTimestamp("StartTime")),
                            toLocalDateTime(resultSet.getTimestamp("EndTime")),
                            resultSet.getInt("Duration"),
                            resultSet.getInt("UploadedCommands"),
                            resultSet.getInt("DownloadedCommands"),
                            resultSet.getString("LastMessage")));
                }
            }
        }
        return sessions;
    }

    private Map<String, Integer> readPendingByPublication(Connection connection) throws SQLException {
        Map<String, Integer> pending = new HashMap<>();
        List<AgentInfo> agents = readAgents(connection);
        String publisherDb = agents.stream()
                .map(AgentInfo::publisherDb)
                .filter(value -> value != null && !value.isBlank())
                .findFirst()
                .orElse(null);
        if (publisherDb == null) {
            return pending;
        }

        String originalCatalog = connection.getCatalog();
        try {
            connection.setCatalog(publisherDb);
            try (Statement statement = connection.createStatement();
                    ResultSet resultSet = statement.executeQuery("EXEC sp_showpendingchanges")) {
                while (resultSet.next()) {
                    String publication = resultSet.getString("pub_name");
                    int count = resultSet.getInt("pending_deletes") + resultSet.getInt("pending_ins_and_upd");
                    pending.merge(publication, count, Integer::sum);
                }
            }
        } finally {
            try {
                connection.setCatalog(originalCatalog);
            } catch (SQLException exception) {
                log.debug("Không khôi phục được catalog: {}", exception.getMessage());
            }
        }
        return pending;
    }

    private ResultSet firstResultSet(PreparedStatement statement) throws SQLException {
        boolean hasResultSet = statement.execute();
        while (true) {
            if (hasResultSet) {
                return statement.getResultSet();
            }
            if (statement.getUpdateCount() == -1) {
                return null;
            }
            hasResultSet = statement.getMoreResults();
        }
    }

    private boolean isCentralRole() {
        try (Connection connection = dataSource.getConnection()) {
            String databaseName = readString(connection, "SELECT DB_NAME()");
            return databaseName != null && databaseName.toLowerCase(Locale.ROOT).contains("central");
        } catch (SQLException exception) {
            log.error("Không đọc được tên database hiện tại", exception);
            throw new AppException(ErrorCode.SITE_MONITORING_FAILED);
        }
    }

    private String siteIdOf(String publication) {
        return KNOWN_SITES.stream()
                .filter(definition -> definition.publication().equalsIgnoreCase(publication))
                .map(SiteDefinition::siteId)
                .findFirst()
                .orElse(publication);
    }

    private static String normalizeBranch(String branchId) {
        if (branchId == null || branchId.isBlank()) {
            return null;
        }
        return branchId.trim().replaceFirst("^CN0+", "CN").toUpperCase(Locale.ROOT);
    }

    private static LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toLocalDateTime();
    }

    private static String trimMessage(String message) {
        if (message == null) {
            return "";
        }
        String trimmed = message.trim();
        return trimmed.length() > 300 ? trimmed.substring(0, 300) : trimmed;
    }

    private record SiteDefinition(String siteId, String name, String branchId, String publication) {
    }

    private record SiteNode(
            String siteId,
            String name,
            String kind,
            String branchId,
            String host,
            String linkedServer,
            String publication,
            boolean local) {
    }

    private record Environment(
            boolean centralRole,
            String serverName,
            String localBranch,
            Map<String, String> linkedServers) {
    }

    private record AgentInfo(String name, String publication, String publisherDb, String jobId, boolean enabled) {
    }

    record Session(
            int sessionId,
            int status,
            LocalDateTime startTime,
            LocalDateTime endTime,
            int durationSeconds,
            int uploadedCommands,
            int downloadedCommands,
            String lastMessage) {
    }

    record JobActivity(LocalDateTime startDate, LocalDateTime stopDate) {
        boolean running() {
            return startDate != null && stopDate == null;
        }
    }

    private record Monitoring(
            boolean available,
            Map<String, Session> latestByPublication,
            Map<String, Boolean> enabledByPublication,
            Map<String, Integer> pendingByPublication) {

        static Monitoring unavailable() {
            return new Monitoring(false, Map.of(), Map.of(), null);
        }
    }

    private record PingResult(boolean ok, Integer latencyMs) {
    }

    private record CachedSites(long expiresAtNanos, boolean centralRole, List<SiteResponse> sites) {
    }
}
