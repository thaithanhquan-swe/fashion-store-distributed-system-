import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { CheckCircle2, CircleOff, RefreshCw, TriangleAlert } from 'lucide-react'
import { Badge, Button, DataTable, EmptyState, SearchBar, Select, Spinner } from '../../components/ui'
import { useAuth } from '../../hooks/useAuth'
import { useAsyncData } from '../../hooks/useAsyncData'
import { formatDateTime, formatMoney } from '../../utils/format'
import { BRANCHES } from '../../config/branches'
import { PAYMENT_LABEL, listInvoices } from '../../services/invoiceService'
import { isSyncSettling, subscribeSitesSynced, syncAllSites } from '../../services/siteService'

// Danh sách hóa đơn: Staff/Manager xem hóa đơn chi nhánh mình, Admin xem toàn chuỗi và lọc theo chi nhánh.
export default function InvoiceListPage() {
  const { user } = useAuth()
  const navigate = useNavigate()
  const isAdmin = user.role === 'admin'

  const [keyword, setKeyword] = useState('')
  const [method, setMethod] = useState('')
  const [branch, setBranch] = useState('')
  const [syncing, setSyncing] = useState(false)
  const [syncNotice, setSyncNotice] = useState(null) // { ok, text }
  const branchId = isAdmin ? branch || null : user.branchId

  const { data, loading, error, reload } = useAsyncData(() => listInvoices({ branchId, keyword, method }), [branchId, keyword, method])

  // Tự động làm mới khi đồng bộ site xong (cùng tab hoặc khác tab), khi quay lại tab,
  // hoặc định kỳ ở Central để thấy hóa đơn vừa đồng bộ mà không cần đăng nhập lại.
  useEffect(() => {
    let lastFocusRefresh = 0
    const refreshOnReturn = () => {
      const now = Date.now()
      if (now - lastFocusRefresh < 1000) return
      lastFocusRefresh = now
      reload()
    }
    const onSynced = () => reload()
    const unsubscribe = subscribeSitesSynced(onSynced)
    const onVisible = () => {
      if (document.visibilityState === 'visible') refreshOnReturn()
    }
    window.addEventListener('focus', refreshOnReturn)
    document.addEventListener('visibilitychange', onVisible)

    const settleTimers = isAdmin && isSyncSettling() ? [3000, 7000, 12000].map((ms) => setTimeout(reload, ms)) : []
    const timer = isAdmin
      ? setInterval(() => {
          if (document.visibilityState === 'visible') reload()
        }, 10000)
      : null

    return () => {
      unsubscribe()
      window.removeEventListener('focus', refreshOnReturn)
      document.removeEventListener('visibilitychange', onVisible)
      settleTimers.forEach(clearTimeout)
      if (timer) clearInterval(timer)
    }
  }, [isAdmin, reload])

  const handleSyncAndReload = async () => {
    if (syncing) return
    setSyncing(true)
    setSyncNotice(null)
    try {
      const res = await syncAllSites()
      const allCompleted = (res.results ?? []).every((item) => !item.ok || (!item.started && !item.alreadyRunning))
      setSyncNotice({
        ok: res.failedSites === 0,
        text:
          res.failedSites === 0
            ? allCompleted
              ? `Đã đồng bộ xong ${res.succeededSites}/${res.totalSites} site và cập nhật danh sách hóa đơn.`
              : `Đã kích hoạt đồng bộ ${res.succeededSites}/${res.totalSites} site (đang hoàn tất nền).`
            : `Đồng bộ thành công ${res.succeededSites}/${res.totalSites} site (có ${res.failedSites} site chưa phản hồi).`,
      })
    } catch (err) {
      setSyncNotice({ ok: false, text: err.message || 'Đồng bộ thất bại' })
    } finally {
      setSyncing(false)
    }
  }

  const columns = [
    { key: 'invoiceId', header: 'Mã hóa đơn', render: (i) => ( <div className="flex items-center gap-2"> <span className="font-semibold">{i.invoiceId}</span> {i.status === 'DA_HUY' && <Badge tone="bad">Đã hủy</Badge>} </div> )},
    { key: 'createdAt', header: 'Thời gian', render: (i) => <span className="whitespace-nowrap">{formatDateTime(i.createdAt)}</span> },
    ...(isAdmin ? [{ key: 'branchId', header: 'Chi nhánh' }] : []),
    { key: 'customerName', header: 'Khách hàng', render: (i) => <span className="whitespace-nowrap">{i.customerName}</span> },
    { key: 'employeeName', header: 'Mã nhân viên', render: (i) => <span className="whitespace-nowrap">{i.employeeName}</span> },
    { key: 'paymentMethod', header: 'Thanh toán', render: (i) => <Badge>{PAYMENT_LABEL[i.paymentMethod] ?? i.paymentMethod}</Badge> },
    { key: 'totalAmount', header: 'Tổng tiền', align: 'right', render: (i) => <span className="whitespace-nowrap font-semibold tabular-nums">{formatMoney(i.totalAmount)}</span> },
  ]

  return (
    <div>
      <header className="mb-6 flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="font-display text-2xl font-bold text-ink">Hóa đơn</h1>
          <p className="mt-1 text-sm text-ink/60">{isAdmin ? 'Hóa đơn của toàn chuỗi.' : 'Hóa đơn bán ra tại chi nhánh của bạn.'}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {isAdmin && (
            <Button icon={RefreshCw} loading={syncing} onClick={handleSyncAndReload}>
              Đồng bộ từ site
            </Button>
          )}
          <Button variant="secondary" icon={RefreshCw} onClick={reload}>
            Làm mới
          </Button>
        </div>
      </header>

      {syncNotice && (
        <div
          role="status"
          className={`mb-4 flex items-center gap-2 rounded-xl border px-4 py-2.5 text-sm font-medium ${
            syncNotice.ok ? 'border-ok/30 bg-ok/10 text-ink' : 'border-warn/30 bg-warn/10 text-ink'
          }`}
        >
          {syncNotice.ok ? (
            <CheckCircle2 size={16} className="shrink-0 text-ok" />
          ) : (
            <TriangleAlert size={16} className="shrink-0 text-warn" />
          )}
          <span>{syncNotice.text}</span>
        </div>
      )}

      <SearchBar value={keyword} onChange={setKeyword} placeholder="Tìm theo mã hóa đơn hoặc tên khách...">
        {isAdmin && (
          <Select
            value={branch}
            onChange={(e) => setBranch(e.target.value)}
            options={[{ value: '', label: 'Mọi chi nhánh' }, ...BRANCHES.map((b) => ({ value: b.id, label: b.name }))]}
          />
        )}
        <Select
          value={method}
          onChange={(e) => setMethod(e.target.value)}
          options={[{ value: '', label: 'Mọi hình thức' }, ...Object.entries(PAYMENT_LABEL).map(([value, label]) => ({ value, label }))]}
        />
      </SearchBar>

      {error ? (
        <div className="rounded-xl border border-ink/10 bg-card">
          <EmptyState
            icon={CircleOff}
            title="Không tải được danh sách hóa đơn"
            description={error}
            action={
              <Button variant="secondary" onClick={reload}>
                Thử lại
              </Button>
            }
          />
        </div>
      ) : loading && !data ? (
        <Spinner />
      ) : (
        <DataTable
          columns={columns}
          rows={data ?? []}
          rowKey="invoiceId"
          loading={loading}
          emptyText="Không có hóa đơn phù hợp"
          onRowClick={(i) => navigate(`/${user.role}/invoices/${i.invoiceId}`)}
        />
      )}
    </div>
  )
}