# Fashion Store Distributed System

Đồ án **Cơ sở dữ liệu phân tán – Quản lý chuỗi cửa hàng thời trang**.

Tài liệu này giữ trọng tâm **thuần túy vào phần phân tán** (kiến trúc 4 máy, phân mảnh, replication, linked server, giao dịch phân tán 2PC và các khái niệm cần nắm lúc setup).

Tài liệu tham khảo khác trong repo:

- [Trạng thái & kế hoạch](docs/PROJECT_STATUS.md) — **nguồn sự thật duy nhất**
- [Thiết kế kiến trúc](docs/architecture.md)
- [Hướng dẫn triển khai 4 máy (Runbook chi tiết)](docs/setup.md)
- [Đối chiếu mẫu giảng viên](docs/gap-analysis.md)
- [Thiết kế backend](backend/README.md) · [Thiết kế frontend](frontend/README.md)

Hệ thống mô phỏng **3 cửa hàng** và **1 máy chủ trung tâm** triển khai trên **4 máy tính**:

- Máy 1: Central Server (`CN0` – `Fashion_Central`)
- Máy 2: Store A – Quận 1 (`CN1` – `Fashion_Store`)
- Máy 3: Store B – Quận 7 (`CN2` – `Fashion_Store`)
- Máy 4: Store C – Thủ Đức (`CN3` – `Fashion_Store`)

Các máy kết nối với nhau qua **Radmin VPN**, **SQL Server Linked Server** và **Merge Replication (Mô hình B1)** trên named instance `FASHION` (cổng TCP cố định `14333`).

---

# 1. Mục tiêu phân tán của đề tài

Hệ thống tập trung giải quyết các bài toán cốt lõi của **Cơ sở dữ liệu phân tán**:

- Phân bố dữ liệu trên nhiều máy (4 node).
- Phân mảnh dữ liệu theo chi nhánh (ngang nguyên thủy + ngang dẫn xuất).
- Nhân bản (Replication) dữ liệu dùng chung và đồng bộ 2 chiều (Merge Replication – Mô hình B1).
- Truy vấn dữ liệu phân tán giữa các Site qua Linked Server (`UNION ALL`, tên 4 phần).
- Bán hàng cục bộ tại từng chi nhánh, khóa tồn kho chống bán âm (Concurrency).
- Giao dịch phân tán nguyên tử 2 pha (**2PC / MSDTC**) khi điều chuyển kho giữa các chi nhánh.
- Hoạt động độc lập (offline) khi Central mất kết nối và tự đồng bộ lại khi có mạng.

Luồng nghiệp vụ phân tán chính:

```text
Bán hàng tại Site (cục bộ)
        ↓
Khóa tồn & cập nhật TonKho (SERIALIZABLE / UPDLOCK)
        ↓
Đồng bộ 2 chiều về Central (Merge Agent / Linked Server)
        ↓
Central tổng hợp & truy vấn toàn chuỗi
```

---

# 2. Kiến trúc hệ thống

```text
                         MÁY 1
                    CENTRAL SERVER
             Fashion_Central + Distributor
                   (Mã CN: CN0)
                          │
                     Radmin VPN
                          │
           ┌──────────────┼──────────────┐
           │              │              │
           ▼              ▼              ▼

        MÁY 2          MÁY 3          MÁY 4
      STORE A Q1     STORE B Q7    STORE C THỦ ĐỨC
     Fashion_Store  Fashion_Store  Fashion_Store
         CN1            CN2            CN3
```

Mô hình kết nối hình sao (Hub-and-Spoke):

```text
Q1 (CN1) ──────┐
               │
Q7 (CN2) ──────┼──── CENTRAL (CN0)
               │
THỦ ĐỨC (CN3) ─┘
```

Các Site **không bắt buộc kết nối trực tiếp với nhau**. Central đóng vai trò trung tâm điều phối đồng bộ và tổng hợp truy vấn toàn hệ thống.

---

# 3. Phân chia 4 máy & Quy tắc trong suốt

| Máy   | Vai trò           | Database          | Mã chi nhánh | Vai trò phân tán |
| ----- | ----------------- | ----------------- | ------------ | ---------------- |
| Máy 1 | Central Server    | `Fashion_Central` | `CN0`        | Publisher + Distributor + Tổng hợp báo cáo |
| Máy 2 | Store A – Quận 1  | `Fashion_Store`   | `CN1`        | Subscriber + Ghi giao dịch cục bộ Q1 |
| Máy 3 | Store B – Quận 7  | `Fashion_Store`   | `CN2`        | Subscriber + Ghi giao dịch cục bộ Q7 |
| Máy 4 | Store C – Thủ Đức | `Fashion_Store`   | `CN3`        | Subscriber + Ghi giao dịch cục bộ Thủ Đức |

> **Quy tắc trong suốt (Location & Replication Transparency):**
> 1. **Tên CSDL ở cả 3 site phải giống hệt nhau (`Fashion_Store`)** — không dùng tên riêng `Fashion_Q1`, `Fashion_Q7`, `Fashion_ThuDuc`.
> 2. **Tên Linked Server cố định theo đích:** `SITE_Q1`, `SITE_Q7`, `SITE_THUDUC` (trên Central) và `CENTRAL` (trên mỗi site).
>
> Nhờ đó, câu truy vấn 4 phần (`SITE_Q1.Fashion_Store.dbo.TonKho`) hay Stored Procedure viết một lần chạy được đồng nhất trên mọi site mà không cần sửa đường dẫn.

---

# 4. Phân bố 8 bảng trong hệ thống phân tán

Schema dùng chung (`database/common.sql`) gồm **8 bảng**, phân loại theo vai trò phân tán:

| Bảng | Loại phân bố | Cách phân mảnh / nhân bản | Nơi ghi chính |
| --- | --- | --- | --- |
| `SanPham` | Dùng chung (không lọc) | Nhân bản từ Central → 3 Site (Site chỉ đọc) | Central |
| `KhachHang` | Dùng chung (không lọc) | Nhân bản **2 chiều** giữa Central ↔ 3 Site | Central & 3 Site |
| `ChiNhanh` | Cục bộ (**không publish**) | Central giữ 4 dòng (`CN0`–`CN3`); mỗi Site tự có 1 dòng của mình | Tự tạo khi chạy script DB |
| `NhanVien` | Phân mảnh **ngang nguyên thủy** | Lọc theo `MaChiNhanh` (`CN1` / `CN2` / `CN3`) | Central → Site |
| `TonKho` | Phân mảnh **ngang nguyên thủy** | Lọc theo `MaChiNhanh` (`CN1` / `CN2` / `CN3`) | Site sở hữu ↔ Central |
| `HoaDon` | Phân mảnh **ngang nguyên thủy** | Lọc theo `MaChiNhanh` (`CN1` / `CN2` / `CN3`) | Site sở hữu → Central |
| `ChiTietHoaDon` | Phân mảnh **ngang dẫn xuất** | Join Filter theo `HoaDon.MaHoaDon` | Site sở hữu → Central |
| `TaiKhoan` | Phân mảnh **ngang dẫn xuất** | Join Filter theo `NhanVien.MaNhanVien` (Site chỉ đọc để đăng nhập offline) | Central → Site |

---

# 5. Phân bố dữ liệu tại từng Site

## Store A – Quận 1 (`CN1`)

Database: `Fashion_Store` — chỉ chứa dữ liệu thuộc `MaChiNhanh = 'CN1'`:

```text
TonKho (MaChiNhanh = 'CN1')
HoaDon (MaChiNhanh = 'CN1')
NhanVien (MaChiNhanh = 'CN1')
ChiTietHoaDon (của các HoaDon thuộc CN1)
TaiKhoan (của các NhanVien thuộc CN1)
+ Toàn bộ SanPham, KhachHang dùng chung
```

## Store B – Quận 7 (`CN2`)

Database: `Fashion_Store` — chỉ chứa dữ liệu thuộc `MaChiNhanh = 'CN2'`.

## Store C – Thủ Đức (`CN3`)

Database: `Fashion_Store` — chỉ chứa dữ liệu thuộc `MaChiNhanh = 'CN3'`.

---

# 6. Phân mảnh dữ liệu (Fragmentation)

## 6.1. Phân mảnh ngang nguyên thủy (`TonKho`, `HoaDon`, `NhanVien`)

Chia theo thuộc tính `MaChiNhanh` của chính bảng đó:

```text
TonKho_Q1     = TonKho WHERE MaChiNhanh = 'CN1'
TonKho_Q7     = TonKho WHERE MaChiNhanh = 'CN2'
TonKho_ThuDuc = TonKho WHERE MaChiNhanh = 'CN3'
```

Ví dụ phân tán tồn kho cho sản phẩm `SP001`:

```text
CN1 | SP001 | 10   (lưu tại Q1)
CN2 | SP001 | 5    (lưu tại Q7)
CN3 | SP001 | 8    (lưu tại Thủ Đức)
```

`HoaDon` và `NhanVien` cũng phân mảnh ngang tương tự:

```text
CN1 → Site Q1 (Fashion_Store)
CN2 → Site Q7 (Fashion_Store)
CN3 → Site Thủ Đức (Fashion_Store)
```

## 6.2. Phân mảnh ngang dẫn xuất (`ChiTietHoaDon`, `TaiKhoan`)

`ChiTietHoaDon` không có cột `MaChiNhanh`, nên được phân mảnh dẫn xuất dựa trên `HoaDon` (`MaHoaDon`). Tương tự, `TaiKhoan` phân mảnh dẫn xuất dựa trên `NhanVien` (`MaNhanVien`):

```text
HoaDon Q7-HD000001 thuộc CN2
        ↓
ChiTietHoaDon của Q7-HD000001
        ↓
chỉ lưu tại Site Q7 (Fashion_Store)
```

## 6.3. Ba quy tắc kiểm chứng & Định danh toàn cục

1. **Đầy đủ (Completeness):** Tổng các mảnh ở 3 site không bỏ sót bản ghi nào của 3 chi nhánh.
2. **Tái thiết (Reconstruction):** Dùng `UNION ALL` ghép dữ liệu 3 site thu lại đúng dữ liệu toàn chuỗi.
3. **Tách biệt (Disjointness):** Dữ liệu `CN1`, `CN2`, `CN3` không trùng lặp chéo giữa các site (`partition_options = 2`).

**Tránh đụng khóa chính khi nhiều site cùng ghi:**

- Seed data dùng tiền tố site: `Q1-KH001`, `Q7-KH001`, `TD-KH001` và `Q1-HD000001`, `Q7-HD000001`, `TD-HD000001`.
- Backend khi bán hàng sinh mã hóa đơn dạng `<MaChiNhanh>-HD<random>` (ví dụ `CN1-HD...`).
- Bảng `KhachHang` bỏ ràng buộc `UNIQUE(SoDienThoai)` (thay bằng non-clustered index); `TaiKhoan.MaTaiKhoan` dùng `IDENTITY(1,1) NOT FOR REPLICATION`.

## 6.4. Vì sao dùng Phân mảnh ngang mà không dùng Phân mảnh dọc?

| Tiêu chí | Phân mảnh ngang *(Dự án đang dùng)* | Phân mảnh dọc *(Không dùng)* |
| --- | --- | --- |
| **Cách chia** | Chia theo **dòng** (`WHERE MaChiNhanh = 'CN1'\|'CN2'\|'CN3'`) | Chia theo **cột** (nhóm cột A ở máy này, nhóm cột B + khóa chính ở máy khác) |
| **Khớp nghiệp vụ chuỗi cửa hàng** | 3 cửa hàng có **cùng nghiệp vụ**, chỉ khác dữ liệu của chi nhánh nào → mỗi site giữ đủ cột cho các dòng của mình | Chỉ hợp khi các phòng ban dùng các tập cột rời nhau, không hợp mô hình đa chi nhánh |
| **Hoạt động Offline** | Site có đủ 100% cột để bán hàng, lập hóa đơn, trừ kho cục bộ khi mất mạng Central | Phải `JOIN` xuyên mạng sang máy khác mới lấy đủ cột → mất Central là giao dịch bị chặn |
| **Đồng nhất Schema & Code** | Cả 4 máy dùng chung schema `common.sql` (giữ tính trong suốt cho JPA entity & SP) | Mỗi máy có tập cột khác nhau, phá vỡ cấu trúc dùng chung |
| **Tái thiết & Replication** | Tái thiết đơn giản bằng `UNION ALL`; Merge Replication hỗ trợ sẵn qua *Subset Filter* & *Join Filter* | Tái thiết phải `JOIN` khóa chính qua mạng (tốn chi phí, phức tạp khóa ngoại) |

> Dù mật khẩu `TaiKhoan` thường gợi ý tách dọc ở Central, dự án vẫn giữ đủ cột và phân mảnh **ngang dẫn xuất** theo `NhanVien` để nhân viên tại site **vẫn đăng nhập và bán hàng được khi mất kết nối Central**.

---

# 7. Replication dữ liệu (Mô hình B1 – Merge Replication)

Dự án chốt **Merge Replication theo Mô hình B1** (`database/replication.sql`): **site là nguồn ghi trực tiếp của chi nhánh mình**, Merge Agent đồng bộ **2 chiều** với Central.

> **Vì sao chọn Merge Replication thay vì Transactional Replication?**
> Transactional Replication chỉ đẩy **1 chiều** (Publisher → Subscriber), khiến site không tự ghi cục bộ và không bán được khi mất Central. Merge Replication hỗ trợ **ghi 2 chiều** và **hoạt động offline**: khi mất mạng, thay đổi được giữ trong metadata tại site và tự hợp nhất về Central khi có mạng lại.

Ví dụ khách hàng `Q7-KH001` được tạo tại Quận 7:

```text
Site Q7 (Fashion_Store)
     ↓  Tạo Q7-KH001 (cục bộ)
Merge Agent (đồng bộ lên Central)
     ↓
Central (Fashion_Central)
     ↓  Merge Agent (phát tán xuống các site còn lại)
Q1 + Thủ Đức (nhận Q7-KH001)
```

Nhờ đó khách đã mua tại Q7 vẫn được nhận diện khi sang mua tại Q1 hoặc Thủ Đức.

## 7.1. Giải thích các khái niệm Replication lúc Setup

Hình dung Merge Replication như hệ thống **tòa soạn báo 2 chiều**:

| Khái niệm | Giải thích dễ hiểu & Vai trò trong dự án |
| --- | --- |
| **Publisher** | *Nhà xuất bản gốc* — Máy Central (`Fashion_Central`), nơi giữ dữ liệu toàn chuỗi và phát hành các gói đồng bộ. |
| **Distributor** | *Kho điều phối trung chuyển* — CSDL `distribution` đặt cục bộ ngay trên Central, lưu cấu hình và lịch sử đồng bộ (`max_distretention = 720` giờ = 30 ngày; nếu site offline quá lâu sẽ hết hạn và phải khởi tạo lại). |
| **Subscriber** | *Đại lý chi nhánh* — 3 máy site (`Fashion_Store` tại Q1, Q7, Thủ Đức). Trong Mô hình B1, Subscriber vừa nhận dữ liệu vừa **tự ghi cục bộ** rồi gửi ngược lên Central. |
| **Publication** | *Gói xuất bản* — Tập hợp các bảng và bộ lọc cấp cho từng site. Dự án có **3 Publication riêng**: `Pub_Fashion_Store_Q1` (`CN1`), `Pub_Fashion_Store_Q7` (`CN2`), `Pub_Fashion_Store_ThuDuc` (`CN3`). |
| **Article** | *Từng bảng nằm trong Publication* (7 bảng: `SanPham`, `KhachHang`, `NhanVien`, `TonKho`, `HoaDon`, `TaiKhoan`, `ChiTietHoaDon`). Bảng `ChiNhanh` **không** làm Article vì mỗi site tự tạo 1 dòng riêng. |
| **Subset Filter** | *Bộ lọc ngang nguyên thủy* — Điều kiện `WHERE MaChiNhanh = 'CN1'\|'CN2'\|'CN3'` gắn lên `NhanVien`, `TonKho`, `HoaDon` để mỗi site chỉ nhận dòng của mình (`SanPham`, `KhachHang` không lọc). |
| **Join Filter** | *Bộ lọc nối bảng (dẫn xuất)* — Lọc gián tiếp cho bảng không có `MaChiNhanh`: `ChiTietHoaDon` nối `HoaDon` qua `MaHoaDon` (`flt_ChiTietHoaDon_HoaDon`); `TaiKhoan` nối `NhanVien` qua `MaNhanVien` (`flt_TaiKhoan_NhanVien`). |
| **Push Subscription** | *Đăng ký kiểu đẩy từ Central* — Toàn bộ **Merge Agent chạy tập trung trên Central** rồi kết nối xuống 3 site (khác *Pull* là site tự chạy Agent). Nhờ đó chỉ cần quản lý SQL Server Agent ở máy Central. |
| **Snapshot Agent** | *Tạo ảnh chụp ban đầu* — Chụp schema + dữ liệu khởi tạo theo đúng bộ lọc rồi xuất vào thư mục chia sẻ `\\<IP_CENTRAL>\REPLDATA` (SMB port `445`) để đổ xuống site lần đầu (và làm mới định kỳ 12 giờ). |
| **Merge Agent** | *Người vận chuyển 2 chiều* — Chạy định kỳ mỗi **5 phút/lần** (do `SQLAgent$FASHION` trên Central chạy), đối chiếu các thay đổi `INSERT/UPDATE/DELETE` và gộp 2 chiều qua tài khoản `distributed_user`. |
| **Cột `rowguid`** | *Mã định danh dòng toàn cục* — Kiểu `uniqueidentifier ROWGUIDCOL` bắt buộc phải có trên mọi bảng Article (đã khai báo sẵn ở cả 8 bảng trong `common.sql`) để Merge theo dõi lịch sử sửa/xóa của từng dòng trên nhiều máy. |
| **Conflict Resolution** | *Phân xử xung đột khi sửa trùng* — Khi 2 nơi sửa cùng 1 dòng `KhachHang` trước khi kịp đồng bộ: Merge dùng độ ưu tiên (**Publisher `100.00` > Subscriber `75.00`**), bản thua ghi vào *Replication Monitor → Conflicts*; còn SP đồng bộ thủ công (`sp_DongBoKhachHang`) dùng quy tắc **Last-In-Wins** theo cột `LastModified`. |

---

# 8. Dữ liệu nào KHÔNG chia sẻ giữa các Site?

Các bảng nghiệp vụ theo chi nhánh **không** nhân bản chéo giữa Q1, Q7 và Thủ Đức:

```text
TonKho        (Q1 chỉ thấy CN1, Q7 chỉ thấy CN2, Thủ Đức chỉ thấy CN3)
HoaDon        (Q1 chỉ thấy CN1, Q7 chỉ thấy CN2, Thủ Đức chỉ thấy CN3)
ChiTietHoaDon (đi theo HoaDon của site đó)
```

Ví dụ Q7 bán 2 sản phẩm `SP001`: `TonKho` của Q7 giảm `10 → 8`, hóa đơn `Q7-HD...` tạo tại Q7 và được Merge Agent đẩy về **Central** để tổng hợp báo cáo; **Q1 và Thủ Đức hoàn toàn không bị trộn dữ liệu hóa đơn hay tồn kho của Q7**.

---

# 9. Central Server làm gì?

Database: `Fashion_Central` (Máy 1)

Central có nhiệm vụ:

- Đóng vai trò **Publisher + Distributor** điều phối Merge Replication tới 3 site.
- Kết nối tới `SITE_Q1`, `SITE_Q7`, `SITE_THUDUC` qua Linked Server.
- Truy vấn dữ liệu phân tán toàn chuỗi (`UNION ALL`) và cung cấp 3 View tổng hợp: `v_TonKho_ToanBo`, `v_HoaDon_ToanBo`, `v_DoanhThu_TheoChiNhanh`.
- Điều phối giao dịch chuyển kho phân tán giữa các site (`sp_ChuyenKho_PhanTan` dùng 2PC/MSDTC).

Central **không thay thế database cục bộ `Fashion_Store` của các Site**.

---

# 10. Nếu Central mất kết nối thì sao?

Vì mỗi Site có database `Fashion_Store` riêng (Mô hình B1 + Merge Replication), chi nhánh **vẫn hoạt động cục bộ bình thường**:

```text
Mất kết nối Central
        ↓
Site Q7 vẫn xem tồn kho CN2
        ↓
Vẫn đăng nhập offline (nhờ TaiKhoan đã replicate về site)
        ↓
Vẫn bán hàng, tạo HoaDon + ChiTietHoaDon, trừ TonKho tại Q7
        ↓
Khi Central có mạng lại → Merge Agent tự đồng bộ bù dữ liệu về Central
```

---

# 11. Nghiệp vụ bán hàng & Kiểm soát đồng thời (Concurrency)

Luồng bán hàng cục bộ tại một site (`SalesService.checkout` chạy ở mức cô lập **`SERIALIZABLE`**):

```text
Nhân viên chọn sản phẩm
        ↓
Khóa dòng tồn kho (PESSIMISTIC_WRITE / UPDLOCK, ROWLOCK)
        ↓
Kiểm tra TonKho tại chi nhánh đủ số lượng?
    /              \
 Không              Có
   │                 │
   ▼                 ▼
Báo hết hàng     Tạo HoaDon (<MaCN>-HD...)
                    ↓
                 Tạo ChiTietHoaDon
                    ↓
                 Trừ TonKho cục bộ
                    ↓
                 Commit (tránh tồn âm / Lost Update)
```

---

# 12. Giao dịch phân tán 2PC (MSDTC) — So sánh với các giao thức khác

Ngoài Merge Replication (đồng bộ bất đồng bộ), đề tài bắt buộc chứng minh **Distributed Transaction** cho nghiệp vụ cần nguyên tử tức thời trên nhiều máy, ví dụ chuyển kho từ Q1 sang Q7 (`sp_ChuyenKho_PhanTan` dùng `BEGIN DISTRIBUTED TRANSACTION` + `SET XACT_ABORT ON`).

## 12.1. 2PC (Two-Phase Commit — Cam kết 2 pha) là gì?

**2PC** đảm bảo một giao dịch chạm vào nhiều SQL Server sẽ **hoặc tất cả cùng thành công, hoặc tất cả cùng hủy bỏ (rollback)**. **MSDTC** (Microsoft Distributed Transaction Coordinator) đóng vai trò **Coordinator** điều phối 2 site (**Participants**) theo 2 pha:

```text
   Central (Coordinator - MSDTC)
       │
       ├──► Pha 1 (Prepare): Hỏi SITE_Q1 & SITE_Q7 "Thực hiện tạm + khóa dòng xong chưa, sẵn sàng commit?"
       │       ├── SITE_Q1 trả lời YES (đủ tồn kho, đã khóa) / hoặc NO (lỗi)
       │       └── SITE_Q7 trả lời YES (đã cộng tạm, ghi log) / hoặc NO (lỗi)
       │
       └──► Pha 2 (Commit / Abort):
               ├── Nếu TẤT CẢ = YES ──► Ra lệnh COMMIT đồng loạt trên cả Q1 & Q7
               └── Nếu CÓ ÍT NHẤT 1 NO ──► Ra lệnh ROLLBACK cả 2 site (không site nào đổi dữ liệu)
```

## 12.2. Có những giao thức khác nào — vì sao không dùng mà chọn 2PC?

| Phương án thay thế | Cơ chế | Vì sao không dùng cho chuyển kho liên site (và chọn 2PC)? |
| --- | --- | --- |
| **Ghi rời rạc qua Linked Server (không 2PC)** | Chạy 2 lệnh `UPDATE` độc lập ở Q1 rồi Q7 | Nếu Q1 trừ xong mà Q7 lỗi (mất mạng, thiếu dòng), Q1 mất hàng còn Q7 không nhận → **vi phạm Atomicity**. |
| **Three-Phase Commit (3PC)** | Thêm pha *Pre-Commit* ở giữa để giảm nguy cơ treo lock nếu Coordinator sập | Tăng thêm vòng truyền mạng qua VPN, vẫn gặp rủi ro khi chia cắt mạng (network partition), và **SQL Server / MSDTC chỉ hỗ trợ gốc chuẩn 2PC**, không hỗ trợ 3PC. |
| **Saga (Giao dịch bù trừ)** | Tách thành các giao dịch cục bộ + queue; bước sau lỗi thì chạy lệnh bù trừ bước trước | Phải tự code queue, retry, compensating transaction phức tạp ở backend và chỉ đạt *eventual consistency* (trong lúc chưa bù xong vẫn đọc thấy số liệu lệch giữa 2 kho). |
| **Merge Replication / Outbox** | Đẩy dữ liệu bất đồng bộ theo chu kỳ | Không tạo ra sự thống nhất tức thời trong cùng 1 transaction liên server (dự án dùng Merge cho bán offline & đồng bộ nền, còn chuyển kho liên chi nhánh dùng **2PC** để đảm bảo **ACID mạnh**). |

> **Khác biệt cốt lõi:** Merge Replication cho phép **hoạt động offline** (đồng bộ sau), còn **2PC bắt buộc cả 2 site và MSDTC phải đang online thông suốt** tại thời điểm thực thi.

---

# 13. Trigger bảo vệ & Tài khoản `distributed_user`

- **Validate chi nhánh (`trg_HoaDon_ValidateBranch`):** Chặn site chèn/sửa `HoaDon` mang `MaChiNhanh` khác với chi nhánh của site đó.
- **Guard Delete (`INSTEAD OF DELETE`):** Chặn xóa trực tiếp trên các bảng nhân bản (`trg_*_NoDelete` ở Site và `trg_*_GuardDelete` ở Central cho `SanPham`, `KhachHang`, `NhanVien`, `TaiKhoan`).
- **Vì sao phải dùng `distributed_user` giống nhau trên cả 4 máy?**
  - Mọi trigger bảo vệ đều có dòng `IF SYSTEM_USER = 'distributed_user' RETURN;`.
  - Merge Agent và Linked Server đăng nhập bằng `distributed_user` để được phép đồng bộ (kể cả xóa/cập nhật) mà không bị trigger cục bộ chặn. Nếu sai mật khẩu giữa các máy, Replication và Linked Server sẽ báo `Login failed`.

---

# 14. Cấu trúc `database/` & Ý nghĩa các file SQL phân tán

```text
database/
├── linked-servers.sql       Linked Server 4 chiều (SITE_Q1, SITE_Q7, SITE_THUDUC, CENTRAL — port 14333)
├── common.sql               DDL dùng chung 8 bảng (có rowguid, LastModified, NOT FOR REPLICATION)
├── Fashion_Central.sql      Tạo DB Fashion_Central + distributed_user + trigger guard + 3 view tổng hợp
├── central-procs.sql        SP phân tán tên 4 phần + sp_ChuyenKho_PhanTan (2PC)
├── replication.sql          Distributor + 3 Merge publications + join filters + push subscriptions
├── seed.sql                 Dữ liệu mẫu (100 SP, 300 TonKho, 15 KH, 10 NV & TK, 7 HĐ tiền tố site)
└── sites/
    ├── Fashion_Store.sql    Tạo DB Fashion_Store (chạy cả 3 site, mở đúng :setvar CN1/CN2/CN3)
    └── site-procs.sql       SP kéo/đẩy thủ công từ site lên CENTRAL
```

> - `common.sql` được `:r` tự động bởi `Fashion_Central.sql` và `sites/Fashion_Store.sql`, **không chạy riêng**.
> - 3 file cũ `Fashion_Q1.sql` / `Fashion_Q7.sql` / `Fashion_TD.sql` đã bị xóa để tuân thủ quy tắc trong suốt (`Fashion_Store`).

---

# 15. Hạ tầng mạng & Những khái niệm hay nhầm lúc Setup

## 15.1. Kết nối Radmin VPN

Cả 4 máy tham gia cùng một mạng Radmin VPN (IP tham khảo của nhóm):

| Máy   | Vai trò | Radmin IP (gắn port instance `FASHION`) |
| ----- | ------- | --------------------------------------- |
| Máy 1 | Central | `26.13.244.22,14333` |
| Máy 2 | Q1      | `26.186.136.11,14333` |
| Máy 3 | Q7      | `26.10.141.36,14333` |
| Máy 4 | Thủ Đức | `26.143.138.168,14333` |

## 15.2. Named Instance `FASHION` (cổng `14333`) vs Default Instance (`1433`)

- Mỗi máy chạy song song instance mặc định (`MSSQLSERVER`, cổng `1433`) và named instance **`FASHION`** (cổng TCP cố định **`14333`**).
- **Cùng máy:** dùng `localhost\FASHION` (hoặc `localhost,14333`). Không gõ `localhost` trơn vì sẽ trỏ nhầm vào `1433`.
- **Qua mạng (Linked Server / Replication / JDBC):** khuyến nghị **`<IP>,14333`**. Nếu dùng `<IP>\FASHION`, máy đích bắt buộc phải chạy dịch vụ **SQL Server Browser** và mở thêm **UDP `1434`** để hỏi cổng.

## 15.3. Cấu hình SQL Server, Agent, Share & MSDTC trên cả 4 máy

1. **Edition:** Dùng **SQL Server Developer hoặc Standard** — **không dùng Express** (bản Express không có SQL Server Agent và không làm được Publisher/Distributor).
2. **TCP/IP (`FASHION`):** Trong *SQL Server Configuration Manager → Protocols for FASHION → TCP/IP → IPAll*, xóa trắng `TCP Dynamic Ports`, đặt `TCP Port = 14333`, rồi restart service `SQL Server (FASHION)`.
3. **Mixed Authentication:** Bật *SQL Server and Windows Authentication mode* + bật login `sa`, restart service.
4. **SQL Server Agent (`SQLAgent$FASHION`):** Bật `Start` và đặt `Automatic` (bắt buộc để chạy Snapshot Agent & Merge Agent).
5. **Firewall & Snapshot Share:**
   - Mở inbound **TCP `14333`** trên cả 4 máy (`Test-NetConnection <IP> -Port 14333` → `TcpTestSucceeded : True`).
   - Trên Central tạo và share thư mục snapshot: `D:\ReplData` → `\\<IP_CENTRAL>\REPLDATA` (SMB port `445`; nếu Radmin VPN đang ở profile Public thì chuyển sang **Private** để không bị chặn File Sharing).
6. **MSDTC (cho 2PC):** Bật *Network DTC Access* (`Allow Inbound`, `Allow Outbound`) trong `dcomcnfg`, mở firewall cho MSDTC (TCP `135` + RPC) và restart service `msdtc`.

---

# 16. Quy ước & Tạo Linked Server

Toàn bộ project cố định 4 tên Linked Server (tránh dùng `MAY1`..`MAY4`):

- Tại **Central** tạo 3 Linked Server: `SITE_Q1`, `SITE_Q7`, `SITE_THUDUC` (trỏ `Fashion_Store`, cổng `14333`).
- Tại **mỗi Site** tạo 1 Linked Server: `CENTRAL` (trỏ `Fashion_Central`, cổng `14333`).

Ví dụ cấu hình bằng T-SQL (script đầy đủ nằm trong `database/linked-servers.sql`, dùng provider `MSOLEDBSQL`, `rpc out = true`, login `distributed_user`):

```sql
USE master;
GO

EXEC master.dbo.sp_addlinkedserver
    @server     = N'SITE_Q7',
    @srvproduct = N'',
    @provider   = N'MSOLEDBSQL',
    @datasrc    = N'<IP_Q7>,14333',
    @catalog    = N'Fashion_Store',
    @provstr    = N'TrustServerCertificate=yes;';

EXEC master.dbo.sp_addlinkedsrvlogin
    @rmtsrvname  = N'SITE_Q7',
    @useself     = N'FALSE',
    @locallogin  = NULL,
    @rmtuser     = N'distributed_user',
    @rmtpassword = N'<DISTRIBUTED_PASSWORD>';

EXEC master.dbo.sp_serveroption @server = N'SITE_Q7', @optname = N'rpc out', @optvalue = N'true';
GO
```

## Test Linked Server & Truy vấn phân tán toàn hệ thống

```sql
-- Kiểm tra kết nối từ Central
EXEC sp_testlinkedserver N'SITE_Q1';
EXEC sp_testlinkedserver N'SITE_Q7';
EXEC sp_testlinkedserver N'SITE_THUDUC';

-- Truy vấn phân tán 4 phần gom tồn kho từ 3 site
SELECT 'Q1' AS Site, * FROM SITE_Q1.Fashion_Store.dbo.TonKho
UNION ALL
SELECT 'Q7' AS Site, * FROM SITE_Q7.Fashion_Store.dbo.TonKho
UNION ALL
SELECT 'TD' AS Site, * FROM SITE_THUDUC.Fashion_Store.dbo.TonKho;
```

---

# 17. Thứ tự Setup Database phân tán

Mọi lệnh `sqlcmd` phải đứng trong thư mục `database/` và thêm `-f 65001` (UTF-8):

```powershell
cd database
sqlcmd -S localhost\FASHION -E -i <ten_file.sql> -b -f 65001
```

| Bước | Script | Chạy trên | Lưu ý phân tán |
| :---: | --- | --- | --- |
| 1 | `linked-servers.sql` | Central (`Role="central"`) & 3 Site (`Role="site"`) | Tạo trước để các SP tên 4 phần biên dịch được |
| 2 | `Fashion_Central.sql` | Central | Tạo `Fashion_Central`, `:r common.sql`, trigger guard, views |
| 3 | `sites\Fashion_Store.sql` | 3 Site (mở đúng 1 khối `CN1`/`CN2`/`CN3`) | Tạo `Fashion_Store`, `:r common.sql`, trigger chi nhánh & chỉ đọc |
| 4 | `central-procs.sql` | Central | Tạo 5 SP phân tán (gồm `sp_ChuyenKho_PhanTan` 2PC) |
| 5 | `sites\site-procs.sql` | 3 Site (sửa `:setvar SiteBranch`) | Tạo 3 SP đồng bộ thủ công tới `CENTRAL` |
| 6 | `seed.sql` | Central | Nạp 100 SP, 300 tồn kho, 15 KH, 10 NV/TK, 7 HĐ mẫu |
| 7 | `replication.sql` | Central | Cấu hình Distributor, 3 Merge Publications, Push Subscriptions & Snapshot |

> **Kết nối ứng dụng Backend/Frontend với node phân tán:** Mỗi máy trỏ Spring Boot vào SQL Server cục bộ cổng `14333` (`Fashion_Central` trên Central hoặc `Fashion_Store` trên Site). Trên giao diện (`/admin/sites`) và API (`SiteController`: `/api/sites`, `/api/sites/{siteId}/ping`, `/api/sites/{siteId}/sync`, `/api/sites/sync-log`) có sẵn công cụ kiểm tra độ trễ Linked Server và theo dõi trạng thái Merge Agent.

---

# 18. Nguyên tắc làm việc & Bảo mật Git

Không tự ý thay đổi ở từng máy lẻ (phá vỡ tính trong suốt và đồng bộ schema của Merge Replication):

- Tên database (`Fashion_Central`, `Fashion_Store`)
- Tên bảng, tên cột (đặc biệt `rowguid`, `LastModified`), Primary Key, Foreign Key
- Mã chi nhánh (`CN0`, `CN1`, `CN2`, `CN3`) và Tên Linked Server (`CENTRAL`, `SITE_Q1`, `SITE_Q7`, `SITE_THUDUC`)

**Không commit lên Git:** mật khẩu `sa`, mật khẩu `distributed_user` thật, mật khẩu Radmin VPN, `JWT_SIGNER_KEY`, `.env`, `application.properties`. Trong các file cấu hình mẫu, giữ placeholder hoặc kiểm tra `git diff` trước khi push.

---

# 19. Nội dung & Luồng demo phân tán đề xuất

Tối thiểu phải chứng minh đủ **10 tiêu chí** (chi tiết lệnh kiểm tra xem `docs/setup.md` mục 9):

1. 4 máy kết nối Radmin VPN thông suốt qua cổng `14333`.
2. Central truy vấn được cả 3 Site qua Linked Server (`SITE_Q1`, `SITE_Q7`, `SITE_THUDUC`).
3. `TonKho` phân mảnh ngang theo chi nhánh (`CN1` / `CN2` / `CN3`).
4. `HoaDon` phân mảnh ngang theo chi nhánh.
5. `ChiTietHoaDon` (và `TaiKhoan`) phân mảnh dẫn xuất theo bảng cha.
6. `KhachHang` replication 2 chiều giữa các Site.
7. Bán hàng cục bộ tại một Site → tồn kho tại Site đó giảm (khóa `SERIALIZABLE` / `UPDLOCK`).
8. Central xem được dữ liệu toàn hệ thống (`UNION ALL` và view tổng hợp).
9. Giao dịch chuyển kho liên site bằng **2PC** (`sp_ChuyenKho_PhanTan`): commit cùng đổi, lỗi cùng rollback.
10. Ngắt kết nối Central → Site vẫn bán hàng và trừ tồn kho cục bộ → kết nối lại → Merge Agent tự đồng bộ bù.

Luồng demo gợi ý tại Quận 7 (`CN2`):

```text
1. Bán hàng & tồn kho:
   SP001 tại Q7 tồn = 10 → bán 2 → tạo HoaDon + ChiTietHoaDon → TonKho Q7 còn 8
   → Merge Agent đẩy về Central thấy hóa đơn mới (Q1 & Thủ Đức không thấy)

2. Replication 2 chiều KhachHang:
   Tạo KH mới tại Q7 → Merge Agent đẩy lên Central → Q1 & Thủ Đức nhận được KH mới

3. Distributed Transaction (2PC):
   Chạy sp_ChuyenKho_PhanTan chuyển 5 SP001 từ Q1 → Q7 (test cả trường hợp ROLLBACK)

4. Hoạt động Offline:
   Ngắt kết nối Central → Q7 vẫn bán hàng, cập nhật TonKho → bật Central lại → tự đồng bộ bù
```
