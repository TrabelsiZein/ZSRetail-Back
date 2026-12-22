-- ============================================================
-- Version 3.12.0 (in progress) — the discounts per item (item_discount)
-- ============================================================
-- Deployment order (a database at 3.11.0; CHANGELOG.md, 3.12.0, "Before deployment"):
--   1) Bring the database to 3.11.0 first (db/3.11.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.11.0 or 3.12.0.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.12.0 passes the
-- check and gets what it lacks. APP_VERSION is set to 3.12.0 at the end. One script for the whole version: a step that
-- needs the database adds its section here (-- >>> section <name> ... -- <<< section <name>), never a file beside it.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET NUMERIC_ROUNDABORT OFF;
SET NOCOUNT ON; -- what it did is printed, no "(1 rows affected)" per statement
GO

-- 3.11.0 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end). A database without the table
-- APP_VERSION is not one of ZS Retail, or older than any version this script knows: stopped too.
IF OBJECT_ID(N'APP_VERSION', N'U') IS NULL
BEGIN
	RAISERROR(N'3.12.0: this database has no APP_VERSION table. Nothing was changed.', 16, 1);
	SET NOEXEC ON;
END
GO
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.11.0', '3.12.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.12.0: APP_VERSION is %s; bring the database to 3.11.0 first (db/3.11.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section item-discount
-- A discount percentage per item with its dates (docs/modules/pricing.md, "A discount per item"): item_discount, on a store
-- and on a head office. In Hibernate's form (ItemDiscount; ItemDiscountTableTest checks that every statement Hibernate
-- writes for it is here, word for word). Created empty: no price changes until it holds a row.
IF OBJECT_ID(N'item_discount', N'U') IS NULL
	create table item_discount (id bigint identity not null, active bit, created_at datetime2, created_by varchar(255),
		updated_at datetime2, updated_by varchar(255), code nvarchar(255) not null, end_date date, file_name nvarchar(255),
		origin nvarchar(20) not null, percentage numeric(10,8) not null, start_date date not null, primary key (id),
		check (percentage > 0 and percentage < 100));
GO
IF OBJECT_ID(N'uk_item_discount', N'UQ') IS NULL
	alter table item_discount add constraint uk_item_discount unique (code, start_date);
GO
PRINT N'3.12.0 item-discount: the table item_discount is there.';
GO
-- <<< section item-discount

-- >>> section release-notes
-- What the application shows of 3.12.0 (French), written again at each run. Empty until a step tells the users
-- something: each step adds its lines here (an INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
-- ('3.12.0', 'NEW' | 'IMPROVE' | 'FIX', N'...') after the DELETE); the whole note is read again when the version is closed.
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.12.0';
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.12.0';

PRINT N'3.12.0: APP_VERSION is 3.12.0.';
GO

SET NOEXEC OFF;
GO
