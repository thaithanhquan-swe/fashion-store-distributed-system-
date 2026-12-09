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

// Đồng bộ ngay một chi nhánh: khởi động Merge Agent ở Central
// hoặc chạy procedure đồng bộ thủ công khi backend đang ở máy site.
export async function syncSite(siteId) {
  return client.post(`/api/sites/${encodeURIComponent(siteId)}/sync`)
}

// Sự kiện thông báo vừa kích hoạt đồng bộ để Topbar và trang Trạng thái Site cập nhật cùng lúc.
export const SITES_SYNCED_EVENT = 'fashion-store:sites-synced'

// Đồng bộ tất cả các site chi nhánh cùng lúc và phát sự kiện cập nhật giao diện.
export async function syncAllSites() {
  const result = await client.post('/api/sites/sync-all')
  window.dispatchEvent(new CustomEvent(SITES_SYNCED_EVENT, { detail: result }))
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
  return client.post('/api/sites/transfer-stock', {
    fromBranchId,
    toBranchId,
    productId,
    quantity,
    simulateRollback,
  })
}

// Mô phỏng tranh chấp ghi (blocking/lock) trên TonKho và chụp DMV sys.dm_exec_requests.
export async function runConcurrencyDemo({ branchId, productId, holdSeconds = 5 }) {
  return client.post('/api/sites/concurrency-demo', {
    branchId,
    productId,
    holdSeconds,
  })
}
