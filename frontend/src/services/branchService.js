import { fetchStoreBranches, isHeadquarters, toStoreBranchMeta } from '../config/branches'
import { client } from '../api'
import { getEmployees } from './employeeService'
import { getInventorySummary, listLowStock } from './inventoryService'
import { getSites } from './siteService'
import { getEmployeeSales, getRevenueSeries, getRevenueSummary } from './statisticsService'

// Dữ liệu chi nhánh lấy từ backend (/api/branches) và trạng thái kết nối thực tế (/api/sites);
// doanh thu, tồn kho, nhân viên được ghép từ các service khác.

const DAYS = 30
const normalizeCode = (id) => (id ?? '').trim().replace(/^CN0+(?=\d)/i, 'CN').toUpperCase()

export const getStoreBranches = fetchStoreBranches

function resolveBranchStatus(active, site) {
  if (active === false) {
    return { status: 'INACTIVE', statusLabel: 'Ngừng hoạt động', statusTone: 'bad' }
  }
  if (site?.status === 'OFFLINE') {
    return { status: 'OFFLINE', statusLabel: 'Mất kết nối', statusTone: 'bad' }
  }
  if (site?.status === 'DEGRADED') {
    return { status: 'DEGRADED', statusLabel: 'Kết nối chậm', statusTone: 'warn' }
  }
  return { status: 'ONLINE', statusLabel: 'Đang hoạt động', statusTone: 'ok' }
}

// Gộp thông tin cơ bản, trạng thái kết nối và số liệu 30 ngày gần nhất của một chi nhánh.
async function buildOverview(branch, info, site) {
  const [employees, revenue, inventory] = await Promise.all([
    getEmployees({ branchId: branch.id }).catch(() => []),
    getRevenueSummary({ branchId: branch.id, days: DAYS }).catch(() => ({ revenue: 0, revenueChangePercent: 0, orders: 0 })),
    getInventorySummary({ branchId: branch.id }).catch(() => ({ lowStock: 0, outOfStock: 0, totalValue: 0 })),
  ])
  const working = (employees ?? []).filter((e) => e.status === 'WORKING')
  const active = info?.active !== undefined ? info.active !== false : branch.active !== false
  const statusInfo = resolveBranchStatus(active, site)

  return {
    branchId: branch.id,
    name: info?.branchName || branch.name,
    short: branch.short,
    address: info?.address ?? branch.address ?? '',
    phone: info?.phoneNumber ?? branch.phoneNumber ?? '',
    active,
    siteStatus: site?.status ?? null,
    ...statusInfo,
    manager: working.find((e) => e.position === 'Quản lý chi nhánh')?.employeeName ?? 'Chưa có quản lý',
    employeeCount: working.length,
    revenue: revenue.revenue ?? 0,
    revenueChangePercent: revenue.revenueChangePercent ?? 0,
    orders: revenue.orders ?? 0,
    lowStock: inventory.lowStock ?? 0,
    outOfStock: inventory.outOfStock ?? 0,
    stockValue: inventory.totalValue ?? 0,
  }
}

// Danh sách các chi nhánh từ DB kèm trạng thái thực tế và số liệu tổng quan.
export async function getBranchList() {
  const [infos, sites] = await Promise.all([
    client.get('/api/branches'),
    getSites().catch(() => []),
  ])
  const stores = (infos ?? []).filter((b) => b?.branchId && !isHeadquarters(b.branchId))
  const siteByBranch = new Map(
    (sites ?? [])
      .filter((s) => s.kind === 'branch' && s.branchId)
      .map((s) => [normalizeCode(s.branchId), s]),
  )

  return Promise.all(
    stores.map((info) => {
      const branch = toStoreBranchMeta(info)
      const site = siteByBranch.get(normalizeCode(branch.id))
      return buildOverview(branch, info, site)
    }),
  )
}

// Chi tiết một chi nhánh: tổng quan, trạng thái, doanh thu 14 ngày, nhân viên, hàng cần chú ý, doanh số nhân viên.
export async function getBranchDetail(branchId) {
  const [info, sites] = await Promise.all([
    client.get(`/api/branches/${branchId}`),
    getSites().catch(() => []),
  ])
  const branch = toStoreBranchMeta(info)
  const site = (sites ?? []).find(
    (s) => s.kind === 'branch' && normalizeCode(s.branchId) === normalizeCode(branch.id),
  )

  const [overview, series, employees, lowStock, sales] = await Promise.all([
    buildOverview(branch, info, site),
    getRevenueSeries({ branchId: branch.id, days: 14 }).catch(() => []),
    getEmployees({ branchId: branch.id }).catch(() => []),
    listLowStock({ branchId: branch.id }).catch(() => []),
    getEmployeeSales({ branchId: branch.id, days: DAYS }).catch(() => []),
  ])

  return {
    ...overview,
    revenueSeries: series ?? [],
    employees: (employees ?? []).filter((e) => e.status === 'WORKING'),
    lowStockItems: (lowStock ?? []).slice(0, 6),
    topSellers: (sales ?? []).slice(0, 3),
  }
}