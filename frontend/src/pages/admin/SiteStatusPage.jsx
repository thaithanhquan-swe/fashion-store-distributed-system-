import { useCallback, useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import {
  Activity,
  CheckCircle2,
  Clock,
  Database,
  Pause,
  Play,
  RefreshCw,
  Server,
  TriangleAlert,
  Wifi,
} from 'lucide-react'
import { Badge, Button, Card, DataTable, EmptyState, Spinner, StatCard } from '../../components/ui'
import { useAsyncData } from '../../hooks/useAsyncData'
import { formatDateTimeSeconds } from '../../utils/format'
import {
  SITE_STATUS,
  SITE_STATUS_LABEL,
  getSiteConflicts,
  getSites,
  getSyncLog,
  pingSite,
  subscribeSitesSynced,
  syncAllSites,
  syncSite,
  toggleSiteSchedule,
} from '../../services/siteService'
import SiteConflictsTab from './SiteConflictsTab'
import DistributedTransferTab from './DistributedTransferTab'
import DistributedLabTab from './DistributedLabTab'

const TONE = { ONLINE: 'ok', DEGRADED: 'warn', OFFLINE: 'bad' }
const AUTO_REFRESH_MS = 10000
const TABS = [
  { id: 'sync', label: 'Kết nối & Đồng bộ' },
  { id: 'conflicts', label: 'Xung đột Merge' },
  { id: 'transfer', label: 'Chuyển kho 2PC (MSDTC)' },
  { id: 'lab', label: 'Phân mảnh · Truy vấn · Concurrency' },
]

// "2 phút trước", "vừa xong"
function timeAgo(iso) {
  if (!iso) return '—'
  const sec = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 1000))
  if (sec < 60) return 'vừa xong'
  const min = Math.floor(sec / 60)
  if (min < 60) return `${min} phút trước`
  const hour = Math.floor(min / 60)
  return hour < 24 ? `${hour} giờ trước` : `${Math.floor(hour / 24)} ngày trước`
}

// Cách dữ liệu được chia giữa Central và các chi nhánh (theo thiết kế CSDL phân tán)
const FRAGMENTS = [
  { table: 'SanPham, KhachHang, ChiNhanh', type: 'Nhân bản toàn phần', flow: 'Central → mọi chi nhánh', note: 'Danh mục dùng chung, mọi site đều có bản đầy đủ' },
  { table: 'NhanVien, TonKho, HoaDon', type: 'Phân mảnh ngang theo MaChiNhanh', flow: 'Chi nhánh → Central', note: 'Mỗi chi nhánh chỉ giữ dữ liệu của mình' },
  { table: 'ChiTietHoaDon', type: 'Phân mảnh ngang dẫn xuất', flow: 'Chi nhánh → Central', note: 'Đi theo hóa đơn mà nó thuộc về' },
]

function SiteCard({ site, busy, notice, onPing, onSync, onToggleSchedule }) {
  const isCentral = site.kind === 'central'
  const scheduleKnown = site.autoSyncEnabled !== null && site.autoSyncEnabled !== undefined
  return (
    <div className="flex flex-col rounded-xl border border-ink/10 bg-card p-5">
      <div className="flex items-center gap-3">
        <span className="grid size-10 shrink-0 place-items-center rounded-xl bg-accent/15 text-accent">
          {isCentral ? <Database size={20} /> : <Server size={20} />}
        </span>
        <div className="min-w-0">
          <h3 className="font-display text-lg font-bold leading-tight text-ink">{site.name}</h3>
          <p className="truncate text-xs text-ink/50">{site.host}</p>
        </div>
      </div>

      <dl className="mt-4 space-y-2 text-sm">
        <div className="flex items-center justify-between gap-3">
          <dt className="text-ink/60">Trạng thái</dt>
          <dd>
            <Badge tone={TONE[site.status]}>{SITE_STATUS_LABEL[site.status]}</Badge>
          </dd>
        </div>
        <div className="flex justify-between gap-3">
          <dt className="text-ink/60">Độ trễ</dt>
          <dd className="font-semibold tabular-nums text-ink">
            {site.latencyMs == null ? '—' : `${site.latencyMs} ms`}
          </dd>
        </div>
        <div className="flex justify-between gap-3">
          <dt className="text-ink/60">{isCentral ? 'Tổng hợp gần nhất' : 'Đồng bộ gần nhất'}</dt>
          <dd className="text-right">
            <span className="block font-semibold text-ink">{timeAgo(site.lastSyncAt)}</span>
            {site.lastSyncAt && (
              <span className="block text-xs tabular-nums text-ink/50">{formatDateTimeSeconds(site.lastSyncAt)}</span>
            )}
          </dd>
        </div>
        {!isCentral && (
          <div className="flex justify-between gap-3">
            <dt className="text-ink/60">Chờ đồng bộ</dt>
            <dd className="font-semibold tabular-nums text-ink">
              {site.pending == null ? '—' : `${site.pending} thay đổi`}
            </dd>
          </div>
        )}
        {!isCentral && scheduleKnown && (
          <div className="flex items-center justify-between gap-3">
            <dt className="text-ink/60">Đồng bộ tự động</dt>
            <dd>
              <Badge tone={site.autoSyncEnabled ? 'ok' : 'warn'}>
                {site.autoSyncEnabled ? 'Đang bật' : 'Tạm dừng'}
              </Badge>
            </dd>
          </div>
        )}
      </dl>

      {notice && <p className={`mt-3 text-xs font-medium ${notice.tone === 'bad' ? 'text-bad' : 'text-ok'}`}>{notice.text}</p>}

      <div className="mt-auto flex flex-wrap gap-2 pt-4">
        <Button size="sm" variant="secondary" icon={Activity} loading={busy === 'ping'} disabled={!!busy && busy !== 'ping'} onClick={onPing}>
          Kiểm tra
        </Button>
        {!isCentral && (
          <Button size="sm" icon={RefreshCw} loading={busy === 'sync'} disabled={!!busy && busy !== 'sync'} onClick={onSync}>
            Đồng bộ ngay
          </Button>
        )}
        {!isCentral && scheduleKnown && (
          <Button
            size="sm"
            variant="ghost"
            icon={site.autoSyncEnabled ? Pause : Play}
            loading={busy === 'schedule'}
            disabled={!!busy && busy !== 'schedule'}
            onClick={onToggleSchedule}
          >
            {site.autoSyncEnabled ? 'Tạm dừng tự động' : 'Bật tự động'}
          </Button>
        )}
      </div>
    </div>
  )
}

export default function SiteStatusPage() {
  const [searchParams, setSearchParams] = useSearchParams()
  const rawTab = searchParams.get('tab')
  const activeTab = TABS.some((t) => t.id === rawTab) ? rawTab : 'sync'

  const sitesQ = useAsyncData(getSites, [])
  const logQ = useAsyncData(() => getSyncLog({ limit: 30 }), [])
  const conflictsQ = useAsyncData(() => getSiteConflicts({ limit: 30 }), [])
  const [busy, setBusy] = useState({}) // { siteId: 'ping' | 'sync' | 'schedule' }
  const [notice, setNotice] = useState({}) // { siteId: { tone, text } }
  const [syncingAll, setSyncingAll] = useState(false)
  const [syncAllResult, setSyncAllResult] = useState(null) // { ok, data, error }
  const timersRef = useRef([])

  const { reload: reloadSites } = sitesQ
  const { reload: reloadLog } = logQ
  const { reload: reloadConflicts } = conflictsQ

  const refreshAll = useCallback(() => {
    reloadSites()
    reloadLog()
    reloadConflicts()
  }, [reloadSites, reloadLog, reloadConflicts])

  const scheduleFollowUpRefresh = useCallback(() => {
    for (const delay of [3000, 7000]) {
      const id = setTimeout(() => {
        reloadSites()
        reloadLog()
        reloadConflicts()
      }, delay)
      timersRef.current.push(id)
    }
  }, [reloadSites, reloadLog, reloadConflicts])

  useEffect(() => {
    const timers = timersRef.current
    return () => timers.forEach(clearTimeout)
  }, [])

  // Tự làm mới định kỳ để thấy số thay đổi chờ đồng bộ tăng khi một site mất kết nối
  useEffect(() => {
    const t = setInterval(() => {
      reloadSites()
      reloadLog()
      reloadConflicts()
    }, AUTO_REFRESH_MS)
    return () => clearInterval(t)
  }, [reloadSites, reloadLog, reloadConflicts])

  useEffect(() => {
    const onExternalSync = (detail) => {
      if (detail && Array.isArray(detail.results)) {
        setSyncAllResult({ ok: true, data: detail, error: '' })
      }
      refreshAll()
      scheduleFollowUpRefresh()
    }
    return subscribeSitesSynced(onExternalSync)
  }, [refreshAll, scheduleFollowUpRefresh])

  const setTab = (tabId) => {
    setSearchParams(tabId === 'sync' ? {} : { tab: tabId }, { replace: true })
  }

  const run = async (siteId, kind, action) => {
    setBusy((b) => ({ ...b, [siteId]: kind }))
    setNotice((n) => ({ ...n, [siteId]: null }))
    try {
      const text = await action()
      if (text) setNotice((n) => ({ ...n, [siteId]: { tone: 'ok', text } }))
      if (kind === 'sync') scheduleFollowUpRefresh()
    } catch (err) {
      setNotice((n) => ({ ...n, [siteId]: { tone: 'bad', text: err.message } }))
    } finally {
      setBusy((b) => ({ ...b, [siteId]: null }))
      refreshAll()
    }
  }

  const handleSyncAll = async () => {
    if (syncingAll) return
    setSyncingAll(true)
    setSyncAllResult(null)
    try {
      const data = await syncAllSites()
      setSyncAllResult({ ok: true, data, error: '' })
      scheduleFollowUpRefresh()
    } catch (err) {
      setSyncAllResult({ ok: false, data: null, error: err.message })
    } finally {
      setSyncingAll(false)
      refreshAll()
    }
  }

  const sites = sitesQ.data ?? []
  const branches = sites.filter((s) => s.kind === 'branch')
  const online = sites.filter((s) => s.status !== SITE_STATUS.OFFLINE).length
  const pending = branches.reduce((sum, s) => sum + (s.pending ?? 0), 0)
  const alive = sites.filter((s) => s.status !== SITE_STATUS.OFFLINE && s.latencyMs != null)
  const avgLatency = alive.length ? Math.round(alive.reduce((sum, s) => sum + s.latencyMs, 0) / alive.length) : 0
  const lastSync = branches
    .map((s) => s.lastSyncAt)
    .filter(Boolean)
    .sort((a, b) => new Date(b) - new Date(a))[0] ?? null
  const siteName = (id) => sites.find((s) => s.siteId === id)?.name ?? id
  const conflictCount = conflictsQ.data?.length ?? 0

  const logColumns = [
    { key: 'at', header: 'Thời gian', render: (r) => <span className="whitespace-nowrap tabular-nums">{formatDateTimeSeconds(r.at)}</span> },
    { key: 'siteId', header: 'Site', render: (r) => <span className="whitespace-nowrap font-semibold">{siteName(r.siteId)}</span> },
    { key: 'mode', header: 'Kiểu' },
    { key: 'records', header: 'Bản ghi', align: 'right' },
    { key: 'durationMs', header: 'Thời gian chạy', align: 'right', render: (r) => `${(r.durationMs / 1000).toFixed(1)} giây` },
    {
      key: 'result',
      header: 'Kết quả',
      render: (r) => (
        <div>
          <Badge tone={r.result === 'OK' ? 'ok' : r.result === 'RETRY' ? 'warn' : 'bad'}>
            {r.result === 'OK' ? 'Thành công' : r.result === 'RETRY' ? 'Thử lại' : 'Thất bại'}
          </Badge>
          {r.message && <p className="mt-1 text-xs text-ink/50">{r.message}</p>}
        </div>
      ),
    },
  ]

  return (
    <div className="space-y-6">
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="font-display text-2xl font-bold text-ink">Trạng thái Site &amp; Phân tán</h1>
          <p className="mt-1 text-sm text-ink/60">
            Giám sát kết nối, đồng bộ Merge, xem xung đột, chuyển kho 2PC/MSDTC và kiểm chứng phân mảnh ngay trên Web.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Button icon={RefreshCw} loading={syncingAll} onClick={handleSyncAll}>
            Đồng bộ tất cả
          </Button>
          <Button variant="secondary" icon={RefreshCw} onClick={refreshAll}>
            Làm mới
          </Button>
        </div>
      </header>

      <div className="inline-flex flex-wrap gap-1 rounded-xl border border-ink/10 bg-card p-1">
        {TABS.map((tab) => (
          <button
            key={tab.id}
            type="button"
            onClick={() => setTab(tab.id)}
            className={`inline-flex cursor-pointer items-center gap-2 rounded-lg px-3.5 py-2 text-sm font-semibold transition ${
              activeTab === tab.id ? 'bg-accent text-white' : 'text-ink/65 hover:bg-ink/5'
            }`}
          >
            <span>{tab.label}</span>
            {tab.id === 'conflicts' && conflictCount > 0 && (
              <span
                className={`rounded-full px-1.5 py-0.5 text-[11px] font-bold tabular-nums ${
                  activeTab === tab.id ? 'bg-white/20 text-white' : 'bg-warn/20 text-warn'
                }`}
              >
                {conflictCount}
              </span>
            )}
          </button>
        ))}
      </div>

      {syncAllResult && (
        <div
          role="status"
          className={`rounded-xl border px-4 py-3 text-sm ${
            !syncAllResult.ok || syncAllResult.data?.failedSites > 0
              ? 'border-warn/30 bg-warn/10 text-ink'
              : 'border-ok/30 bg-ok/10 text-ink'
          }`}
        >
          {syncAllResult.ok ? (
            <div className="space-y-2">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="flex items-center gap-2 font-semibold">
                  {syncAllResult.data.failedSites === 0 ? (
                    <CheckCircle2 size={16} className="shrink-0 text-ok" />
                  ) : (
                    <TriangleAlert size={16} className="shrink-0 text-warn" />
                  )}
                  {(syncAllResult.data.results ?? []).every((item) => !item.ok || (!item.started && !item.alreadyRunning))
                    ? `Đã đồng bộ xong ${syncAllResult.data.succeededSites}/${syncAllResult.data.totalSites} site`
                    : `Đã kích hoạt đồng bộ ${syncAllResult.data.succeededSites}/${syncAllResult.data.totalSites} site`}
                </span>
                <span className="text-xs font-medium tabular-nums text-ink/70">
                  Thời gian kích hoạt: {formatDateTimeSeconds(syncAllResult.data.syncedAt)}
                </span>
              </div>
              {syncAllResult.data.results?.length > 0 && (
                <div className="flex flex-wrap gap-2">
                  {syncAllResult.data.results.map((item) => (
                    <span
                      key={item.siteId}
                      className="inline-flex items-center gap-1.5 rounded-lg border border-ink/10 bg-card px-2.5 py-1 text-xs"
                    >
                      <Badge tone={item.ok ? 'ok' : 'bad'}>{item.name}</Badge>
                      <span className="text-ink/70">{item.message}</span>
                    </span>
                  ))}
                </div>
              )}
            </div>
          ) : (
            <span className="flex items-center gap-2 font-medium text-bad">
              <TriangleAlert size={16} className="shrink-0" /> {syncAllResult.error}
            </span>
          )}
        </div>
      )}

      {activeTab === 'sync' && (
        <>
          {sitesQ.loading && !sitesQ.data ? (
            <Spinner />
          ) : sitesQ.error ? (
            <div className="rounded-xl border border-ink/10 bg-card">
              <EmptyState
                title="Không tải được trạng thái site"
                description={sitesQ.error}
                action={
                  <Button variant="secondary" onClick={refreshAll}>
                    Thử lại
                  </Button>
                }
              />
            </div>
          ) : (
            <>
              <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
                <StatCard icon={Wifi} tone={online === sites.length ? 'ok' : 'bad'} label="Site đang kết nối" value={`${online}/${sites.length}`} hint="Gồm Central và các chi nhánh" />
                <StatCard icon={Database} tone={pending > 40 ? 'warn' : 'accent'} label="Chờ đồng bộ" value={pending} hint="Thay đổi chưa về Central" />
                <StatCard
                  icon={Clock}
                  label="Đồng bộ gần nhất"
                  value={<span className="whitespace-nowrap text-xl">{lastSync ? timeAgo(lastSync) : '—'}</span>}
                  hint={lastSync ? formatDateTimeSeconds(lastSync) : 'Chưa có lần đồng bộ nào'}
                />
                <StatCard icon={Activity} label="Độ trễ trung bình" value={`${avgLatency} ms`} hint="Các site đang kết nối" />
              </div>

              <div className="grid gap-5 md:grid-cols-2 xl:grid-cols-4">
                {sites.map((s) => (
                  <SiteCard
                    key={s.siteId}
                    site={s}
                    busy={busy[s.siteId]}
                    notice={notice[s.siteId]}
                    onPing={() =>
                      run(s.siteId, 'ping', async () => {
                        const r = await pingSite(s.siteId)
                        if (!r.ok) throw new Error('Không có phản hồi từ site')
                        return `Kết nối tốt, độ trễ ${r.latencyMs} ms`
                      })
                    }
                    onSync={() =>
                      run(s.siteId, 'sync', async () => {
                        const r = await syncSite(s.siteId)
                        if (r.alreadyRunning) return 'Agent đồng bộ đang chạy, vui lòng chờ vài giây'
                        if (r.started) return `Đã bắt đầu đồng bộ (${r.records} thay đổi đang chờ)`
                        return r.records > 0 ? `Đã đồng bộ ${r.records} thay đổi về Central` : 'Đã đồng bộ xong'
                      })
                    }
                    onToggleSchedule={() =>
                      run(s.siteId, 'schedule', async () => {
                        const nextEnabled = !s.autoSyncEnabled
                        const r = await toggleSiteSchedule(s.siteId, nextEnabled)
                        return r.message
                      })
                    }
                  />
                ))}
              </div>
            </>
          )}

          <Card title="Cách dữ liệu được phân tán" padded={false}>
            <div className="mt-3 overflow-x-auto">
              <table className="w-full border-collapse text-sm">
                <thead>
                  <tr className="bg-ink/5 text-left text-[11px] font-bold uppercase tracking-wide text-ink/60">
                    <th className="px-5 py-2.5">Bảng</th>
                    <th className="px-5 py-2.5">Kiểu phân tán</th>
                    <th className="px-5 py-2.5">Hướng đồng bộ</th>
                    <th className="px-5 py-2.5">Ghi chú</th>
                  </tr>
                </thead>
                <tbody>
                  {FRAGMENTS.map((f) => (
                    <tr key={f.table} className="border-t border-ink/10">
                      <td className="px-5 py-3 font-semibold text-ink">{f.table}</td>
                      <td className="px-5 py-3">
                        <Badge tone="accent">{f.type}</Badge>
                      </td>
                      <td className="whitespace-nowrap px-5 py-3 text-ink/80">{f.flow}</td>
                      <td className="px-5 py-3 text-ink/60">{f.note}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Card>

          <div>
            <h2 className="mb-3 text-sm font-bold text-ink">Nhật ký đồng bộ</h2>
            {logQ.loading && !logQ.data ? (
              <Spinner />
            ) : (
              <DataTable columns={logColumns} rows={logQ.data ?? []} pageSize={6} emptyText="Chưa có lần đồng bộ nào" />
            )}
          </div>
        </>
      )}

      {activeTab === 'conflicts' && (
        <SiteConflictsTab
          conflicts={conflictsQ.data}
          loading={conflictsQ.loading}
          error={conflictsQ.error}
          onReload={reloadConflicts}
        />
      )}

      {activeTab === 'transfer' && <DistributedTransferTab onTransferDone={refreshAll} />}

      {activeTab === 'lab' && <DistributedLabTab />}
    </div>
  )
}
