-- =====================================================================
-- DISTRIBUTED STORED PROCEDURES (PDF mục 7–10, docs/setup.md mục 9.6)
--
-- Tạo 4 stored procedure phân tán chạy giống nhau trên cả 4 máy
-- (tính trong suốt — transparency):
--   1) sp_DanhSachHoaDon_ToanBo              : UNION ALL hóa đơn cả 3 site
--   2) sp_TimHoaDon @MaHoaDon                : tìm local -> Q1 -> Q7 -> Thủ Đức
--   3) sp_CapNhatHoaDon @MaHoaDon, @TrangThai: cập nhật đúng site đang giữ
--   4) sp_XoaHoaDon @MaHoaDon                : xóa ChiTietHoaDon rồi xóa HoaDon
--
-- Script tự tạo Linked Server SITE_Q1, SITE_Q7, SITE_THUDUC nếu máy hiện
-- tại chưa có (kể cả link loopback trỏ về chính máy đó).
-- Dùng sp_executesql + TRY/CATCH theo từng site để cài đặt được ngay cả
-- khi một số máy trạm đang tắt, đồng thời vẫn chạy truy vấn 4 phần thật
-- qua Linked Server khi gọi procedure.
--
-- Chạy từ thư mục `database/` (truyền -v ThisNode và LocalDB):
--   Central : sqlcmd -S localhost\FASHION -E -C -i distributed-sp.sql -b -f 65001 -v ThisNode="CENTRAL" LocalDB="Fashion_Central"
--   Site Q1 : sqlcmd -S localhost\FASHION -E -C -i distributed-sp.sql -b -f 65001 -v ThisNode="Q1"      LocalDB="Fashion_Store"
--   Site Q7 : sqlcmd -S localhost\FASHION -E -C -i distributed-sp.sql -b -f 65001 -v ThisNode="Q7"      LocalDB="Fashion_Store"
--   Site TD : sqlcmd -S localhost\FASHION -E -C -i distributed-sp.sql -b -f 65001 -v ThisNode="THUDUC"  LocalDB="Fashion_Store"
-- =====================================================================

USE [master];
GO

-- -------------------------------------------------
-- CONFIG — IP & tài khoản liên kết (khớp docs/setup.md)
-- Lưu ý: ThisNode và LocalDB truyền qua tham số -v của sqlcmd
-- -------------------------------------------------
:setvar Q1Host              "26.186.136.11,14333"
:setvar Q7Host              "26.10.141.36,14333"
:setvar TDHost              "26.132.58.176,14333"
:setvar DistributedPassword "Fashion@123456"
:setvar Provider            "MSOLEDBSQL"

DECLARE @ThisNode sysname       = UPPER(N'$(ThisNode)');
DECLARE @Provider sysname       = N'$(Provider)';
DECLARE @Password nvarchar(128) = N'$(DistributedPassword)';

DECLARE @Q1DataSrc sysname = CASE WHEN @ThisNode IN (N'Q1', N'CN1') THEN N'localhost,14333' ELSE N'$(Q1Host)' END;
DECLARE @Q7DataSrc sysname = CASE WHEN @ThisNode IN (N'Q7', N'CN2') THEN N'localhost,14333' ELSE N'$(Q7Host)' END;
DECLARE @TDDataSrc sysname = CASE WHEN @ThisNode IN (N'THUDUC', N'TD', N'CN3') THEN N'localhost,14333' ELSE N'$(TDHost)' END;

-- Tạo SITE_Q1 nếu chưa có
IF NOT EXISTS (SELECT 1 FROM sys.servers WHERE name = N'SITE_Q1')
BEGIN
    EXEC sp_addlinkedserver
        @server     = N'SITE_Q1',
        @srvproduct = N'',
        @provider   = @Provider,
        @datasrc    = @Q1DataSrc,
        @catalog    = N'Fashion_Store',
        @provstr    = N'Encrypt=Optional;TrustServerCertificate=Yes;';
    EXEC sp_addlinkedsrvlogin
        @rmtsrvname  = N'SITE_Q1',
        @useself     = N'FALSE',
        @locallogin  = NULL,
        @rmtuser     = N'distributed_user',
        @rmtpassword = @Password;
    EXEC sp_serveroption @server = N'SITE_Q1', @optname = N'rpc out', @optvalue = N'true';
    EXEC sp_serveroption @server = N'SITE_Q1', @optname = N'remote proc transaction promotion', @optvalue = N'true';
    PRINT N'Created linked server SITE_Q1 -> ' + @Q1DataSrc;
END
ELSE
    PRINT N'Linked server SITE_Q1 already exists (kept as-is).';

-- Tạo SITE_Q7 nếu chưa có
IF NOT EXISTS (SELECT 1 FROM sys.servers WHERE name = N'SITE_Q7')
BEGIN
    EXEC sp_addlinkedserver
        @server     = N'SITE_Q7',
        @srvproduct = N'',
        @provider   = @Provider,
        @datasrc    = @Q7DataSrc,
        @catalog    = N'Fashion_Store',
        @provstr    = N'Encrypt=Optional;TrustServerCertificate=Yes;';
    EXEC sp_addlinkedsrvlogin
        @rmtsrvname  = N'SITE_Q7',
        @useself     = N'FALSE',
        @locallogin  = NULL,
        @rmtuser     = N'distributed_user',
        @rmtpassword = @Password;
    EXEC sp_serveroption @server = N'SITE_Q7', @optname = N'rpc out', @optvalue = N'true';
    EXEC sp_serveroption @server = N'SITE_Q7', @optname = N'remote proc transaction promotion', @optvalue = N'true';
    PRINT N'Created linked server SITE_Q7 -> ' + @Q7DataSrc;
END
ELSE
    PRINT N'Linked server SITE_Q7 already exists (kept as-is).';

-- Tạo SITE_THUDUC nếu chưa có
IF NOT EXISTS (SELECT 1 FROM sys.servers WHERE name = N'SITE_THUDUC')
BEGIN
    EXEC sp_addlinkedserver
        @server     = N'SITE_THUDUC',
        @srvproduct = N'',
        @provider   = @Provider,
        @datasrc    = @TDDataSrc,
        @catalog    = N'Fashion_Store',
        @provstr    = N'Encrypt=Optional;TrustServerCertificate=Yes;';
    EXEC sp_addlinkedsrvlogin
        @rmtsrvname  = N'SITE_THUDUC',
        @useself     = N'FALSE',
        @locallogin  = NULL,
        @rmtuser     = N'distributed_user',
        @rmtpassword = @Password;
    EXEC sp_serveroption @server = N'SITE_THUDUC', @optname = N'rpc out', @optvalue = N'true';
    EXEC sp_serveroption @server = N'SITE_THUDUC', @optname = N'remote proc transaction promotion', @optvalue = N'true';
    PRINT N'Created linked server SITE_THUDUC -> ' + @TDDataSrc;
END
ELSE
    PRINT N'Linked server SITE_THUDUC already exists (kept as-is).';
GO

USE [$(LocalDB)];
GO

-- -------------------------------------------------
-- 1. sp_DanhSachHoaDon_ToanBo (PDF mục 7)
--    Gom danh sách hóa đơn của cả 3 site bằng UNION ALL qua Linked Server.
--    Nếu có site đang offline, tự động chuyển sang thu thập từng site online
--    và thông báo site nào chưa kết nối được.
-- -------------------------------------------------
CREATE OR ALTER PROCEDURE [dbo].[sp_DanhSachHoaDon_ToanBo]
AS
BEGIN
    SET NOCOUNT ON;

    DECLARE @UnionSql nvarchar(max) = N'
        SELECT N''SITE_Q1'' AS NguonSite,
               MaHoaDon, MaChiNhanh, MaKhachHang, MaNhanVien,
               NgayLap, TongTien, PhuongThucTT, TrangThai
        FROM [SITE_Q1].[Fashion_Store].[dbo].[HoaDon]
        UNION ALL
        SELECT N''SITE_Q7'' AS NguonSite,
               MaHoaDon, MaChiNhanh, MaKhachHang, MaNhanVien,
               NgayLap, TongTien, PhuongThucTT, TrangThai
        FROM [SITE_Q7].[Fashion_Store].[dbo].[HoaDon]
        UNION ALL
        SELECT N''SITE_THUDUC'' AS NguonSite,
               MaHoaDon, MaChiNhanh, MaKhachHang, MaNhanVien,
               NgayLap, TongTien, PhuongThucTT, TrangThai
        FROM [SITE_THUDUC].[Fashion_Store].[dbo].[HoaDon]
        ORDER BY NgayLap DESC, MaHoaDon;';

    BEGIN TRY
        EXEC sp_executesql @UnionSql;
        RETURN;
    END TRY
    BEGIN CATCH
        PRINT N'sp_DanhSachHoaDon_ToanBo: Không kết nối đủ cả 3 site cho UNION ALL ('
            + ERROR_MESSAGE() + N'). Đang lấy dữ liệu từ các site đang online...';
    END CATCH

    DECLARE @KetQua TABLE (
        NguonSite    nvarchar(20),
        MaHoaDon     varchar(20),
        MaChiNhanh   varchar(10),
        MaKhachHang  varchar(10),
        MaNhanVien   varchar(10),
        NgayLap      datetime,
        TongTien     decimal(18, 2),
        PhuongThucTT varchar(30),
        TrangThai    varchar(20)
    );

    DECLARE @Sites TABLE (SiteName sysname);
    INSERT INTO @Sites (SiteName) VALUES (N'SITE_Q1'), (N'SITE_Q7'), (N'SITE_THUDUC');

    DECLARE @Site sysname, @Sql nvarchar(max);
    DECLARE site_cur CURSOR LOCAL FAST_FORWARD FOR SELECT SiteName FROM @Sites;
    OPEN site_cur;
    FETCH NEXT FROM site_cur INTO @Site;

    WHILE @@FETCH_STATUS = 0
    BEGIN
        BEGIN TRY
            SET @Sql = N'
                SELECT N''' + @Site + N''' AS NguonSite,
                       MaHoaDon, MaChiNhanh, MaKhachHang, MaNhanVien,
                       NgayLap, TongTien, PhuongThucTT, TrangThai
                FROM [' + @Site + N'].[Fashion_Store].[dbo].[HoaDon];';
            INSERT INTO @KetQua
            EXEC sp_executesql @Sql;
        END TRY
        BEGIN CATCH
            PRINT N'  - Bỏ qua ' + @Site + N' (offline / lỗi kết nối): ' + ERROR_MESSAGE();
        END CATCH

        FETCH NEXT FROM site_cur INTO @Site;
    END

    CLOSE site_cur;
    DEALLOCATE site_cur;

    SELECT * FROM @KetQua ORDER BY NgayLap DESC, MaHoaDon;
END;
GO

-- -------------------------------------------------
-- 2. sp_TimHoaDon (PDF mục 8)
--    Tìm hóa đơn theo chuỗi: local -> SITE_Q1 -> SITE_Q7 -> SITE_THUDUC.
-- -------------------------------------------------
CREATE OR ALTER PROCEDURE [dbo].[sp_TimHoaDon]
    @MaHoaDon varchar(20)
AS
BEGIN
    SET NOCOUNT ON;

    -- Bước 1: Kiểm tra máy cục bộ trước
    IF EXISTS (SELECT 1 FROM [dbo].[HoaDon] WHERE MaHoaDon = @MaHoaDon)
    BEGIN
        SELECT
            N'LOCAL (' + DB_NAME() + N')' AS NoiTimThay,
            MaHoaDon, MaChiNhanh, MaKhachHang, MaNhanVien,
            NgayLap, TongTien, PhuongThucTT, TrangThai
        FROM [dbo].[HoaDon]
        WHERE MaHoaDon = @MaHoaDon;
        RETURN;
    END

    -- Bước 2..4: Tìm lần lượt qua SITE_Q1 -> SITE_Q7 -> SITE_THUDUC
    DECLARE @Sites TABLE (Ord int, SiteName sysname);
    INSERT INTO @Sites (Ord, SiteName) VALUES (1, N'SITE_Q1'), (2, N'SITE_Q7'), (3, N'SITE_THUDUC');

    DECLARE @Site sysname, @Sql nvarchar(max), @Found int;
    DECLARE site_cur CURSOR LOCAL FAST_FORWARD FOR SELECT SiteName FROM @Sites ORDER BY Ord;
    OPEN site_cur;
    FETCH NEXT FROM site_cur INTO @Site;

    WHILE @@FETCH_STATUS = 0
    BEGIN
        SET @Found = 0;
        BEGIN TRY
            SET @Sql = N'
                IF EXISTS (SELECT 1 FROM [' + @Site + N'].[Fashion_Store].[dbo].[HoaDon] WHERE MaHoaDon = @pMaHoaDon)
                BEGIN
                    SET @pFound = 1;
                    SELECT N''' + @Site + N''' AS NoiTimThay,
                           MaHoaDon, MaChiNhanh, MaKhachHang, MaNhanVien,
                           NgayLap, TongTien, PhuongThucTT, TrangThai
                    FROM [' + @Site + N'].[Fashion_Store].[dbo].[HoaDon]
                    WHERE MaHoaDon = @pMaHoaDon;
                END';
            EXEC sp_executesql
                @Sql,
                N'@pMaHoaDon varchar(20), @pFound int OUTPUT',
                @pMaHoaDon = @MaHoaDon,
                @pFound    = @Found OUTPUT;
        END TRY
        BEGIN CATCH
            PRINT N'sp_TimHoaDon: Bỏ qua ' + @Site + N' (offline / lỗi kết nối).';
        END CATCH

        IF @Found = 1
        BEGIN
            CLOSE site_cur;
            DEALLOCATE site_cur;
            RETURN;
        END

        FETCH NEXT FROM site_cur INTO @Site;
    END

    CLOSE site_cur;
    DEALLOCATE site_cur;

    PRINT N'sp_TimHoaDon: Không tìm thấy hóa đơn ' + @MaHoaDon + N' trên bất kỳ site nào.';
END;
GO

-- -------------------------------------------------
-- 3. sp_CapNhatHoaDon (PDF mục 9)
--    Cập nhật trạng thái hóa đơn trên đúng site đang giữ bản ghi.
--    - Trên site (Fashion_Store): ưu tiên sửa cục bộ nếu là hóa đơn của mình.
--    - Trên Central (Fashion_Central) hoặc hóa đơn chi nhánh khác:
--      định tuyến sửa trực tiếp tại SITE_Q1 / SITE_Q7 / SITE_THUDUC.
-- -------------------------------------------------
CREATE OR ALTER PROCEDURE [dbo].[sp_CapNhatHoaDon]
    @MaHoaDon  varchar(20),
    @TrangThai varchar(20)
AS
BEGIN
    SET NOCOUNT ON;

    IF DB_NAME() = N'Fashion_Store'
       AND EXISTS (SELECT 1 FROM [dbo].[HoaDon] WHERE MaHoaDon = @MaHoaDon)
    BEGIN
        UPDATE [dbo].[HoaDon]
        SET TrangThai    = @TrangThai,
            LastModified = SYSUTCDATETIME()
        WHERE MaHoaDon = @MaHoaDon;

        PRINT N'sp_CapNhatHoaDon: Đã cập nhật ' + @MaHoaDon + N' tại LOCAL (Fashion_Store).';
        RETURN;
    END

    DECLARE @Sites TABLE (Ord int, SiteName sysname);
    INSERT INTO @Sites (Ord, SiteName) VALUES (1, N'SITE_Q1'), (2, N'SITE_Q7'), (3, N'SITE_THUDUC');

    DECLARE @Site sysname, @Sql nvarchar(max), @Updated int;
    DECLARE site_cur CURSOR LOCAL FAST_FORWARD FOR SELECT SiteName FROM @Sites ORDER BY Ord;
    OPEN site_cur;
    FETCH NEXT FROM site_cur INTO @Site;

    WHILE @@FETCH_STATUS = 0
    BEGIN
        SET @Updated = 0;
        BEGIN TRY
            SET @Sql = N'
                IF EXISTS (SELECT 1 FROM [' + @Site + N'].[Fashion_Store].[dbo].[HoaDon] WHERE MaHoaDon = @pMaHoaDon)
                BEGIN
                    UPDATE [' + @Site + N'].[Fashion_Store].[dbo].[HoaDon]
                    SET TrangThai    = @pTrangThai,
                        LastModified = SYSUTCDATETIME()
                    WHERE MaHoaDon = @pMaHoaDon;
                    SET @pUpdated = 1;
                END';
            EXEC sp_executesql
                @Sql,
                N'@pMaHoaDon varchar(20), @pTrangThai varchar(20), @pUpdated int OUTPUT',
                @pMaHoaDon  = @MaHoaDon,
                @pTrangThai = @TrangThai,
                @pUpdated   = @Updated OUTPUT;
        END TRY
        BEGIN CATCH
            PRINT N'sp_CapNhatHoaDon: Bỏ qua ' + @Site + N' (offline / lỗi kết nối).';
        END CATCH

        IF @Updated = 1
        BEGIN
            CLOSE site_cur;
            DEALLOCATE site_cur;
            PRINT N'sp_CapNhatHoaDon: Đã cập nhật ' + @MaHoaDon + N' tại ' + @Site + N'.';
            RETURN;
        END

        FETCH NEXT FROM site_cur INTO @Site;
    END

    CLOSE site_cur;
    DEALLOCATE site_cur;

    IF EXISTS (SELECT 1 FROM [dbo].[HoaDon] WHERE MaHoaDon = @MaHoaDon)
    BEGIN
        UPDATE [dbo].[HoaDon]
        SET TrangThai    = @TrangThai,
            LastModified = SYSUTCDATETIME()
        WHERE MaHoaDon = @MaHoaDon;

        PRINT N'sp_CapNhatHoaDon: Đã cập nhật ' + @MaHoaDon + N' tại LOCAL (' + DB_NAME() + N').';
        RETURN;
    END;

    ;THROW 50004, N'sp_CapNhatHoaDon: Không tìm thấy hóa đơn trên bất kỳ site nào đang online.', 1;
END;
GO

-- -------------------------------------------------
-- 4. sp_XoaHoaDon (PDF mục 10)
--    Xóa ChiTietHoaDon trước (khóa ngoại), sau đó xóa HoaDon trên đúng site.
-- -------------------------------------------------
CREATE OR ALTER PROCEDURE [dbo].[sp_XoaHoaDon]
    @MaHoaDon varchar(20)
AS
BEGIN
    SET NOCOUNT ON;

    IF DB_NAME() = N'Fashion_Store'
       AND EXISTS (SELECT 1 FROM [dbo].[HoaDon] WHERE MaHoaDon = @MaHoaDon)
    BEGIN
        DELETE FROM [dbo].[ChiTietHoaDon] WHERE MaHoaDon = @MaHoaDon;
        DELETE FROM [dbo].[HoaDon]        WHERE MaHoaDon = @MaHoaDon;

        PRINT N'sp_XoaHoaDon: Đã xóa ' + @MaHoaDon + N' tại LOCAL (Fashion_Store).';
        RETURN;
    END

    DECLARE @Sites TABLE (Ord int, SiteName sysname);
    INSERT INTO @Sites (Ord, SiteName) VALUES (1, N'SITE_Q1'), (2, N'SITE_Q7'), (3, N'SITE_THUDUC');

    DECLARE @Site sysname, @Sql nvarchar(max), @Deleted int;
    DECLARE site_cur CURSOR LOCAL FAST_FORWARD FOR SELECT SiteName FROM @Sites ORDER BY Ord;
    OPEN site_cur;
    FETCH NEXT FROM site_cur INTO @Site;

    WHILE @@FETCH_STATUS = 0
    BEGIN
        SET @Deleted = 0;
        BEGIN TRY
            SET @Sql = N'
                IF EXISTS (SELECT 1 FROM [' + @Site + N'].[Fashion_Store].[dbo].[HoaDon] WHERE MaHoaDon = @pMaHoaDon)
                BEGIN
                    DELETE FROM [' + @Site + N'].[Fashion_Store].[dbo].[ChiTietHoaDon] WHERE MaHoaDon = @pMaHoaDon;
                    DELETE FROM [' + @Site + N'].[Fashion_Store].[dbo].[HoaDon]        WHERE MaHoaDon = @pMaHoaDon;
                    SET @pDeleted = 1;
                END';
            EXEC sp_executesql
                @Sql,
                N'@pMaHoaDon varchar(20), @pDeleted int OUTPUT',
                @pMaHoaDon = @MaHoaDon,
                @pDeleted  = @Deleted OUTPUT;
        END TRY
        BEGIN CATCH
            PRINT N'sp_XoaHoaDon: Bỏ qua ' + @Site + N' (offline / lỗi kết nối).';
        END CATCH

        IF @Deleted = 1
        BEGIN
            CLOSE site_cur;
            DEALLOCATE site_cur;
            PRINT N'sp_XoaHoaDon: Đã xóa ' + @MaHoaDon + N' tại ' + @Site + N'.';
            RETURN;
        END

        FETCH NEXT FROM site_cur INTO @Site;
    END

    CLOSE site_cur;
    DEALLOCATE site_cur;

    IF EXISTS (SELECT 1 FROM [dbo].[HoaDon] WHERE MaHoaDon = @MaHoaDon)
    BEGIN
        DELETE FROM [dbo].[ChiTietHoaDon] WHERE MaHoaDon = @MaHoaDon;
        DELETE FROM [dbo].[HoaDon]        WHERE MaHoaDon = @MaHoaDon;

        PRINT N'sp_XoaHoaDon: Đã xóa ' + @MaHoaDon + N' tại LOCAL (' + DB_NAME() + N').';
        RETURN;
    END;

    ;THROW 50005, N'sp_XoaHoaDon: Không tìm thấy hóa đơn trên bất kỳ site nào đang online.', 1;
END;
GO

PRINT N'4 distributed stored procedures created in ' + DB_NAME() + N' (ThisNode=$(ThisNode)).';
GO
