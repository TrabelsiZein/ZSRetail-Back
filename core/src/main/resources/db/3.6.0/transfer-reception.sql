-- ============================================================
-- Version 3.6.0 — Réception transfert (the transfers the ERP ships to a store, counted by scan and received in the ERP)
-- ============================================================
-- Run on a store, before or after db/3.6.0/update.sql (it needs APP_VERSION 3.5.0 or 3.6.0 and does not change it). The
-- same file on a head office changes nothing. A store is a database where a role holds a till right ("till:..."):
-- every store that passes the version check has some (ADMIN gets till:cash-movement at each start since 3.2.0), a head
-- office never has any. Not the ho_store table: a store database made before the two WARs (2.x, EMTOP's among them)
-- has an empty one, and was skipped by the first version of this script.
-- The file is UTF-8: with sqlcmd add -f 65001 (sqlcmd ... -f 65001 -i transfer-reception.sql); in SSMS open it as UTF-8.
-- It prints what it created, or that there was nothing to do. See docs/modules/transfer-reception.md.
--
-- Schema, store only: transfer_reception (one reception of a transfer) and transfer_reception_line (its lines, one per
-- ERP line), in Hibernate's form (TransferReception, TransferReceptionLine; TransferReceptionTableTest checks that every
-- statement Hibernate writes for them is here, word for word): a start with ddl-auto=update adds nothing, and a start
-- before this script makes the same tables, the script then adds only what Hibernate cannot write:
--   - ux_transfer_reception_open, the filtered unique index: at most one IN_PROGRESS or TO_VERIFY reception per
--     transfer (two people opening the same transfer at once: the second insert is refused);
--   - the defaults (named df_*), which only serve a row inserted by hand: the application writes every column.
-- Every text column is nvarchar (the driver sends nvarchar parameters), but for the audit columns of _BaseEntity and
-- validated_by (user names: varchar(255), as in every table). They exist, empty, on every store; only a store with
-- transferreception.enabled=true uses them.
--
-- Re-runnable: each object only when missing; no data written. A second run prints that everything was there.

-- The session options are set here (sqlcmd starts with QUOTED_IDENTIFIER OFF; a filtered index needs it ON).

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET NUMERIC_ROUNDABORT OFF;
SET NOCOUNT ON; -- the printed summary only, no "(1 rows affected)" per step
GO

-- 3.5.0 (or 3.6.0) first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.5.0', '3.6.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.6.0 transfer-reception: APP_VERSION is %s; bring the database to 3.5.0 first (db/3.5.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- What this run created, printed at the end (a temporary table lives across the batches of one session).
IF OBJECT_ID(N'tempdb..#transfer_reception_done') IS NOT NULL DROP TABLE #transfer_reception_done;
CREATE TABLE #transfer_reception_done (seq int IDENTITY(1,1), what nvarchar(200));
GO

-- The receptions (a store only; as the entity TransferReception). ix_transfer_reception_created serves the history page
-- (newest first).
IF OBJECT_ID(N'transfer_reception', N'U') IS NULL
	AND EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key LIKE N'till:%')
BEGIN
	create table transfer_reception (id bigint identity not null, active bit, created_at datetime2,
		created_by varchar(255), updated_at datetime2, updated_by varchar(255), bc_receipt_no nvarchar(20),
		bc_transfer_id nvarchar(50) not null, completely_received bit, last_error nvarchar(1000),
		last_error_code nvarchar(40), posting_date date, receipt_date date, shipment_date date,
		status nvarchar(20) not null, transfer_from_code nvarchar(10), transfer_from_name nvarchar(100),
		transfer_no nvarchar(20) not null, transfer_to_code nvarchar(10) not null,
		validated_at datetime2, validated_by varchar(255), verified_by_reading bit, primary key (id));
	INSERT INTO #transfer_reception_done (what) VALUES (N'table transfer_reception');
END
GO
IF OBJECT_ID(N'transfer_reception', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
	WHERE name = N'ix_transfer_reception_created' AND object_id = OBJECT_ID(N'transfer_reception'))
BEGIN
	create index ix_transfer_reception_created on transfer_reception (created_at desc);
	INSERT INTO #transfer_reception_done (what) VALUES (N'index ix_transfer_reception_created');
END
-- At most one open reception (IN_PROGRESS or TO_VERIFY) per transfer of this store's location.
IF OBJECT_ID(N'transfer_reception', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
	WHERE name = N'ux_transfer_reception_open' AND object_id = OBJECT_ID(N'transfer_reception'))
BEGIN
	create unique index ux_transfer_reception_open on transfer_reception (transfer_to_code, transfer_no)
		where status in (N'IN_PROGRESS', N'TO_VERIFY');
	INSERT INTO #transfer_reception_done (what) VALUES (N'filtered unique index ux_transfer_reception_open');
END
IF OBJECT_ID(N'transfer_reception', N'U') IS NOT NULL AND OBJECT_ID(N'df_transfer_reception_status', N'D') IS NULL
BEGIN
	ALTER TABLE transfer_reception ADD CONSTRAINT df_transfer_reception_status DEFAULT N'IN_PROGRESS' FOR status;
	INSERT INTO #transfer_reception_done (what) VALUES (N'default df_transfer_reception_status');
END
GO

-- The lines (a store only; as the entity TransferReceptionLine): one row per reception and ERP line
-- (ux_transfer_reception_line); ix_transfer_reception_line_item finds the lines of a scanned item.
IF OBJECT_ID(N'transfer_reception_line', N'U') IS NULL
	AND EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key LIKE N'till:%')
BEGIN
	create table transfer_reception_line (id bigint identity not null, active bit, created_at datetime2,
		created_by varchar(255), updated_at datetime2, updated_by varchar(255), bc_line_id nvarchar(50) not null,
		bc_qty_received_before numeric(18,3), description nvarchar(100), item_id bigint, item_no nvarchar(20) not null,
		line_no int, qty_counted numeric(18,3) not null, qty_in_transit numeric(18,3) not null,
		unit_of_measure_code nvarchar(10), variant_code nvarchar(10), reception_id bigint not null, primary key (id));
	INSERT INTO #transfer_reception_done (what) VALUES (N'table transfer_reception_line');
END
GO
IF OBJECT_ID(N'transfer_reception_line', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
	WHERE name = N'ix_transfer_reception_line_item' AND object_id = OBJECT_ID(N'transfer_reception_line'))
BEGIN
	create index ix_transfer_reception_line_item on transfer_reception_line (reception_id, item_id);
	INSERT INTO #transfer_reception_done (what) VALUES (N'index ix_transfer_reception_line_item');
END
IF OBJECT_ID(N'transfer_reception_line', N'U') IS NOT NULL AND OBJECT_ID(N'ux_transfer_reception_line', N'UQ') IS NULL
BEGIN
	alter table transfer_reception_line add constraint ux_transfer_reception_line unique (reception_id, bc_line_id);
	INSERT INTO #transfer_reception_done (what) VALUES (N'unique key ux_transfer_reception_line');
END
IF OBJECT_ID(N'transfer_reception_line', N'U') IS NOT NULL
	AND OBJECT_ID(N'fk_transfer_reception_line_reception', N'F') IS NULL
BEGIN
	alter table transfer_reception_line add constraint fk_transfer_reception_line_reception foreign key (reception_id)
		references transfer_reception;
	INSERT INTO #transfer_reception_done (what) VALUES (N'foreign key fk_transfer_reception_line_reception');
END
IF OBJECT_ID(N'transfer_reception_line', N'U') IS NOT NULL
	AND OBJECT_ID(N'df_transfer_reception_line_qty_counted', N'D') IS NULL
BEGIN
	ALTER TABLE transfer_reception_line ADD CONSTRAINT df_transfer_reception_line_qty_counted DEFAULT 0 FOR qty_counted;
	INSERT INTO #transfer_reception_done (what) VALUES (N'default df_transfer_reception_line_qty_counted');
END
GO

-- What was done.
IF NOT EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key LIKE N'till:%')
	PRINT N'3.6.0 transfer-reception: no role holds a till right (a head office): nothing changed.';
ELSE IF NOT EXISTS (SELECT 1 FROM #transfer_reception_done)
	PRINT N'3.6.0 transfer-reception: everything was already there, nothing changed.';
ELSE
BEGIN
	DECLARE @done nvarchar(max); -- no STRING_AGG: SQL Server before 2017 lacks it
	SELECT @done = COALESCE(@done + N', ', N'') + what FROM #transfer_reception_done ORDER BY seq;
	PRINT N'3.6.0 transfer-reception: created ' + @done + N'.';
END
DROP TABLE #transfer_reception_done;
GO

SET NOEXEC OFF;
GO
