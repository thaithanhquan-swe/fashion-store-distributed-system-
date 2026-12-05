import { client } from '../api'

// Danh sách chi nhánh dự phòng khi chưa tải được từ backend (/api/branches).
// Mã chi nhánh: CN1 (Quận 1), CN2 (Quận 7), CN3 (Thủ Đức) — khớp PDF filter MACN='CN1'
export const BRANCHES = [
  { id: 'CN1', name: 'Store Quận 1', short: 'Quận 1' },
  { id: 'CN2', name: 'Store Quận 7', short: 'Quận 7' },
  { id: 'CN3', name: 'Store Thủ Đức', short: 'Thủ Đức' },
]

const CACHE_MS = 30000
let branchCache = null

const normalizeCode = (id) => (id ?? '').trim().replace(/^CN0+(?=\d)/i, 'CN').toUpperCase()

export const isHeadquarters = (id) => normalizeCode(id) === 'CN0'

export const toStoreBranchMeta = (info) => {
  const id = info.branchId?.trim() ?? ''
  const fallback = getBranch(id)
  return {
    id,
    name: info.branchName || fallback?.name || id,
    short: fallback?.short && fallback.short !== id ? fallback.short : (info.branchName || id),
    active: info.active !== false,
    address: info.address ?? '',
    phoneNumber: info.phoneNumber ?? '',
  }
}

export async function fetchStoreBranches() {
  if (branchCache && Date.now() - branchCache.at < CACHE_MS) {
    return branchCache.promise
  }
  const promise = client
    .get('/api/branches')
    .then((infos) => {
      const stores = (infos ?? []).filter((b) => b?.branchId && !isHeadquarters(b.branchId))
      return stores.length > 0 ? stores.map(toStoreBranchMeta) : BRANCHES.map((b) => ({ ...b, active: true }))
    })
    .catch(() => BRANCHES.map((b) => ({ ...b, active: true })))
  branchCache = { at: Date.now(), promise }
  promise.catch(() => {
    if (branchCache?.promise === promise) branchCache = null
  })
  return promise
}

export const getBranch = (id) => {
  if (!id) return null
  const trimmed = id.trim()
  const found =
    BRANCHES.find((b) => b.id.toLowerCase() === trimmed.toLowerCase()) ||
    BRANCHES.find((b) => normalizeCode(b.id) === normalizeCode(trimmed))
  return found ?? { id: trimmed, name: trimmed, short: trimmed }
}