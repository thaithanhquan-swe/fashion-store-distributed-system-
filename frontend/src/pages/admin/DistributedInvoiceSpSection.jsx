import { useEffect, useMemo, useState } from 'react'
import { CheckCircle2, FileSearch, ListChecks, Pencil, Trash2, TriangleAlert } from 'lucide-react'
import { Badge, Button, Card, ConfirmModal, DataTable, Field, Input, Select, Spinner } from '../../components/ui'
import { formatDateTimeSeconds, formatMoney } from '../../utils/format'
import { listInvoices } from '../../services/invoiceService'
import {
  deleteDistributedInvoice,
  listDistributedInvoices,
  searchDistributedInvoice,
  updateDistributedInvoiceStatus,
} from '../../services/siteService'

const STATUS_OPTIONS = [
  { value: 'DA_THANH_TOAN', label: 'Đã thanh toán (DA_THANH_TOAN)' },
  { value: 'DA_HUY', label: 'Đã hủy (DA_HUY)' },
  { value: 'CHO_XU_LY', label: 'Chờ xử lý (CHO_XU_LY)' },
]

const STATUS_TONE = {
  DA_THANH_TOAN: 'ok',
  DA_HUY: 'bad',
  CHO_XU_LY: 'warn',
}

// Giao diện gọi trực tiếp 4 Stored Procedure phân tán trên HoaDon (database/distributed-sp.sql):
// sp_DanhSachHoaDon_ToanBo, sp_TimHoaDon, sp_CapNhatHoaDon, sp_XoaHoaDon.
export default function DistributedInvoiceSpSection() {
  const [listLoading, setListLoading] = useState(false)
  const [listError, setListError] = useState('')
  const [listResult, setListResult] = useState(null)

  const [suggestedInvoices, setSuggestedInvoices] = useState([])
  const [invoiceIdInput, setInvoiceIdInput] = useState('')
  const [newStatus, setNewStatus] = useState('DA_HUY')
  const [searchLoading, setSearchLoading] = useState(false)
  const [searchResult, setSearchResult] = useState(null)

  const [actionBusy, setActionBusy] = useState('') // '' | 'update' | 'delete'
  const [actionNotice, setActionNotice] = useState(null) // { tone, text, methodUsed }
  const [deleteTarget, setDeleteTarget] = useState(null)

  // Tải sẵn vài mã hóa đơn có sẵn để làm gợi ý bấm chọn nhanh (khỏi phải gõ tay mã dài).
  useEffect(() => {
    let alive = true
    listInvoices()
      .then((items) => {
        if (!alive) return
        setSuggestedInvoices(items)
        setInvoiceIdInput((cur) => (cur ? cur : (items[0]?.invoiceId ?? '')))
      })
      .catch(() => {})
    return () => {
      alive = false
    }
  }, [])

  // Danh sách mã hóa đơn gợi ý thả xuống ngay trong ô nhập (ưu tiên có đủ CN1 / CN2 / CN3).
  const quickPickInvoices = useMemo(() => {
    const source = listResult?.invoices?.length ? listResult.invoices : suggestedInvoices
    if (!source.length) return []
    const seenIds = new Set()
    return source.filter((item) => {
      if (seenIds.has(item.invoiceId)) return false
      seenIds.add(item.invoiceId)
      return true
    })
  }, [listResult, suggestedInvoices])

  const formatApiError = (message) => {
    if (!message) return 'Không thực hiện được yêu cầu.'
    if (message.trim() === 'Lỗi hệ thống') {
      return 'Lỗi hệ thống (hãy khởi động lại backend Central để nạp 4 API mới).'
    }
    return message
  }

  const handleListAll = async () => {
    setListLoading(true)
    setListError('')
    try {
      const res = await listDistributedInvoices()
      setListResult(res)
      if (!invoiceIdInput && res?.invoices?.length > 0) {
        setInvoiceIdInput(res.invoices[0].invoiceId)
      }
    } catch (err) {
      setListError(formatApiError(err.message))
    } finally {
      setListLoading(false)
    }
  }

  const handleSearch = async (targetId) => {
    const id = (targetId ?? invoiceIdInput).trim()
    if (!id) {
      setActionNotice({ tone: 'bad', text: 'Chọn 1 mã gợi ý bên dưới hoặc nhập mã hóa đơn cần tìm.' })
      return
    }
    setInvoiceIdInput(id)
    setSearchLoading(true)
    setActionNotice(null)
    try {
      const res = await searchDistributedInvoice(id)
      setSearchResult(res)
      if (res?.found && res?.invoice?.status) {
        setNewStatus(res.invoice.status === 'DA_THANH_TOAN' ? 'DA_HUY' : 'DA_THANH_TOAN')
      }
    } catch (err) {
      setActionNotice({ tone: 'bad', text: formatApiError(err.message) })
    } finally {
      setSearchLoading(false)
    }
  }

  const handleUpdateStatus = async (targetId, statusVal) => {
    const id = (targetId ?? invoiceIdInput).trim()
    const status = statusVal ?? newStatus
    if (!id) {
      setActionNotice({ tone: 'bad', text: 'Chọn 1 mã gợi ý hoặc nhập mã hóa đơn cần cập nhật.' })
      return
    }
    setActionBusy('update')
    setActionNotice(null)
    try {
      const res = await updateDistributedInvoiceStatus(id, status)
      setActionNotice({ tone: 'ok', text: res.message, methodUsed: res.methodUsed })
      if (listResult) {
        const refreshed = await listDistributedInvoices()
        setListResult(refreshed)
      }
      if (searchResult?.invoiceId === id) {
        const refreshedSearch = await searchDistributedInvoice(id)
        setSearchResult(refreshedSearch)
      }
    } catch (err) {
      setActionNotice({ tone: 'bad', text: formatApiError(err.message) })
    } finally {
      setActionBusy('')
    }
  }

  const handleConfirmDelete = async () => {
    if (!deleteTarget) return
    const id = deleteTarget
    setActionBusy('delete')
    setActionNotice(null)
    try {
      const res = await deleteDistributedInvoice(id)
      setActionNotice({ tone: 'ok', text: res.message, methodUsed: res.methodUsed })
      setDeleteTarget(null)
      setSuggestedInvoices((prev) => prev.filter((item) => item.invoiceId !== id))
      if (searchResult?.invoiceId === id) {
        setSearchResult(null)
      }
      if (listResult) {
        const refreshed = await listDistributedInvoices()
        setListResult(refreshed)
      }
    } catch (err) {
      setActionNotice({ tone: 'bad', text: formatApiError(err.message) })
      setDeleteTarget(null)
    } finally {
      setActionBusy('')
    }
  }

  const columns = [
    {
      key: 'sourceSite',
      header: 'Nguồn Site',
      render: (r) => <Badge tone="accent">{r.sourceSite}</Badge>,
    },
    {
      key: 'invoiceId',
      header: 'Mã hóa đơn',
      render: (r) => (
        <button
          type="button"
          onClick={() => handleSearch(r.invoiceId)}
          className="cursor-pointer font-semibold text-accent hover:underline"
          title="Bấm để chạy sp_TimHoaDon cho mã này"
        >
          {r.invoiceId}
        </button>
      ),
    },
    { key: 'branchId', header: 'CN', width: '70px' },
    {
      key: 'totalAmount',
      header: 'Tổng tiền',
      align: 'right',
      render: (r) => <span className="font-semibold tabular-nums">{formatMoney(r.totalAmount)}</span>,
    },
    {
      key: 'createdAt',
      header: 'Ngày lập',
      render: (r) => <span className="text-xs tabular-nums text-ink/60">{formatDateTimeSeconds(r.createdAt)}</span>,
    },
    {
      key: 'status',
      header: 'Trạng thái',
      render: (r) => <Badge tone={STATUS_TONE[r.status] ?? 'neutral'}>{r.status}</Badge>,
    },
    {
      key: 'actions',
      header: 'Thao tác xuyên site',
      align: 'right',
      render: (r) => {
        const nextStatus = r.status === 'DA_THANH_TOAN' ? 'DA_HUY' : 'DA_THANH_TOAN'
        return (
          <div className="flex justify-end gap-1.5">
            <Button
              size="sm"
              variant="secondary"
              icon={Pencil}
              disabled={!!actionBusy}
              onClick={() => handleUpdateStatus(r.invoiceId, nextStatus)}
              title={`Chạy sp_CapNhatHoaDon sang ${nextStatus}`}
            >
              {nextStatus === 'DA_HUY' ? 'Hủy' : 'Mở lại'}
            </Button>
            <Button
              size="sm"
              variant="secondary"
              icon={Trash2}
              disabled={!!actionBusy}
              onClick={() => setDeleteTarget(r.invoiceId)}
              title="Chạy sp_XoaHoaDon trên đúng site đang giữ"
            >
              Xóa
            </Button>
          </div>
        )
      },
    },
  ]

  return (
    <Card
      title="2B. 4 Stored Procedure phân tán trên HoaDon (distributed-sp.sql)"
      action={
        <Button icon={ListChecks} loading={listLoading} onClick={handleListAll}>
          Gom hóa đơn 3 site (UNION ALL)
        </Button>
      }
    >
      <p className="mb-3 text-sm text-ink/60">
        Gọi trực tiếp 4 thủ tục phân tán trong <code className="rounded bg-ink/5 px-1">database/distributed-sp.sql</code>:{' '}
        <code className="rounded bg-ink/5 px-1">sp_DanhSachHoaDon_ToanBo</code>,{' '}
        <code className="rounded bg-ink/5 px-1">sp_TimHoaDon</code>,{' '}
        <code className="rounded bg-ink/5 px-1">sp_CapNhatHoaDon</code>,{' '}
        <code className="rounded bg-ink/5 px-1">sp_XoaHoaDon</code>.
      </p>

      <div className="mb-4 rounded-xl border border-ink/10 bg-bg/70 px-3.5 py-2.5 text-xs text-ink/70">
        <span className="font-semibold text-ink">Gợi ý test nhanh 3 bước:</span>{' '}
        <span>
          <strong>B1:</strong> Bấm <em>Gom hóa đơn 3 site</em> →{' '}
          <strong>B2:</strong> Chọn 1 mã trong ô <em>Mã hóa đơn</em> (hoặc bấm mã trong bảng) rồi bấm <em>Tìm (sp_TimHoaDon)</em> →{' '}
          <strong>B3:</strong> Bấm <em>Sửa / Hủy</em> (<em>sp_CapNhatHoaDon</em>) hoặc <em>Xóa</em> (<em>sp_XoaHoaDon</em>).
        </span>
      </div>

      <div className="mb-4 grid gap-3 md:grid-cols-[1.4fr_1fr_auto] md:items-end">
        <Field label="Mã hóa đơn (Tìm / Sửa / Xóa xuyên site)">
          <Input
            list="distributed-invoice-suggestions"
            placeholder="Chọn mã từ danh sách thả xuống hoặc nhập mã HĐ..."
            value={invoiceIdInput}
            onChange={(e) => setInvoiceIdInput(e.target.value)}
          />
          <datalist id="distributed-invoice-suggestions">
            {quickPickInvoices.map((item) => (
              <option key={item.invoiceId} value={item.invoiceId}>
                {item.branchId} · {item.status}
              </option>
            ))}
          </datalist>
        </Field>
        <Field label="Trạng thái mới (sp_CapNhatHoaDon)">
          <Select value={newStatus} onChange={(e) => setNewStatus(e.target.value)} options={STATUS_OPTIONS} />
        </Field>
        <div className="flex flex-wrap gap-2">
          <Button variant="secondary" icon={FileSearch} loading={searchLoading} onClick={() => handleSearch()}>
            Tìm (sp_TimHoaDon)
          </Button>
          <Button
            variant="secondary"
            icon={Pencil}
            loading={actionBusy === 'update'}
            disabled={!!actionBusy && actionBusy !== 'update'}
            onClick={() => handleUpdateStatus()}
          >
            Sửa
          </Button>
          <Button
            variant="secondary"
            icon={Trash2}
            disabled={!!actionBusy || !invoiceIdInput.trim()}
            onClick={() => setDeleteTarget(invoiceIdInput.trim())}
          >
            Xóa
          </Button>
        </div>
      </div>

      {actionNotice && (
        <div
          role="alert"
          className={`mb-4 flex flex-wrap items-center justify-between gap-2 rounded-lg px-3 py-2.5 text-sm font-medium ${
            actionNotice.tone === 'ok' ? 'bg-ok/10 text-ok' : 'bg-bad/10 text-bad'
          }`}
        >
          <span className="flex items-center gap-2">
            {actionNotice.tone === 'ok' ? <CheckCircle2 size={16} /> : <TriangleAlert size={16} />}
            {actionNotice.text}
          </span>
          {actionNotice.methodUsed && <span className="text-xs opacity-75">{actionNotice.methodUsed}</span>}
        </div>
      )}

      {searchResult && (
        <div className="mb-4 rounded-xl border border-ink/10 bg-bg p-4 text-sm">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="font-semibold text-ink">{searchResult.message}</span>
            <div className="flex flex-wrap items-center gap-2">
              <Badge tone={searchResult.found ? 'ok' : 'warn'}>
                {searchResult.found ? `Nơi tìm thấy: ${searchResult.foundAt}` : 'Không tìm thấy'}
              </Badge>
              <span className="text-xs text-ink/50">{searchResult.methodUsed}</span>
            </div>
          </div>
          {searchResult.found && searchResult.invoice && (
            <dl className="mt-3 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              <div>
                <dt className="text-xs text-ink/50">Mã HĐ · Chi nhánh</dt>
                <dd className="font-semibold text-ink">
                  {searchResult.invoice.invoiceId} ({searchResult.invoice.branchId})
                </dd>
              </div>
              <div>
                <dt className="text-xs text-ink/50">Tổng tiền</dt>
                <dd className="font-semibold tabular-nums text-ink">{formatMoney(searchResult.invoice.totalAmount)}</dd>
              </div>
              <div>
                <dt className="text-xs text-ink/50">Trạng thái</dt>
                <dd>
                  <Badge tone={STATUS_TONE[searchResult.invoice.status] ?? 'neutral'}>
                    {searchResult.invoice.status}
                  </Badge>
                </dd>
              </div>
              <div>
                <dt className="text-xs text-ink/50">Ngày lập</dt>
                <dd className="tabular-nums text-ink">{formatDateTimeSeconds(searchResult.invoice.createdAt)}</dd>
              </div>
            </dl>
          )}
        </div>
      )}

      {listError && (
        <div role="alert" className="mb-4 flex items-center gap-2 rounded-lg bg-bad/10 px-3 py-2.5 text-sm font-medium text-bad">
          <TriangleAlert size={16} className="shrink-0" /> {listError}
        </div>
      )}

      {listLoading && !listResult && <Spinner label="Đang gom hóa đơn từ 3 Linked Server..." />}

      {listResult && (
        <div className="space-y-3">
          <div className="flex flex-wrap items-center gap-2 text-xs">
            <Badge tone="ok">Tổng {listResult.invoices.length} hóa đơn</Badge>
            <Badge tone="neutral">{listResult.methodUsed}</Badge>
            {listResult.offlineSites?.length > 0 && (
              <Badge tone="warn">Bỏ qua site offline: {listResult.offlineSites.join(', ')}</Badge>
            )}
            <span className="ml-auto tabular-nums text-ink/50">
              Truy vấn lúc: {formatDateTimeSeconds(listResult.queriedAt)}
            </span>
          </div>

          <DataTable
            columns={columns}
            rows={listResult.invoices}
            rowKey="invoiceId"
            pageSize={8}
            emptyText="Chưa có hóa đơn nào từ các site đang online"
          />
        </div>
      )}

      {deleteTarget && (
        <ConfirmModal
          title="Xác nhận xóa hóa đơn xuyên site"
          message={`Chạy sp_XoaHoaDon để xóa vĩnh viễn hóa đơn ${deleteTarget} (và toàn bộ ChiTietHoaDon) trên đúng site đang giữ bản ghi?`}
          confirmLabel="Xóa hóa đơn"
          danger
          loading={actionBusy === 'delete'}
          onConfirm={handleConfirmDelete}
          onClose={() => setDeleteTarget(null)}
        />
      )}
    </Card>
  )
}
