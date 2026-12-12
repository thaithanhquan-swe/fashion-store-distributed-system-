import { useState } from 'react'
import { CheckCircle2, Database, Lock, SearchCheck, TriangleAlert } from 'lucide-react'
import { Badge, Button, Card, DataTable, Field, Input, Select, Spinner } from '../../components/ui'
import { BRANCHES } from '../../config/branches'
import { useAsyncData } from '../../hooks/useAsyncData'
import { getProducts } from '../../services/productService'
import { checkFragmentation, runConcurrencyDemo } from '../../services/siteService'
import { formatDateTimeSeconds } from '../../utils/format'
import DistributedInvoiceSpSection from './DistributedInvoiceSpSection'

// Ba bài thực nghiệm CSDL phân tán tách rõ:
// 1) Kiểm chứng Phân mảnh (Đầy đủ · Tách biệt · Tái thiết)
// 2) Truy vấn phân tán xuyên 3 site (Distributed Query · UNION ALL)
// 3) Mô phỏng Tranh chấp Ghi đồng thời (Concurrency Blocking & Lock)
export default function DistributedLabTab() {
  const { data: products } = useAsyncData(getProducts, [])

  // 1) Kiểm chứng phân mảnh
  const [fragLoading, setFragLoading] = useState(false)
  const [fragError, setFragError] = useState('')
  const [fragResult, setFragResult] = useState(null)

  // 2) Truy vấn phân tán tồn kho theo sản phẩm
  const [queryProductId, setQueryProductId] = useState('SP001')
  const [queryLoading, setQueryLoading] = useState(false)
  const [queryError, setQueryError] = useState('')
  const [queryResult, setQueryResult] = useState(null)

  // 3) Mô phỏng khóa Concurrency
  const [lockBranchId, setLockBranchId] = useState('CN2')
  const [lockProductId, setLockProductId] = useState('SP001')
  const [holdSeconds, setHoldSeconds] = useState('5')
  const [lockLoading, setLockLoading] = useState(false)
  const [lockError, setLockError] = useState('')
  const [lockResult, setLockResult] = useState(null)

  const branchOptions = BRANCHES.map((b) => ({ value: b.id, label: `${b.name} (${b.id})` }))
  const productOptions = (products ?? []).length
    ? products.map((p) => ({ value: p.productId, label: `${p.productId} — ${p.productName}` }))
    : [{ value: 'SP001', label: 'SP001' }]

  const handleCheckFragmentation = async () => {
    setFragLoading(true)
    setFragError('')
    try {
      const res = await checkFragmentation({ productId: queryProductId })
      setFragResult(res)
    } catch (err) {
      setFragError(err.message)
    } finally {
      setFragLoading(false)
    }
  }

  const handleRunDistributedQuery = async () => {
    setQueryLoading(true)
    setQueryError('')
    try {
      const res = await checkFragmentation({ productId: queryProductId })
      setQueryResult(res)
    } catch (err) {
      setQueryError(err.message)
    } finally {
      setQueryLoading(false)
    }
  }

  const handleRunConcurrency = async () => {
    const secs = Number(holdSeconds)
    if (!Number.isInteger(secs) || secs < 2 || secs > 10) {
      setLockError('Thời gian giữ khóa phải từ 2 đến 10 giây')
      return
    }
    setLockLoading(true)
    setLockError('')
    try {
      const res = await runConcurrencyDemo({
        branchId: lockBranchId,
        productId: lockProductId,
        holdSeconds: secs,
      })
      setLockResult(res)
    } catch (err) {
      setLockError(err.message)
    } finally {
      setLockLoading(false)
    }
  }

  const fragRows = fragResult ? [...fragResult.sites, fragResult.central] : []
  const fragColumns = [
    {
      key: 'name',
      header: 'Node',
      render: (r) => (
        <div>
          <span className="font-semibold text-ink">{r.name}</span>
          <span className="ml-1.5 text-xs text-ink/50">({r.branchId})</span>
        </div>
      ),
    },
    {
      key: 'reachable',
      header: 'Kết nối',
      render: (r) => <Badge tone={r.reachable ? 'ok' : 'bad'}>{r.reachable ? 'Online' : 'Offline'}</Badge>,
    },
    { key: 'inventoryCount', header: 'TonKho', align: 'right', render: (r) => <span className="tabular-nums">{r.inventoryCount}</span> },
    { key: 'invoiceCount', header: 'HoaDon', align: 'right', render: (r) => <span className="tabular-nums">{r.invoiceCount}</span> },
    { key: 'invoiceDetailCount', header: 'ChiTietHD', align: 'right', render: (r) => <span className="tabular-nums">{r.invoiceDetailCount}</span> },
    { key: 'employeeCount', header: 'NhanVien', align: 'right', render: (r) => <span className="tabular-nums">{r.employeeCount}</span> },
    { key: 'customerCount', header: 'KhachHang', align: 'right', render: (r) => <span className="tabular-nums">{r.customerCount}</span> },
    {
      key: 'foreign',
      header: 'Dòng sai chi nhánh',
      align: 'right',
      render: (r) => {
        if (!r.reachable) return <span className="text-xs text-bad">{r.error || 'Không kết nối được'}</span>
        const totalWrong = r.inventoryForeignCount + r.invoiceForeignCount + r.invoiceDetailForeignCount + r.employeeForeignCount
        return (
          <Badge tone={totalWrong === 0 ? 'ok' : 'bad'}>
            {totalWrong === 0 ? '0 (Chuẩn tách biệt)' : `${totalWrong} dòng lệch`}
          </Badge>
        )
      },
    },
  ]

  const stockColumns = [
    {
      key: 'name',
      header: 'Site (Linked Server)',
      render: (r) => (
        <div>
          <span className="font-semibold text-ink">{r.name}</span>
          <span className="ml-1.5 text-xs text-ink/50">
            ({r.siteId} · {r.branchId})
          </span>
        </div>
      ),
    },
    {
      key: 'siteQuantity',
      header: 'Tồn trực tiếp tại Site',
      align: 'right',
      render: (r) => (
        <span className="font-semibold tabular-nums">
          {r.reachable ? (r.siteQuantity ?? '—') : 'Offline'}
        </span>
      ),
    },
    { key: 'centralQuantity', header: 'Tồn trên Central', align: 'right', render: (r) => <span className="tabular-nums">{r.centralQuantity ?? '—'}</span> },
    {
      key: 'matched',
      header: 'Đối khớp',
      render: (r) => (
        <Badge tone={!r.reachable ? 'bad' : r.matched ? 'ok' : 'warn'}>
          {!r.reachable ? 'Mất kết nối' : r.matched ? 'Khớp 100%' : 'Chờ đồng bộ'}
        </Badge>
      ),
    },
  ]

  const queryStocks = queryResult?.productStocks ?? []
  const allQueryReachable = queryStocks.length > 0 && queryStocks.every((s) => s.reachable)
  const totalSiteStock = queryStocks.reduce((sum, s) => sum + (s.reachable && s.siteQuantity != null ? s.siteQuantity : 0), 0)
  const totalCentralStock = queryStocks.reduce((sum, s) => sum + (s.centralQuantity ?? 0), 0)
  const activeQueryProductId = queryResult?.productId || queryProductId

  const unionSqlPreview = `SELECT 'SITE_Q1' AS Site, MaChiNhanh, MaSanPham, SoLuongTon FROM [SITE_Q1].[Fashion_Store].[dbo].[TonKho] WHERE MaSanPham = '${activeQueryProductId}'
UNION ALL
SELECT 'SITE_Q7' AS Site, MaChiNhanh, MaSanPham, SoLuongTon FROM [SITE_Q7].[Fashion_Store].[dbo].[TonKho] WHERE MaSanPham = '${activeQueryProductId}'
UNION ALL
SELECT 'SITE_THUDUC' AS Site, MaChiNhanh, MaSanPham, SoLuongTon FROM [SITE_THUDUC].[Fashion_Store].[dbo].[TonKho] WHERE MaSanPham = '${activeQueryProductId}';`

  return (
    <div className="space-y-6">
      <Card
        title="1. Kiểm chứng Phân mảnh ngang & dẫn xuất (Đầy đủ · Tách biệt · Tái thiết)"
        action={
          <Button icon={SearchCheck} loading={fragLoading} onClick={handleCheckFragmentation}>
            Kiểm chứng phân mảnh 3 site
          </Button>
        }
      >
        <p className="mb-4 text-sm text-ink/60">
          Đếm trực tiếp số dòng các bảng phân mảnh (<code className="rounded bg-ink/5 px-1">TonKho</code>,{' '}
          <code className="rounded bg-ink/5 px-1">HoaDon</code>,{' '}
          <code className="rounded bg-ink/5 px-1">ChiTietHoaDon</code>,{' '}
          <code className="rounded bg-ink/5 px-1">NhanVien</code>) và bảng dùng chung (
          <code className="rounded bg-ink/5 px-1">KhachHang</code>) trên cả 3 Linked Server, đối chiếu với tổng dữ liệu
          3 chi nhánh (<code className="rounded bg-ink/5 px-1">CN1–CN3</code>) tại Central.
        </p>

        {fragError && (
          <div role="alert" className="mb-4 flex items-center gap-2 rounded-lg bg-bad/10 px-3 py-2.5 text-sm font-medium text-bad">
            <TriangleAlert size={16} className="shrink-0" /> {fragError}
          </div>
        )}

        {fragLoading && !fragResult && <Spinner label="Đang kiểm tra 3 site..." />}

        {fragResult && (
          <div className="space-y-4">
            <div className="flex flex-wrap items-center gap-2">
              <Badge tone={fragResult.completenessOk ? 'ok' : 'warn'}>
                Tính đầy đủ: {fragResult.completenessOk ? 'Đạt' : 'Chưa khớp / có site chờ sync'}
              </Badge>
              <Badge tone={fragResult.disjointnessOk ? 'ok' : 'bad'}>
                Tính tách biệt: {fragResult.disjointnessOk ? 'Đạt (0 dòng sai CN)' : 'Có dữ liệu lệch'}
              </Badge>
              <Badge tone={fragResult.reconstructionOk ? 'ok' : 'warn'}>
                Tính tái thiết: {fragResult.reconstructionOk ? 'Đạt (Tổng 3 mảnh = Central)' : 'Chưa khớp'}
              </Badge>
              <span className="ml-auto text-xs tabular-nums text-ink/50">
                Kiểm tra lúc: {formatDateTimeSeconds(fragResult.checkedAt)}
              </span>
            </div>

            <DataTable columns={fragColumns} rows={fragRows} rowKey="siteId" pageSize={6} />
          </div>
        )}
      </Card>

      <Card title="2A. Truy vấn phân tán tồn kho xuyên 3 site (Distributed Query · UNION ALL)">
        <p className="mb-4 text-sm text-ink/60">
          Chọn một sản phẩm để truy vấn 4 phần trực tiếp qua 3 Linked Server (
          <code className="rounded bg-ink/5 px-1">SITE_Q1</code>,{' '}
          <code className="rounded bg-ink/5 px-1">SITE_Q7</code>,{' '}
          <code className="rounded bg-ink/5 px-1">SITE_THUDUC</code>) lấy tồn kho thời gian thực tại từng chi nhánh và
          so khớp với Central.
        </p>

        <div className="mb-4 flex flex-wrap items-end gap-3">
          <div className="min-w-[260px] flex-1 max-w-md">
            <Field label="Sản phẩm cần truy vấn tồn kho xuyên 3 site">
              <Select value={queryProductId} onChange={(e) => setQueryProductId(e.target.value)} options={productOptions} />
            </Field>
          </div>
          <Button icon={Database} loading={queryLoading} onClick={handleRunDistributedQuery}>
            Truy vấn tồn kho 3 site
          </Button>
        </div>

        {queryError && (
          <div role="alert" className="mb-4 flex items-center gap-2 rounded-lg bg-bad/10 px-3 py-2.5 text-sm font-medium text-bad">
            <TriangleAlert size={16} className="shrink-0" /> {queryError}
          </div>
        )}

        {queryLoading && !queryResult && <Spinner label="Đang truy vấn Linked Server..." />}

        {queryResult && (
          <div className="space-y-4">
            <div className="flex flex-wrap items-center gap-2">
              <Badge tone={allQueryReachable && totalSiteStock === totalCentralStock ? 'ok' : 'warn'}>
                Tổng tồn trực tiếp 3 site: {totalSiteStock} · Central: {totalCentralStock}
              </Badge>
              <span className="text-xs font-medium text-ink/70">
                {queryResult.productId} {queryResult.productName ? `— ${queryResult.productName}` : ''}
              </span>
              <span className="ml-auto text-xs tabular-nums text-ink/50">
                Truy vấn lúc: {formatDateTimeSeconds(queryResult.checkedAt)}
              </span>
            </div>

            <DataTable columns={stockColumns} rows={queryStocks} rowKey="siteId" pageSize={5} />

            <div className="rounded-xl border border-ink/10 bg-bg p-3">
              <p className="mb-1.5 text-[11px] font-bold uppercase tracking-wide text-ink/50">
                Câu truy vấn phân tán 4 phần tương ứng (Linked Server · UNION ALL)
              </p>
              <pre className="overflow-x-auto text-xs leading-relaxed text-ink/80">{unionSqlPreview}</pre>
            </div>
          </div>
        )}
      </Card>

      <DistributedInvoiceSpSection />

      <Card title="3. Mô phỏng Tranh chấp Ghi đồng thời (Concurrency Blocking & Lock)">
        <p className="mb-4 text-sm text-ink/60">
          Mở song song 2 phiên SQL trên <code className="rounded bg-ink/5 px-1">Fashion_Central</code>: Phiên A giữ{' '}
          <code className="rounded bg-ink/5 px-1">ROWLOCK</code> trên dòng <code className="rounded bg-ink/5 px-1">TonKho</code>,
          Phiên B cùng sửa dòng đó nên bị chặn, rồi đọc trực tiếp <code className="rounded bg-ink/5 px-1">sys.dm_exec_requests</code>.
          Cả hai phiên đều <code className="rounded bg-ink/5 px-1">ROLLBACK</code> nên tồn kho không bị thay đổi.
        </p>

        <div className="grid gap-4 md:grid-cols-3">
          <Field label="Chi nhánh của dòng TonKho">
            <Select value={lockBranchId} onChange={(e) => setLockBranchId(e.target.value)} options={branchOptions} />
          </Field>
          <Field label="Sản phẩm">
            <Select value={lockProductId} onChange={(e) => setLockProductId(e.target.value)} options={productOptions} />
          </Field>
          <Field label="Thời gian Phiên A giữ khóa (2–10 giây)">
            <Input type="number" min={2} max={10} value={holdSeconds} onChange={(e) => setHoldSeconds(e.target.value)} />
          </Field>
        </div>

        {lockError && (
          <div role="alert" className="mt-4 flex items-center gap-2 rounded-lg bg-bad/10 px-3 py-2.5 text-sm font-medium text-bad">
            <TriangleAlert size={16} className="shrink-0" /> {lockError}
          </div>
        )}

        <div className="mt-4">
          <Button icon={Lock} loading={lockLoading} onClick={handleRunConcurrency}>
            Chạy mô phỏng Blocking ({holdSeconds}s)
          </Button>
        </div>

        {lockResult && (
          <div className="mt-4 rounded-xl border border-ink/10 bg-bg p-4 text-sm">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="flex items-center gap-2 font-semibold text-ink">
                <CheckCircle2 size={16} className="text-ok" /> {lockResult.message}
              </span>
              <Badge tone={lockResult.blockingObserved ? 'ok' : 'warn'}>
                {lockResult.blockingObserved ? 'Đã bắt được Blocking trong DMV' : 'Không thấy blocking'}
              </Badge>
            </div>

            <dl className="mt-3 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              <div>
                <dt className="text-xs text-ink/50">Session giữ khóa (SPID A)</dt>
                <dd className="font-semibold tabular-nums text-ink">{lockResult.holderSessionId ?? '—'}</dd>
              </div>
              <div>
                <dt className="text-xs text-ink/50">Session bị chặn (SPID B)</dt>
                <dd className="font-semibold tabular-nums text-ink">{lockResult.blockedSessionId ?? '—'}</dd>
              </div>
              <div>
                <dt className="text-xs text-ink/50">Wait Type / Tài nguyên khóa</dt>
                <dd className="font-semibold text-ink">
                  {lockResult.waitType || '—'} {lockResult.waitResource ? `· ${lockResult.waitResource}` : ''}
                </dd>
              </div>
              <div>
                <dt className="text-xs text-ink/50">Thời gian B chờ / Tồn trước→sau</dt>
                <dd className="font-semibold tabular-nums text-ink">
                  {lockResult.blockedDurationMs} ms · {lockResult.stockBefore} → {lockResult.stockAfter}
                </dd>
              </div>
            </dl>
          </div>
        )}
      </Card>
    </div>
  )
}
