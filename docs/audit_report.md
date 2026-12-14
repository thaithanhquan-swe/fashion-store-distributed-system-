# Báo cáo kiểm tra toàn diện — Fashion Store Distributed System
> Cập nhật lần cuối: 2026-11-22 | Reviewer: Antigravity Agent

---

## Tổng quan nhanh

| Hạng mục | Trạng thái | Ghi chú |
|---|---|---|
| SQL Database (schema, trigger, view, SP) | ✅ Hoàn chỉnh | 8 bảng, rowguid, triggers, 3 publications |
| Replication script | ✅ Hoàn chỉnh | Merge B1, 3 pubs theo chi nhánh (7 article/pub) |
| Linked Server script | ✅ Hoàn chỉnh | Central↔3 site, whitelist validated |
| Backend API (Spring Boot) | ✅ Hoàn chỉnh | 13 controller, ~55 endpoint, JWT, SERIALIZABLE |
| Frontend (React + Vite) | ✅ Hoàn chỉnh | 30+ trang, Site Monitor real API |
| Seed data | ✅ Hoàn chỉnh | 100 SP, 300 TonKho, 15 KH, 10 NV |
| Tài liệu kỹ thuật | 🟡 Có nhưng thiếu ERD/sơ đồ | setup.md 79KB, architecture.md, gap-analysis.md |
| Deploy thực tế 4 máy | ❌ Chưa | Script đã sẵn sàng, cần thực thi trên máy thật |

---

## 1. Lớp SQL — Phân tích chi tiết

### 1.1 Schema (common.sql — 12.7 KB)

| Kiểm tra | Kết quả |
|---|---|
| 8 bảng đủ (ChiNhanh, SanPham, KhachHang, NhanVien, TaiKhoan, HoaDon, ChiTietHoaDon, TonKho) | ✅ |
| `rowguid uniqueidentifier ROWGUIDCOL` trên tất cả 8 bảng | ✅ |
| `IDENTITY NOT FOR REPLICATION` trên TaiKhoan.MaTaiKhoan | ✅ |
| FK đầy đủ (9 ràng buộc) | ✅ |
| Index hỗ trợ replication (HoaDon_MaChiNhanh_NgayLap, NhanVien_MaChiNhanh, KhachHang_SoDienThoai) | ✅ |
| `LastModified datetime2(3)` cho Last-In-Wins conflict | ✅ trên KhachHang, NhanVien, HoaDon |
| Check constraint `SoLuongTon >= 0` | ✅ |

> [!NOTE] Cột `rowguid` được thêm đúng vào **tất cả 8 bảng** (xem comment "2026-11-03" trong replication.sql). Đây là điều kiện bắt buộc để Merge Replication hoạt động với `@pre_creation_cmd = N'none'`.

### 1.2 Fashion_Central.sql (9 KB)

| Kiểm tra | Kết quả |
|---|---|
| DB RECOVERY FULL | ✅ |
| Login `distributed_user` (Fashion@123456, CHECK_POLICY=OFF) | ✅ |
| INSTEAD OF DELETE triggers (SanPham, KhachHang, NhanVien, TaiKhoan) | ✅ |
| Bypass `distributed_user` trong mọi trigger | ✅ |
| View `v_TonKho_ToanBo` (tồn kho toàn hệ thống) | ✅ |
| View `v_HoaDon_ToanBo` (hóa đơn toàn hệ thống) | ✅ |
| View `v_DoanhThu_TheoChiNhanh` (doanh thu mỗi chi nhánh) | ✅ |
| 4 chi nhánh seed (CN0, CN1, CN2, CN3) | ✅ |

### 1.3 Fashion_Store.sql — Site (8.1 KB)

| Kiểm tra | Kết quả |
|---|---|
| DB RECOVERY FULL | ✅ |
| Login `distributed_user` | ✅ |
| `trg_HoaDon_ValidateBranch` (AFTER INSERT,UPDATE) với bypass `distributed_user` | ✅ |
| INSTEAD OF DELETE NoDelete triggers (4 bảng: SanPham, KhachHang, NhanVien, TaiKhoan) | ✅ |
| Bypass `distributed_user` trong mọi trigger | ✅ |
| `sp_CapNhatTonKho` (local inventory update, auto-create nếu thiếu row) | ✅ |
| `:setvar SiteBranch / SiteBranchName / SiteAddress / SitePhone` config dễ chỉnh | ✅ |

### 1.4 central-procs.sql (13.1 KB)

| Stored Procedure | Mô tả | Kết quả |
|---|---|---|
| `sp_DongBoSanPham` | Push SanPham Central→3 site (UPDATE + INSERT WHERE NOT EXISTS) | ✅ |
| `sp_DongBoKhachHang` | MERGE từ 3 site vào Central (Last-In-Wins via LastModified) | ✅ |
| `sp_DongBoNhanVien_TaiKhoan` | MERGE NhanVien+TaiKhoan cho từng site (dynamic SQL, whitelist validated) | ✅ |
| `sp_DongBoHoaDon` | Pull HoaDon+ChiTietHoaDon từ 3 site về Central (INSERT WHERE NOT EXISTS) | ✅ |
| `sp_ChuyenKho_PhanTan` | Chuyển kho phân tán 2PC giữa Q1 và Q7 qua MSDTC | ✅ (Đã bổ sung) |

> [!TIP] `sp_DongBoNhanVien_TaiKhoan` dùng dynamic SQL với whitelist `NOT IN (N'SITE_Q1', N'SITE_Q7', N'SITE_THUDUC')` → đã ngăn SQL injection.

### 1.5 site-procs.sql (5.7 KB)

| Stored Procedure | Mô tả | Kết quả |
|---|---|---|
| `sp_DongBoKhachHang` | MERGE từ Central.KhachHang → site (Last-In-Wins) | ✅ |
| `sp_DongBoNhanVien_TaiKhoan` | MERGE NhanVien+TaiKhoan từ Central (Last-In-Wins) | ✅ |
| `sp_DongBoHoaDon` | Push HoaDon+ChiTietHoaDon lên Central (INSERT WHERE NOT EXISTS) | ✅ |

### 1.6 replication.sql (15.7 KB)

| Kiểm tra | Kết quả |
|---|---|
| Pre-check `rowguid` trên 8 bảng (THROW nếu thiếu) | ✅ |
| Distributor cục bộ trên Central | ✅ |
| 3 pub theo chi nhánh `Pub_Fashion_Store_Q1/Q7/ThuDuc`, mỗi pub **7 article** | ✅ |
| `SanPham`, `KhachHang` — nhân bản toàn phần, không lọc (dùng chung cho cả 3 site) | ✅ |
| `NhanVien`, `TonKho`, `HoaDon` — subset filter `MaChiNhanh = 'CNx'` | ✅ |
| `ChiNhanh` — **không publish**; mỗi site tự insert 1 dòng của mình trong `sites/Fashion_Store.sql` | ✅ (theo thiết kế) |
| `TaiKhoan`, `ChiTietHoaDon` — phân mảnh dẫn xuất qua join filter | ✅ |
| Join filter ChiTietHoaDon → HoaDon | ✅ |
| Join filter TaiKhoan → NhanVien | ✅ |
| Push subscription từ Central cho cả 3 site | ✅ |
| `sp_addpublication_snapshot` cho mỗi publication | ✅ |
| `is_merge_published = TRUE` đặt đúng | ✅ |
| SnapshotShare `\\26.13.244.22\REPLDATA` | ✅ |
| IP subscriber đúng (Q1=26.186.136.11, Q7=26.10.141.36, TD=26.143.138.168) | ✅ |

### 1.7 linked-servers.sql (5.3 KB)

| Kiểm tra | Kết quả |
|---|---|
| Central → SITE_Q1, SITE_Q7, SITE_THUDUC (SP OLEDB, port 14333) | ✅ |
| Site → CENTRAL (SP OLEDB, port 14333) | ✅ |
| RPC + RPC OUT = TRUE | ✅ |
| Data Access = TRUE | ✅ |

---

## 2. Lớp Backend (Spring Boot, Java 21)

### 2.1 Danh sách controller (13 controllers, ~55 endpoints)

| Controller | Chức năng | Trạng thái |
|---|---|---|
| `AuthenticationController` | Login, refresh token | ✅ |
| `AccountController` | CRUD tài khoản, đổi role | ✅ |
| `BranchController` | CRUD chi nhánh | ✅ |
| `CustomerController` | CRUD khách hàng + tìm kiếm | ✅ |
| `EmployeeController` | CRUD nhân viên + filter | ✅ |
| `InventoryController` | Xem tồn kho, nhập hàng, cảnh báo thấp | ✅ |
| `InvoiceController` | Xem hóa đơn + chi tiết | ✅ |
| `ProductController` | CRUD sản phẩm | ✅ |
| `SalesController` | POS: check stock + checkout | ✅ |
| `DashboardController` | Admin/Manager/Staff dashboard | ✅ |
| `StatisticsController` | Doanh thu, top sản phẩm, nhân viên bán | ✅ |
| `RoleController` | List roles | ✅ |
| **`SiteController`** | **Giám sát site, ping, sync, nhật ký** | ✅ **MỚI** |

### 2.2 SiteService — điểm nổi bật

`SiteService.java` (653 dòng) là file quan trọng nhất cho yêu cầu "kiểm tra kết nối site":

- **Tự phát hiện vai trò**: DB name chứa "central" → Central role; ngược lại → Site role
- **Ping qua linked server**: `EXEC master.dbo.sp_testlinkedserver N'SITE_Q1'` với timeout 3 giây
- **Replication metadata**: Đọc `distribution.dbo.MSmerge_agents` + `sp_replmonitorhelpmergesession` → trả về thời gian sync cuối, số thay đổi chờ
- **Cache 3 giây**: Tránh flood ping
- **Fallback graceful**: Nếu không có DB distribution (site) → trả `pending=null` thay vì lỗi
- **syncSite**:
  - Nếu Central: khởi động Merge Agent job (`msdb.dbo.sp_start_job`)
  - Nếu Site: gọi các SP đồng bộ thủ công qua linked server CENTRAL

### 2.3 Cải tiến mã sinh hóa đơn theo phân mảnh (`SalesService.java`)

Đã cập nhật sinh `invoiceId` có prefix chi nhánh:
```java
String branchCode = branch.getBranchId() != null ? branch.getBranchId().trim() : "CN";
int remaining = 20 - (branchCode.length() + 3);
String randomPart = UUID.randomUUID().toString().replace("-", "").toUpperCase();
if (remaining > 0 && remaining <= randomPart.length()) {
    randomPart = randomPart.substring(0, remaining);
}
String invoiceId = branchCode + "-HD" + randomPart;
```
Ví dụ: `CN1-HD9A8B7C6D5E4F` (đúng 20 ký tự của `varchar(20)`), phân biệt rõ ràng hóa đơn được tạo từ site nào khi đồng bộ về Central.

---

## 3. Lớp Frontend (React + Vite)

### 3.1 Danh sách trang (30 trang)

| Nhóm | Trang | Trạng thái |
|---|---|---|
| Auth | LoginPage, ProfilePage, ChangePasswordModal, ErrorPages | ✅ |
| Admin | BranchListPage, BranchDetailPage, **SiteStatusPage** | ✅ |
| Accounts | AccountListPage, AccountFormModal, ChangeRoleModal | ✅ |
| Products | ProductListPage, ProductFormModal | ✅ |
| Customers | CustomerListPage, CustomerDetailPage, CustomerFormModal | ✅ |
| Employees | EmployeeListPage, EmployeeFormModal | ✅ |
| Inventory | InventoryPage, LowStockPage | ✅ |
| Invoices | InvoiceListPage, InvoiceDetailPage | ✅ |
| POS | PosPage, CheckoutModal | ✅ |
| Dashboard | AdminDashboardPage, ManagerDashboardPage | ✅ |
| Statistics | StatisticsPage, RevenueComparisonPage, TopProductsPage, EmployeeSalesPage | ✅ |
| Misc | Placeholder | ✅ |

### 3.2 SiteStatusPage — đã kết nối API thật

`SiteStatusPage.jsx` (258 dòng) gọi `siteService.js` với 5 endpoint thật:
- `GET /api/sites` — danh sách site + trạng thái
- `GET /api/sites/summary` — tóm tắt thanh topbar
- `GET /api/sites/sync-log` — nhật ký Merge Agent
- `POST /api/sites/{id}/ping` — ping qua linked server
- `POST /api/sites/{id}/sync` — trigger đồng bộ

**Auto-refresh mỗi 10 giây**, hiển thị bảng phân mảnh dữ liệu, nhật ký đồng bộ theo bảng.

---

## 4. Đối chiếu yêu cầu giảng viên

### 4.1 Yêu cầu SQL (11 tiêu chí)

| # | Yêu cầu | Trạng thái | File |
|---|---|---|---|
| 1 | Môi trường 4 máy: Agent, non-Express, firewall, TCP, mixed auth | 🟡 Script xong | `linked-servers.sql`, `replication.sql` |
| 2 | Publication / Subscription (Merge Replication) | ✅ Script đầy đủ | `replication.sql` |
| 3 | **Phân mảnh ngang** (MaChiNhanh) + phân mảnh dẫn xuất (ChiTietHoaDon → HoaDon) | ✅ | `common.sql` schema + replication filter |
| 4 | 3 quy tắc phân mảnh: đầy đủ, tái thiết, tách biệt | ✅ Thiết kế đúng | `docs/architecture.md` |
| 5 | **Linked Server** (4-part names, RPC=ON) | ✅ | `linked-servers.sql`, `central-procs.sql` |
| 6 | **Quy tắc trong suốt** (tên linked server cố định, app không đổi) | ✅ | Linked server names hardcoded |
| 7 | SP UNION gom dữ liệu từ nhiều site | ✅ | `sp_DongBoHoaDon`, view `v_TonKho_ToanBo`, `v_HoaDon_ToanBo` |
| 8 | SP tìm/sửa/xóa xuyên server kiểu IF EXISTS | ✅ | `sp_DongBoSanPham` (WHERE NOT EXISTS), `sp_DongBoKhachHang` (MERGE) |
| 9 | **Trigger đồng bộ + kiểm soát** (guard delete, validate branch) | ✅ | `Fashion_Central.sql`, `Fashion_Store.sql` |
| 10 | Tài liệu 7.1→7.5, 3.5→3.8 | 🟡 Có setup.md, thiếu ERD chuẩn | `docs/setup.md`, `docs/architecture.md` |
| 11 | Chức năng nghiệp vụ + giao diện | ✅ Đầy đủ | Backend 13 controller, Frontend 30 trang |

### 4.2 10 tiêu chí demo

| # | Tiêu chí | Code sẵn sàng | Deploy thực tế |
|---|---|---|---|
| 1 | 4 máy kết nối qua Radmin VPN | Script đủ | ❌ Chưa chạy |
| 2 | Central truy cập 3 site qua linked server | ✅ Script | ❌ Chưa deploy |
| 3 | Tồn kho phân mảnh theo chi nhánh | ✅ Schema + filter | ❌ |
| 4 | Hóa đơn phân mảnh theo chi nhánh | ✅ | ❌ |
| 5 | ChiTietHoaDon phân mảnh dẫn xuất theo HoaDon | ✅ Join filter | ❌ |
| 6 | KhachHang nhân bản 2 chiều (3 pub chi nhánh + sp_DongBoKhachHang) | ✅ | ❌ |
| 7 | Bán hàng tại site (POS page → SalesService) | ✅ | 🟡 Local only |
| 8 | Tồn kho giảm sau bán (SERIALIZABLE tx) | ✅ | 🟡 Local only |
| 9 | Central xem toàn hệ thống (views, SiteStatusPage) | ✅ | 🟡 Local only |
| 10 | Site hoạt động khi mất Central | ✅ Thiết kế đúng (local Fashion_Store) | ❌ Chưa demo thực |

---

## 5. Kiến trúc phân tán — Sơ đồ luồng

```mermaid
flowchart TD
    subgraph Central ["Central (26.13.244.22:14333)\nFashion_Central"]
        C_DB[(Fashion_Central)]
        C_DIST[(distribution)]
        C_VIEWS[/"v_TonKho_ToanBo\nv_HoaDon_ToanBo\nv_DoanhThu_TheoChiNhanh"/]
        C_PROCS["sp_DongBoSanPham\nsp_DongBoKhachHang\nsp_DongBoNhanVien_TaiKhoan\nsp_DongBoHoaDon\nsp_ChuyenKho_PhanTan"]
    end

    subgraph Q1 ["Site Q1 (26.186.136.11:14333)\nFashion_Store CN1"]
        Q1_DB[(Fashion_Store)]
    end
    subgraph Q7 ["Site Q7 (26.10.141.36:14333)\nFashion_Store CN2"]
        Q7_DB[(Fashion_Store)]
    end
    subgraph TD ["Site Thủ Đức (26.143.138.168:14333)\nFashion_Store CN3"]
        TD_DB[(Fashion_Store)]
    end

    C_DB --- "Merge 2 chiều · Pub_Fashion_Store_Q1\n(SanPham, KhachHang + 5 bảng lọc CN1)" --- Q1_DB
    C_DB --- "Merge 2 chiều · Pub_Fashion_Store_Q7\n(SanPham, KhachHang + 5 bảng lọc CN2)" --- Q7_DB
    C_DB --- "Merge 2 chiều · Pub_Fashion_Store_ThuDuc\n(SanPham, KhachHang + 5 bảng lọc CN3)" --- TD_DB

    C_DB -- "Linked Server\nSITE_Q1/Q7/THUDUC" --> Q1_DB
    C_DB --> Q7_DB
    C_DB --> TD_DB

    Q1_DB -- "Linked Server CENTRAL" --> C_DB
    Q7_DB --> C_DB
    TD_DB --> C_DB
```

### Phân mảnh

| Bảng | Loại | Nơi ghi | Nơi đọc |
|---|---|---|---|
| SanPham | Nhân bản toàn phần | Central | Mọi site |
| KhachHang | Nhân bản 2 chiều | Mọi site | Mọi site |
| ChiNhanh | Phân mảnh ngang (1 dòng/site) | Mỗi site tự quản | — |
| NhanVien | Phân mảnh ngang (MaChiNhanh) | Central | Site riêng |
| TaiKhoan | Phân mảnh dẫn xuất (theo NhanVien) | Central | Site riêng |
| TonKho | Phân mảnh ngang (MaChiNhanh) | Từng site | Central (tổng hợp) |
| HoaDon | Phân mảnh ngang (MaChiNhanh) | Từng site | Central (tổng hợp) |
| ChiTietHoaDon | Phân mảnh dẫn xuất (theo HoaDon) | Từng site | Central (tổng hợp) |

---

## 6. Danh sách việc cần làm còn lại

### Chuẩn bị trước khi demo
- [ ] Chạy `git add -A && git commit -m "feat: site monitoring, branch invoiceId and distributed sp"` để lưu các thay đổi mới
- [ ] Bổ sung sơ đồ ERD vào `docs/architecture.md` (nếu giảng viên yêu cầu nộp file thiết kế)

### Demo thực tế (trên 4 máy qua Radmin VPN)
- [ ] Chạy `linked-servers.sql` trên Central (role=central) và trên mỗi site (role=site)
- [ ] Chạy `Fashion_Central.sql` → `seed.sql` → `central-procs.sql` → `replication.sql` trên Central
- [ ] Chạy `Fashion_Store.sql` → `site-procs.sql` trên mỗi site
- [ ] Khởi động SQL Server Agent, chạy snapshot ban đầu
- [ ] Demo tính tự trị cục bộ: ngắt kết nối mạng Central, site vẫn bán hàng và trừ kho bình thường
- [ ] Khôi phục kết nối: kiểm tra Merge Replication tự động đồng bộ hóa đơn về Central

---

*Báo cáo sinh bởi Antigravity Agent — 2026-11-22*

