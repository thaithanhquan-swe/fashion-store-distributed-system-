import { useState } from 'react'
import { CheckCircle2, Database, Lock, SearchCheck, TriangleAlert } from 'lucide-react'
import { Badge, Button, Card, DataTable, Field, Input, Select, Spinner } from '../../components/ui'
import { BRANCHES } from '../../config/branches'
import { useAsyncData } from '../../hooks/useAsyncData'
import { getProducts } from '../../services/productService'
import { checkFragmentation, runConcurrencyDemo } from '../../services/siteService'
import { formatDateTimeSeconds } from '../../utils/format'

// Kiểm chứng phân mảnh (Đầy đủ, Tách biệt, Tái thiết), truy vấn phân tán 3 site và mô phỏng khóa Concurrency.
export default function DistributedLabTab() {
  const { data: products } = useAsyncData(getProducts, [])

  const [fragProductId, setFragProductId] = useState('SP001')
  const [fragLoading, setFragLoading] = useState(false)
  const [fragError, setFragError] = useState('')
  const [fragResult, setFragResult] = useState(null)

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
      const res = await checkFragmentation({ productId: fragProductId })
      setFragResult(res)
    } catch (err) {
      setFragError(err.message)
    } finally {
      setFragLoading(false)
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
    { key: 'name', header: 'Site', render: (r) => <span className="font-semibold">{r.name} ({r.branchId})</span> },
    {
      key: 'siteQuantity',
      header: 'Tồn trực tiếp tại Site (Linked Server)',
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

  return (
    <div className="space-y-6">
      <Card
        title="1. Kiểm chứng Phân mảnh & Truy vấn phân tán xuyên 3 site"
        action={
          <Button icon={SearchCheck} loading={fragLoading} onClick={handleCheckFragmentation}>
            Chạy kiểm chứng ngay
          </Button>
        }
      >
        <p className="mb-4 text-sm text-ink/60">
          Gửi truy vấn trực tiếp tới 3 Linked Server (<code className="rounded bg-ink/5 px-1">SITE_Q1</code>,{' '}
          <code className="rounded bg-ink/5 px-1">SITE_Q7</code>,{' '}
          <code className="rounded bg-ink/5 px-1">SITE_THUDUC</code>) và đối chiếu với Central để chứng minh tính{' '}
          <strong>Đầy đủ · Tách biệt · Tái thiết</strong> và truy vấn <code className="rounded bg-ink/5 px-1">UNION ALL</code>.
        </p>

        <div className="mb-4 max-w-sm">
          <Field label="Sản phẩm kiểm tra truy vấn phân tán UNION ALL">
            <Select value={fragProductId} onChange={(e) => setFragProductId(e.target.value)} options={productOptions} />
          </Field>
        </div>

        {fragError && (
          <div role="alert" className="mb-4 flex items-center gap-2 rounded-lg bg-bad/10 px-3 py-2.5 text-sm font-medium text-bad">
            <TriangleAlert size={16} className="shrink-0" /> {fragError}
          </div>
        )}

        {fragLoading && !fragResult && <Spinner label="Đang truy vấn 3 site..." />}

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

            <div>
              <h3 className="mb-2 flex items-center gap-2 text-xs font-bold uppercase tracking-wide text-ink/60">
                <Database size={14} /> Đối chiếu tồn kho mã {fragResult.productId}{' '}
                {fragResult.productName ? `(${fragResult.productName})` : ''} trên 3 Linked Server
              </h3>
              <DataTable columns={stockColumns} rows={fragResult.productStocks} rowKey="siteId" pageSize={5} />
            </div>
          </div>
        )}
      </Card>

      <Card title="2. Mô phỏng Tranh chấp Ghi đồng thời (Concurrency Blocking & Lock)">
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
