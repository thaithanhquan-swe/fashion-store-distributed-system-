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
