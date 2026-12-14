import { useState } from 'react'
import { ArrowLeftRight, CheckCircle2, RotateCcw, TriangleAlert } from 'lucide-react'
import { Badge, Button, Card, Field, Input, Select } from '../../components/ui'
import { BRANCHES } from '../../config/branches'
import { useAsyncData } from '../../hooks/useAsyncData'
import { getProducts } from '../../services/productService'
import { transferStock2PC } from '../../services/siteService'
import { formatDateTimeSeconds } from '../../utils/format'

// Giao diện chuyển tồn kho liên chi nhánh dùng 2PC / MSDTC (thay thao tác EXEC sp_ChuyenKho_PhanTan trên SSMS).
export default function DistributedTransferTab({ onTransferDone }) {
  const { data: products } = useAsyncData(getProducts, [])
  const [fromBranchId, setFromBranchId] = useState('CN1')
  const [toBranchId, setToBranchId] = useState('CN2')
  const [productId, setProductId] = useState('SP001')
  const [quantity, setQuantity] = useState('5')
  const [busyMode, setBusyMode] = useState('') // '' | 'commit' | 'rollback'
  const [error, setError] = useState('')
  const [result, setResult] = useState(null)

  const branchOptions = BRANCHES.map((b) => ({ value: b.id, label: `${b.name} (${b.id})` }))
  const productOptions = (products ?? []).length
    ? products.map((p) => ({ value: p.productId, label: `${p.productId} — ${p.productName}` }))
    : [{ value: 'SP001', label: 'SP001' }]

  const runTransfer = async (simulateRollback) => {
    const qty = Number(quantity)
    if (!Number.isInteger(qty) || qty <= 0) {
      setError('Số lượng chuyển phải là số nguyên dương lớn hơn 0')
      return
    }
    if (fromBranchId === toBranchId) {
      setError('Chi nhánh nguồn và chi nhánh đích không được trùng nhau')
      return
    }
    setBusyMode(simulateRollback ? 'rollback' : 'commit')
    setError('')
    try {
      const res = await transferStock2PC({
        fromBranchId,
        toBranchId,
        productId,
        quantity: qty,
        simulateRollback,
      })
      setResult(res)
      if (!simulateRollback && onTransferDone) {
        onTransferDone()
      }
    } catch (err) {
      setError(err.message)
    } finally {
      setBusyMode('')
    }
  }

  return (
    <div className="space-y-5">
      <Card title="Chuyển tồn kho liên chi nhánh (Giao dịch phân tán 2PC / MSDTC)">
        <p className="mb-4 text-sm text-ink/60">
          Thực thi trực tiếp giao dịch phân tán hai pha qua MSDTC trên cả hai Linked Server đích (riêng tuyến{' '}
          <code className="rounded bg-ink/5 px-1">CN1 → CN2</code> gọi thẳng{' '}
          <code className="rounded bg-ink/5 px-1">dbo.sp_ChuyenKho_PhanTan</code>). Cả hai chi nhánh phải online và bật MSDTC.
        </p>

        <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-4">
          <Field label="Chi nhánh xuất (trừ kho)">
            <Select value={fromBranchId} onChange={(e) => setFromBranchId(e.target.value)} options={branchOptions} />
          </Field>
          <Field label="Chi nhánh nhận (cộng kho)">
            <Select value={toBranchId} onChange={(e) => setToBranchId(e.target.value)} options={branchOptions} />
          </Field>
          <Field label="Sản phẩm">
            <Select value={productId} onChange={(e) => setProductId(e.target.value)} options={productOptions} />
          </Field>
          <Field label="Số lượng chuyển">
            <Input type="number" min={1} value={quantity} onChange={(e) => setQuantity(e.target.value)} />
          </Field>
        </div>

        {error && (
          <div role="alert" className="mt-4 flex items-center gap-2 rounded-lg bg-bad/10 px-3 py-2.5 text-sm font-medium text-bad">
            <TriangleAlert size={16} className="shrink-0" /> {error}
          </div>
        )}

        <div className="mt-5 flex flex-wrap gap-3">
          <Button
            icon={ArrowLeftRight}
            loading={busyMode === 'commit'}
            disabled={!!busyMode && busyMode !== 'commit'}
            onClick={() => runTransfer(false)}
          >
            Chuyển kho (2PC Commit)
          </Button>
          <Button
            variant="secondary"
            icon={RotateCcw}
            loading={busyMode === 'rollback'}
            disabled={!!busyMode && busyMode !== 'rollback'}
            onClick={() => runTransfer(true)}
          >
            Thử Rollback 2PC (Demo nguyên tử)
          </Button>
        </div>
      </Card>

      {result && (
        <Card
          title="Kết quả thực thi giao dịch phân tán"
          action={
            <Badge tone={result.rolledBack ? 'warn' : 'ok'}>
              {result.rolledBack ? 'Đã ROLLBACK toàn bộ' : 'Đã COMMIT đồng thời'}
            </Badge>
          }
        >
          <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2 text-sm">
              <span className="flex items-center gap-2 font-semibold text-ink">
                {result.rolledBack ? (
                  <RotateCcw size={16} className="text-warn" />
                ) : (
                  <CheckCircle2 size={16} className="text-ok" />
                )}
                {result.message}
              </span>
              <span className="text-xs tabular-nums text-ink/60">
                {result.methodUsed} · {result.durationMs} ms · {formatDateTimeSeconds(result.executedAt)}
              </span>
            </div>

            <div className="grid gap-4 md:grid-cols-2">
              <div className="rounded-xl border border-ink/10 bg-bg p-4">
                <p className="text-xs font-semibold uppercase tracking-wide text-ink/50">
                  Kho nguồn · {result.fromBranchId} ({result.fromSiteId})
                </p>
                <p className="mt-1 text-sm font-semibold text-ink">
                  {result.productId} {result.productName ? `— ${result.productName}` : ''}
                </p>
                <div className="mt-3 flex items-baseline gap-3 text-sm">
                  <span className="text-ink/60">Trước:</span>
                  <strong className="text-lg tabular-nums text-ink">{result.beforeFromQuantity}</strong>
                  <span className="text-ink/40">→</span>
                  <span className="text-ink/60">Sau:</span>
                  <strong className={`text-lg tabular-nums ${result.rolledBack ? 'text-ink' : 'text-bad'}`}>
                    {result.afterFromQuantity}
                  </strong>
                </div>
              </div>

              <div className="rounded-xl border border-ink/10 bg-bg p-4">
                <p className="text-xs font-semibold uppercase tracking-wide text-ink/50">
                  Kho đích · {result.toBranchId} ({result.toSiteId})
                </p>
                <p className="mt-1 text-sm font-semibold text-ink">
                  {result.productId} {result.productName ? `— ${result.productName}` : ''}
                </p>
                <div className="mt-3 flex items-baseline gap-3 text-sm">
                  <span className="text-ink/60">Trước:</span>
                  <strong className="text-lg tabular-nums text-ink">{result.beforeToQuantity}</strong>
                  <span className="text-ink/40">→</span>
                  <span className="text-ink/60">Sau:</span>
                  <strong className={`text-lg tabular-nums ${result.rolledBack ? 'text-ink' : 'text-ok'}`}>
                    {result.afterToQuantity}
                  </strong>
                </div>
              </div>
            </div>
          </div>
        </Card>
      )}
    </div>
  )
}
