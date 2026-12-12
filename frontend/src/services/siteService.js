import { buildQuery, client } from '../api/client'

// Trạng thái các site của hệ thống phân tán: Central và ba chi nhánh.
// Dữ liệu lấy từ API backend (ping linked server + metadata Merge Replication).
//
// Mỗi chi nhánh ghi dữ liệu tại site của mình (hóa đơn, tồn kho, nhân viên) rồi đồng bộ về Central.
// Central nhân bản danh mục dùng chung (sản phẩm, khách hàng, chi nhánh) xuống các site.

export const SITE_STATUS = { ONLINE: 'ONLINE', DEGRADED: 'DEGRADED', OFFLINE: 'OFFLINE' }
export const SITE_STATUS_LABEL = { ONLINE: 'Hoạt động', DEGRADED: 'Chậm', OFFLINE: 'Mất kết nối' }

// Danh sách site kèm trạng thái, độ trễ và số thay đổi đang chờ đồng bộ.
// pending/lastSyncAt có thể null khi backend không đọc được metadata replication.
export async function getSites() {
  return client.get('/api/sites')
}

// Nhật ký đồng bộ gần đây, mới nhất trước.
export async function getSyncLog({ limit = 30 } = {}) {
  return client.get(`/api/sites/sync-log${buildQuery({ limit })}`)
}

// Tóm tắt cho thanh trên cùng. Truyền branchId để chỉ xét Central và site của chi nhánh đó.
export async function getSiteSummary({ branchId = null } = {}) {
  return client.get(`/api/sites/summary${buildQuery({ branchId })}`)
}

// Kiểm tra kết nối tới một site, trả về độ trễ.
export async function pingSite(siteId) {
  return client.post(`/api/sites/${encodeURIComponent(siteId)}/ping`)
}

// Sự kiện thông báo vừa kích hoạt/hoàn tất đồng bộ để Topbar và các trang Central cập nhật cùng lúc.
export const SITES_SYNCED_EVENT = 'fashion-store:sites-synced'
const SITES_SYNCED_STORAGE_KEY = 'fashion-store:sites-synced-at'
const SYNC_SETTLING_UNTIL_KEY = 'fashion-store:sync-settling-until'

function markSyncSettling(durationMs = 20000) {
  try {
    sessionStorage.setItem(SYNC_SETTLING_UNTIL_KEY, String(Date.now() + durationMs))
  } catch {
    // ignore
  }
}

export function isSyncSettling() {
  try {
    const until = Number(sessionStorage.getItem(SYNC_SETTLING_UNTIL_KEY) || 0)
    return until > Date.now()
  } catch {
    return false
  }
}

function emitSitesSynced(detail, stillRunning = false) {
  if (stillRunning) {
    markSyncSettling()
  }
  window.dispatchEvent(new CustomEvent(SITES_SYNCED_EVENT, { detail }))
  try {
    localStorage.setItem(SITES_SYNCED_STORAGE_KEY, JSON.stringify({ at: Date.now(), detail }))
  } catch {
    // ignore
  }
}

// Lắng nghe sự kiện đồng bộ trong cùng tab và giữa nhiều tab mở song song trên cùng trình duyệt.
export function subscribeSitesSynced(handler) {
  const onLocal = (event) => handler(event.detail ?? null)
  const onStorage = (event) => {
    if (event.key !== SITES_SYNCED_STORAGE_KEY || !event.newValue) return
    try {
      const parsed = JSON.parse(event.newValue)
      handler(parsed?.detail ?? null)
    } catch {
      handler(null)
    }
  }
  window.addEventListener(SITES_SYNCED_EVENT, onLocal)
  window.addEventListener('storage', onStorage)
  return () => {
    window.removeEventListener(SITES_SYNCED_EVENT, onLocal)
    window.removeEventListener('storage', onStorage)
  }
}

// Đồng bộ ngay một chi nhánh: khởi động Merge Agent ở Central và chờ hoàn tất
// hoặc chạy procedure đồng bộ thủ công khi backend đang ở máy site.
export async function syncSite(siteId) {
  const result = await client.post(`/api/sites/${encodeURIComponent(siteId)}/sync`)
  emitSitesSynced(
    {
      siteId,
      singleSite: true,
      syncedAt: result?.syncedAt || new Date().toISOString(),
      totalSites: 1,
      succeededSites: 1,
      failedSites: 0,
      ...result,
    },
    Boolean(result?.started || result?.alreadyRunning),
  )
  return result
}

// Đồng bộ tất cả các site chi nhánh cùng lúc và phát sự kiện cập nhật giao diện.
export async function syncAllSites() {
  const result = await client.post('/api/sites/sync-all')
  const stillRunning = (result?.results ?? []).some((item) => item.ok && (item.started || item.alreadyRunning))
  emitSitesSynced(result, stillRunning)
  return result
}

// Bật hoặc tạm dừng lịch đồng bộ tự động (SQL Agent Job) của một site trên Central.
export async function toggleSiteSchedule(siteId, enabled) {
  return client.post(`/api/sites/${encodeURIComponent(siteId)}/schedule${buildQuery({ enabled })}`)
}

// Danh sách xung đột Merge Replication trên Central.
export async function getSiteConflicts({ limit = 30 } = {}) {
  return client.get(`/api/sites/conflicts${buildQuery({ limit })}`)
}

// Kiểm chứng phân mảnh ngang / dẫn xuất & truy vấn phân tán 3 site.
export async function checkFragmentation({ productId = 'SP001' } = {}) {
  return client.get(`/api/sites/fragmentation-check${buildQuery({ productId })}`)
}

// Chuyển tồn kho liên chi nhánh bằng giao dịch phân tán 2PC / MSDTC.
export async function transferStock2PC({ fromBranchId, toBranchId, productId, quantity, simulateRollback = false }) {
  const result = await client.post('/api/sites/transfer-stock', {
    fromBranchId,
    toBranchId,
    productId,
    quantity,
    simulateRollback,
  })
  if (!simulateRollback && result?.committed) {
    emitSitesSynced(
      {
        transfer: true,
        fromSiteId: result.fromSiteId,
        toSiteId: result.toSiteId,
        syncedAt: result.executedAt || new Date().toISOString(),
      },
      false,
    )
  }
  return result
}

// Mô phỏng tranh chấp ghi (blocking/lock) trên TonKho và chụp DMV sys.dm_exec_requests.
export async function runConcurrencyDemo({ branchId, productId, holdSeconds = 5 }) {
  return client.post('/api/sites/concurrency-demo', {
    branchId,
    productId,
    holdSeconds,
  })
}

// 4 Stored Procedure phân tán trên HoaDon (database/distributed-sp.sql):
// 1) sp_DanhSachHoaDon_ToanBo (UNION ALL 3 site)
export async function listDistributedInvoices() {
  return client.get('/api/sites/distributed-invoices')
}

// 2) sp_TimHoaDon @MaHoaDon (tìm xuyên site local -> Q1 -> Q7 -> Thủ Đức)
export async function searchDistributedInvoice(invoiceId) {
  return client.get(`/api/sites/distributed-invoices/search${buildQuery({ invoiceId })}`)
}

// 3) sp_CapNhatHoaDon @MaHoaDon, @TrangThai
export async function updateDistributedInvoiceStatus(invoiceId, status) {
  const result = await client.put(
    `/api/sites/distributed-invoices/${encodeURIComponent(invoiceId)}/status`,
    { status },
  )
  emitSitesSynced({ invoiceAction: 'UPDATE', invoiceId, syncedAt: result?.executedAt || new Date().toISOString() }, false)
  return result
}

// 4) sp_XoaHoaDon @MaHoaDon
export async function deleteDistributedInvoice(invoiceId) {
  const result = await client.delete(`/api/sites/distributed-invoices/${encodeURIComponent(invoiceId)}`)
  emitSitesSynced({ invoiceAction: 'DELETE', invoiceId, syncedAt: result?.executedAt || new Date().toISOString() }, false)
  return result
}
