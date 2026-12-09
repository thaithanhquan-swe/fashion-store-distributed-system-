import { useMemo, useState } from 'react'
import { AlertTriangle, RefreshCw, ShieldAlert } from 'lucide-react'
import { Badge, Button, Card, DataTable, Select, Spinner } from '../../components/ui'
import { formatDateTimeSeconds } from '../../utils/format'

// Hiển thị danh sách xung đột Merge Replication đọc từ MSmerge_conflicts_info trên Central.
export default function SiteConflictsTab({ conflicts, loading, error, onReload }) {
  const [tableFilter, setTableFilter] = useState('ALL')

  const rows = useMemo(() => {
    const list = conflicts ?? []
    if (tableFilter === 'ALL') return list
    return list.filter((c) => c.tableName === tableFilter)
  }, [conflicts, tableFilter])

  const columns = [
    {
      key: 'occurredAt',
      header: 'Thời gian',
      render: (r) => <span className="whitespace-nowrap tabular-nums">{formatDateTimeSeconds(r.occurredAt)}</span>,
    },
    {
      key: 'siteName',
      header: 'Site xung đột',
      render: (r) => (
        <div>
          <p className="whitespace-nowrap font-semibold text-ink">{r.siteName}</p>
          <p className="text-xs text-ink/50">{r.publication}</p>
        </div>
      ),
    },
    {
      key: 'tableName',
      header: 'Bảng / Mã',
      render: (r) => (
        <div>
          <span className="font-semibold text-ink">{r.tableName}</span>
          {r.recordId && <span className="ml-1.5 rounded bg-ink/5 px-1.5 py-0.5 text-xs font-semibold text-ink/70">{r.recordId}</span>}
        </div>
      ),
    },
    {
      key: 'conflictType',
      header: 'Loại',
      render: (r) => <Badge tone={r.conflictType === 1 ? 'warn' : 'bad'}>{r.conflictTypeLabel}</Badge>,
    },
    {
      key: 'winnerSummary',
      header: 'Bên thắng (Winner · Central 100.0)',
      render: (r) => <span className="text-xs font-medium text-ok">{r.winnerSummary || 'Central giữ bản chính'}</span>,
    },
    {
      key: 'loserSummary',
      header: 'Bên thua (Loser · Site 75.0)',
      render: (r) => (
        <span className="text-xs text-ink/70">{r.loserSummary || r.originDatasource || '—'}</span>
      ),
    },
    {
      key: 'reason',
      header: 'Chi tiết SQL Server',
      render: (r) => <p className="max-w-xs text-xs text-ink/60">{r.reason || '—'}</p>,
    },
  ]

  return (
    <div className="space-y-4">
      <Card title="Quy trình test Merge Conflict nhanh (4 bước ngay trên Web)">
        <ol className="grid gap-2 text-sm text-ink/80 md:grid-cols-2">
          <li>1. Qua tab <strong>Kết nối &amp; Đồng bộ</strong>, bấm <strong>Tạm dừng tự động</strong> ở 1 site (ví dụ Site Quận 7).</li>
          <li>2. Sửa cùng 1 khách hàng (ví dụ <code className="rounded bg-ink/5 px-1">KH001</code>) trên Web Central và trên Web Q7 với 2 giá trị khác nhau.</li>
          <li>3. Bật lại <strong>Bật tự động</strong> rồi bấm <strong>Đồng bộ ngay</strong> ở thẻ Site đó và đợi 3–5 giây.</li>
          <li>4. Mở tab này bấm <strong>Làm mới</strong>: Central (Priority 100.0) thắng Site (Priority 75.0) và log hiện ngay bên dưới.</li>
        </ol>
      </Card>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <ShieldAlert size={18} className="text-warn" />
          <h2 className="text-sm font-bold text-ink">Nhật ký xung đột Merge Replication</h2>
          <Badge tone={rows.length > 0 ? 'warn' : 'neutral'}>{rows.length} bản ghi</Badge>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="w-48">
            <Select
              value={tableFilter}
              onChange={(e) => setTableFilter(e.target.value)}
              options={[
                { value: 'ALL', label: 'Tất cả bảng xung đột' },
                { value: 'KhachHang', label: 'Chỉ bảng KhachHang' },
              ]}
            />
          </div>
          <Button variant="secondary" icon={RefreshCw} onClick={onReload}>
            Làm mới
          </Button>
        </div>
      </div>

      {error ? (
        <div role="alert" className="flex items-center gap-2 rounded-xl bg-bad/10 px-4 py-3 text-sm font-medium text-bad">
          <AlertTriangle size={16} className="shrink-0" /> {error}
        </div>
      ) : loading && !conflicts ? (
        <Spinner label="Đang tải nhật ký xung đột..." />
      ) : (
        <DataTable
          columns={columns}
          rows={rows}
          rowKey="id"
          pageSize={6}
          emptyText="Chưa ghi nhận xung đột đồng bộ nào"
        />
      )}
    </div>
  )
}
