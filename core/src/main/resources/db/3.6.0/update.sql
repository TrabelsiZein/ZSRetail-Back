-- ============================================================
-- Version 3.6.0 (released 2026-12-06) — conventions (docs/modules/conventions.md): the tables convention,
-- convention_card and convention_payment_method, the promotion reserved to a convention, the ticket's card and what it
-- counts, the head office's copies and indexes; the ERP communications log's one row per HTTP call; "already in the
-- ERP with a different amount"; loyalty rules A to D and the amount the points were earned on; the till rights
-- "Supprimer une ligne" and "Vider le panier"; Réception transfert (a store); the ticket settings 3.5.0 kept as source
-- data dropped; the release notes
-- ============================================================
-- Deployment order (a database at 3.5.0; CHANGELOG.md, 3.6.0, "Before deployment"):
--   1) Bring the database to 3.5.0 first (db/3.5.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.5.0 or 3.6.0.
--   2) Run this script against the database (the same script on a store and on a head office; a head office with a
--      long history stopped, its index builds block the tables' writes):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- This is the only script of 3.6.0: the six scripts of the development (transfer-reception.sql, till-line-rights.sql,
-- loyalty-earn-base.sql, loyalty-payment-methods.sql, loyalty-first-conversion.sql, loyalty-eligible-lines.sql) are
-- its sections now, each between its ">>> section" and "<<< section" lines; a database that ran them gets nothing twice.
--
-- Re-runnable: each statement is guarded and changes nothing the second time; it prints what it did. The data written:
-- the payment methods without a value give points, the members without a date get their first conversion's (only
-- empty values, never one an admin set); the two till rights given to every role of a store only on the pass from
-- 3.5.0 (APP_VERSION is set to 3.6.0 at the end, so a second run never gives back a right a store took away); the
-- release notes written again on each run.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET NUMERIC_ROUNDABORT OFF;
SET NOCOUNT ON; -- what it did is printed, no "(1 rows affected)" per statement
GO

-- 3.5.0 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.5.0', '3.6.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.6.0: APP_VERSION is %s; bring the database to 3.5.0 first (db/3.5.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- Conventions, step 1, part B2 (docs/roadmap/conventions.md): the conventions and their cards, on a store and on a head
-- office (core: both applications have them). In Hibernate's form (Convention, ConventionCard; ConventionTableTest checks
-- that every statement Hibernate writes for them is here, word for word): a start with ddl-auto=update adds nothing.
-- Every text column is nvarchar, but for the audit columns of _BaseEntity (created_by, updated_by: varchar(255), as in
-- every table). The defaults (named df_*) only serve a row inserted by hand: the application writes every column.
-- No data written.
IF OBJECT_ID(N'convention', N'U') IS NULL
	create table convention (id bigint identity not null, active bit, created_at datetime2, created_by varchar(255),
		updated_at datetime2, updated_by varchar(255), card_digits int not null, card_prefix nvarchar(30),
		code nvarchar(30) not null, end_date date, last_card_seq bigint not null, max_amount_per_month double precision,
		max_uses_per_day int, max_uses_per_month int, name nvarchar(150) not null, organisation nvarchar(150) not null,
		origin nvarchar(20) not null, recognition nvarchar(20) not null, start_date date not null,
		status nvarchar(20) not null, primary key (id));
GO
IF OBJECT_ID(N'uk_convention_code', N'UQ') IS NULL
	alter table convention add constraint uk_convention_code unique (code);
IF OBJECT_ID(N'df_convention_card_digits', N'D') IS NULL
	ALTER TABLE convention ADD CONSTRAINT df_convention_card_digits DEFAULT 5 FOR card_digits;
IF OBJECT_ID(N'df_convention_last_card_seq', N'D') IS NULL
	ALTER TABLE convention ADD CONSTRAINT df_convention_last_card_seq DEFAULT 0 FOR last_card_seq;
IF OBJECT_ID(N'df_convention_origin', N'D') IS NULL
	ALTER TABLE convention ADD CONSTRAINT df_convention_origin DEFAULT N'LOCAL' FOR origin;
IF OBJECT_ID(N'df_convention_recognition', N'D') IS NULL
	ALTER TABLE convention ADD CONSTRAINT df_convention_recognition DEFAULT N'CARDS' FOR recognition;
IF OBJECT_ID(N'df_convention_status', N'D') IS NULL
	ALTER TABLE convention ADD CONSTRAINT df_convention_status DEFAULT N'ACTIVE' FOR status;
GO

-- The cards: the number unique in the whole installation (not per convention); ix_convention_card_convention serves the
-- list's active / blocked counts and the Cards tab's paging.
IF OBJECT_ID(N'convention_card', N'U') IS NULL
	create table convention_card (id bigint identity not null, active bit, created_at datetime2,
		created_by varchar(255), updated_at datetime2, updated_by varchar(255), card_number nvarchar(40) not null,
		exported_at datetime2, holder_employee_no nvarchar(50), holder_name nvarchar(150), holder_phone nvarchar(30),
		status nvarchar(20) not null, convention_id bigint not null, primary key (id));
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_convention_card_convention'
	AND object_id = OBJECT_ID(N'convention_card'))
	create index ix_convention_card_convention on convention_card (convention_id, status);
IF OBJECT_ID(N'uk_convention_card_number', N'UQ') IS NULL
	alter table convention_card add constraint uk_convention_card_number unique (card_number);
IF OBJECT_ID(N'fk_convention_card_convention', N'F') IS NULL
	alter table convention_card add constraint fk_convention_card_convention foreign key (convention_id)
		references convention;
IF OBJECT_ID(N'df_convention_card_status', N'D') IS NULL
	ALTER TABLE convention_card ADD CONSTRAINT df_convention_card_status DEFAULT N'ACTIVE' FOR status;
GO

-- Conventions, step 2, part B1 (docs/modules/promotion.md, "Réservée à"): a promotion may be reserved to one convention.
-- One column, nullable (null: everybody, as before), on a store and on a head office. The column in Hibernate's form
-- (Promotion.conventionId; PromotionConventionColumnTest): a start with ddl-auto=update before this script adds the same
-- column, and this script then adds only its index and its foreign key. Run this script again on a database already at
-- 3.6.0 (store B, the dev head office): it adds what it lacks. No data written.
IF COL_LENGTH(N'promotion', N'convention_id') IS NULL
	alter table promotion add convention_id bigint;
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_promotion_convention'
	AND object_id = OBJECT_ID(N'promotion'))
	create index ix_promotion_convention on promotion (convention_id);
IF OBJECT_ID(N'fk_promotion_convention', N'F') IS NULL
	alter table promotion add constraint fk_promotion_convention foreign key (convention_id)
		references convention;
GO

-- Conventions, step 2, part B3 (docs/modules/conventions.md, "The sale check"): a ticket keeps its card's convention
-- and the card (sales_header), a line the convention of its reserved promotion (sales_line), written by the server at
-- the save (ConventionSaleCheck). Plain bigint, nullable (null: no card / no reserved promotion, every ticket of
-- before): no backfill, no default. No foreign key and no index: no query reads them yet (the statement of a later
-- step adds what it needs); a card is never deleted and a convention with cards cannot be. In Hibernate's form
-- (SaleConventionColumnsTest). Guarded per table and column: a second run changes nothing.
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL AND COL_LENGTH(N'sales_header', N'convention_id') IS NULL
	alter table sales_header add convention_id bigint;
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL AND COL_LENGTH(N'sales_header', N'convention_card_id') IS NULL
	alter table sales_header add convention_card_id bigint;
IF OBJECT_ID(N'sales_line', N'U') IS NOT NULL AND COL_LENGTH(N'sales_line', N'convention_id') IS NULL
	alter table sales_line add convention_id bigint;
GO

-- Conventions, the limits, part L1 (docs/modules/conventions.md, "The limits: what a ticket counts"): what a ticket
-- with a card counts, written by the server at the completing saves (ConventionUsage). sales_header.convention_use:
-- null (no card or no convention benefit, every held ticket and every ticket of before), 1 (the card's use), 0 (a
-- benefit that is not a use: another part of its split table holds it, or a full return gave it back);
-- sales_line.convention_amount: the TTC the line counts toward the card's amount per month, after the ticket discount
-- (null: not counted). Nullable, no default, no backfill. In Hibernate's form (SaleConventionColumnsTest).
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL AND COL_LENGTH(N'sales_header', N'convention_use') IS NULL
	alter table sales_header add convention_use bit;
IF OBJECT_ID(N'sales_line', N'U') IS NOT NULL AND COL_LENGTH(N'sales_line', N'convention_amount') IS NULL
	alter table sales_line add convention_amount double precision;
-- The returns of a sales line (the amount a return gives back to the month of its original sale): Hibernate's index of
-- ReturnLine, created only when no index of return_line starts with the column already.
IF OBJECT_ID(N'return_line', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_return_line_original_sales_line' AND object_id = OBJECT_ID(N'return_line'))
	AND NOT EXISTS (SELECT 1 FROM sys.index_columns ic JOIN sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id
		WHERE ic.object_id = OBJECT_ID(N'return_line') AND ic.key_ordinal = 1 AND c.name = N'original_sales_line_id')
	create index ix_return_line_original_sales_line on return_line (original_sales_line_id);
GO

-- The counts of a card (ConventionUsage): its uses of the day and of the month, its lines of the month, by the card and
-- the completed date. Filtered: only the tickets with a card are in it, a ticket without one costs nothing more to
-- write. Not Hibernate's (an entity cannot declare a filter): written here only, Hibernate never drops it.
-- A filtered index needs QUOTED_IDENTIFIER and ANSI_NULLS ON for every INSERT or UPDATE of sales_header: JDBC and SSMS
-- have them; sqlcmd needs -I (CHANGELOG.md, 3.6.0, "Before deployment"). EXEC: compiled only when run.
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_sales_header_convention_card' AND object_id = OBJECT_ID(N'sales_header'))
	EXEC(N'CREATE INDEX ix_sales_header_convention_card ON sales_header (convention_card_id, completed_date)
		INCLUDE (status, convention_use) WHERE convention_card_id IS NOT NULL');
GO

-- Step 5, part B1: the Relevé of a convention (store.service.ConventionStatement): its tickets of a period, by the
-- convention and the completed date. Filtered on the tickets of a convention (convention_id is set with the card, and
-- with C7's member number too: a convention without cards will be in it), so a ticket without one costs nothing more to
-- write. QUOTED_IDENTIFIER as above (sqlcmd -I).
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_sales_header_convention' AND object_id = OBJECT_ID(N'sales_header'))
	EXEC(N'CREATE INDEX ix_sales_header_convention ON sales_header (convention_id, completed_date)
		INCLUDE (convention_card_id, status, convention_use) WHERE convention_id IS NOT NULL');
GO

-- The ERP communications log, one row per HTTP call (docs/modules/erp-sync.md, "The communications log"): the call's
-- method and HTTP status (null on the rows of before, and on a row that is not one call); the url widened from 512 to
-- 2048 (a read of 20 items' barcodes is longer). Every database (core: both applications). In Hibernate's form
-- (ErpCommunication): a start before this script adds the two columns, and this script then only widens the url.
IF OBJECT_ID(N'erp_communication', N'U') IS NOT NULL AND COL_LENGTH(N'erp_communication', N'http_method') IS NULL
	alter table erp_communication add http_method varchar(16);
IF OBJECT_ID(N'erp_communication', N'U') IS NOT NULL AND COL_LENGTH(N'erp_communication', N'http_status') IS NULL
	alter table erp_communication add http_status int;
IF OBJECT_ID(N'erp_communication', N'U') IS NOT NULL AND COL_LENGTH(N'erp_communication', N'url') < 2048
	alter table erp_communication alter column url varchar(2048);
GO

-- "Already in the ERP with a different amount" (docs/modules/erp-sync.md): the amount the ERP holds for a ticket, a
-- return or a session closing it already had under the same number, when it is not ours (ErpAmountConflict); null
-- otherwise. Nullable, no default, no backfill. In Hibernate's form (ErpConflictColumnsTest). sales_header is in every
-- database (core); return_header and cashier_session too: each statement guarded all the same.
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL AND COL_LENGTH(N'sales_header', N'erp_conflict_amount') IS NULL
	alter table sales_header add erp_conflict_amount double precision;
IF OBJECT_ID(N'return_header', N'U') IS NOT NULL AND COL_LENGTH(N'return_header', N'erp_conflict_amount') IS NULL
	alter table return_header add erp_conflict_amount double precision;
IF OBJECT_ID(N'cashier_session', N'U') IS NOT NULL AND COL_LENGTH(N'cashier_session', N'erp_conflict_amount') IS NULL
	alter table cashier_session add erp_conflict_amount double precision;
GO

-- Conventions, step 6, part U1 (docs/modules/conventions.md, "The copies up"): the ticket and return copies a store
-- sends carry the convention card (by code and number, never an id) and what the document counts toward the card's
-- limits; the head office keeps them on its copies. Head office tables: each statement guarded by its table (a store
-- made since 2.3 has none; an older store database keeps them empty, gets the columns too, and nothing writes them).
-- Nullable, no default, no backfill (every copy of before, and of an older store, keeps them null).
-- nvarchar, as the driver sends its parameters (the counts of part N1 seek the indexes below). In Hibernate's form
-- (HoTicket, HoTicketLine, HoReturn, HoReturnLine; HoConventionColumnsTest): a start before this script adds the same
-- columns, the script then adds only the indexes.
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_code') IS NULL
	alter table ho_ticket add convention_code nvarchar(30);
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_card_number') IS NULL
	alter table ho_ticket add convention_card_number nvarchar(40);
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_use') IS NULL
	alter table ho_ticket add convention_use bit;
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_amount') IS NULL
	alter table ho_ticket add convention_amount double precision;
IF OBJECT_ID(N'ho_ticket_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_line', N'convention_amount') IS NULL
	alter table ho_ticket_line add convention_amount double precision;
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'convention_code') IS NULL
	alter table ho_return add convention_code nvarchar(30);
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'convention_card_number') IS NULL
	alter table ho_return add convention_card_number nvarchar(40);
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'original_completed_date') IS NULL
	alter table ho_return add original_completed_date datetime2;
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'convention_amount') IS NULL
	alter table ho_return add convention_amount double precision;
IF OBJECT_ID(N'ho_return_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return_line', N'convention_amount') IS NULL
	alter table ho_return_line add convention_amount double precision;
GO

-- The counts of a card across the network (part N1): its uses of a day and of a month and its amount of the month, by
-- the card's number and convention code and the completed date of the ticket (ho_ticket), the original ticket's
-- completed date of a return (ho_return: the amount it gives back). Filtered: only the copies with a card are in them,
-- a copy without one costs nothing more to write. The included columns answer the count without reading the table.
-- Not Hibernate's (an entity cannot declare a filter): written here and by ConventionScriptObjects on a new head
-- office; Hibernate never drops them. A filtered index needs QUOTED_IDENTIFIER and ANSI_NULLS ON for every INSERT or
-- UPDATE of the table: JDBC and SSMS have them; sqlcmd needs -I. EXEC: compiled only when run.
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_card_number') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_convention_card' AND object_id = OBJECT_ID(N'ho_ticket'))
	EXEC(N'CREATE INDEX ix_ho_ticket_convention_card ON ho_ticket (convention_card_number, convention_code, completed_date)
		INCLUDE (status, convention_use, convention_amount, store_id) WHERE convention_card_number IS NOT NULL');
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'convention_card_number') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_return_convention_card' AND object_id = OBJECT_ID(N'ho_return'))
	EXEC(N'CREATE INDEX ix_ho_return_convention_card ON ho_return (convention_card_number, convention_code, original_completed_date)
		INCLUDE (status, convention_amount, store_id) WHERE convention_card_number IS NOT NULL');
GO

-- The overruns (part R1): a whole month of every card, by the date first (the two indexes above start with the card: a
-- month would read them whole, every month kept). Filtered and included as above: the month's convention copies only,
-- the overruns computed without reading the table. Step 5, part B2 (below) rebuilds both in their final form (its two
-- figures included, filtered on the convention code); ConventionScriptObjects makes that form on a new head office.
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_card_number') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_convention_date' AND object_id = OBJECT_ID(N'ho_ticket'))
	EXEC(N'CREATE INDEX ix_ho_ticket_convention_date ON ho_ticket (completed_date)
		INCLUDE (convention_card_number, convention_code, status, convention_use, convention_amount, store_id) WHERE convention_card_number IS NOT NULL');
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'convention_card_number') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_return_convention_date' AND object_id = OBJECT_ID(N'ho_return'))
	EXEC(N'CREATE INDEX ix_ho_return_convention_date ON ho_return (original_completed_date)
		INCLUDE (convention_card_number, convention_code, status, convention_amount, store_id) WHERE convention_card_number IS NOT NULL');
GO

-- Conventions, step 5, part B2 (docs/modules/conventions.md, "The Relevé at the head office"): the Relevé's figures of
-- each ticket and return copy, computed by the store (ConventionFigures) and kept on the copies: a ticket's as sold, a
-- return's what it took back, to the millime. Head office tables, guarded by table and column; nullable, no default, no
-- backfill (a copy of before B2 or of an older store keeps them null; the stores send their card documents again). In
-- Hibernate's form (HoTicket, HoReturn; HoConventionColumnsTest).
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_public_amount') IS NULL
	alter table ho_ticket add convention_public_amount double precision;
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_paid_amount') IS NULL
	alter table ho_ticket add convention_paid_amount double precision;
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'convention_public_amount') IS NULL
	alter table ho_return add convention_public_amount double precision;
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'convention_paid_amount') IS NULL
	alter table ho_return add convention_paid_amount double precision;
GO

-- B2: R1's two date-led indexes in their final form: the two figures included (the head office's Relevé, part B3, sums
-- them without reading the table) and filtered on the convention code (every copy of a convention, a member number's of
-- C7 too; R1's and B3's queries say convention_code IS NOT NULL so SQL Server can use them). Guarded on the definition:
-- rebuilt when the filter or one of the two columns differs, nothing on a second run (nor at a start, where
-- ConventionScriptObjects runs the same statements). QUOTED_IDENTIFIER as above (sqlcmd -I).
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_paid_amount') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'ix_ho_ticket_convention_date'
		AND i.object_id = OBJECT_ID(N'ho_ticket') AND i.filter_definition = N'([convention_code] IS NOT NULL)'
		AND (SELECT COUNT(*) FROM sys.index_columns ic JOIN sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id
			WHERE ic.object_id = i.object_id AND ic.index_id = i.index_id AND ic.is_included_column = 1
			AND c.name IN (N'convention_public_amount', N'convention_paid_amount')) = 2)
BEGIN
	IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_convention_date' AND object_id = OBJECT_ID(N'ho_ticket'))
		EXEC(N'DROP INDEX ix_ho_ticket_convention_date ON ho_ticket');
	EXEC(N'CREATE INDEX ix_ho_ticket_convention_date ON ho_ticket (completed_date)
		INCLUDE (convention_card_number, convention_code, status, convention_use, convention_amount, store_id,
		convention_public_amount, convention_paid_amount) WHERE convention_code IS NOT NULL');
END
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'convention_paid_amount') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'ix_ho_return_convention_date'
		AND i.object_id = OBJECT_ID(N'ho_return') AND i.filter_definition = N'([convention_code] IS NOT NULL)'
		AND (SELECT COUNT(*) FROM sys.index_columns ic JOIN sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id
			WHERE ic.object_id = i.object_id AND ic.index_id = i.index_id AND ic.is_included_column = 1
			AND c.name IN (N'convention_public_amount', N'convention_paid_amount')) = 2)
BEGIN
	IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_return_convention_date' AND object_id = OBJECT_ID(N'ho_return'))
		EXEC(N'DROP INDEX ix_ho_return_convention_date ON ho_return');
	EXEC(N'CREATE INDEX ix_ho_return_convention_date ON ho_return (original_completed_date)
		INCLUDE (convention_card_number, convention_code, status, convention_amount, store_id,
		convention_public_amount, convention_paid_amount) WHERE convention_code IS NOT NULL');
END
GO

-- Conventions, step 5, part H1: the head office's history indexes (none before 3.6.0 but the primary keys and the
-- (store, number) unique keys). A document's lines and payments by their parent: the details, the history's line and
-- payment counts, and every copy received again (it loads the old lines and payments to replace them) read the whole
-- table without them. The tickets and returns history by date (range, sorted by date then id, paged) and its count,
-- and the dashboard's day: led by the date (the history's store filter, (:storeId = 0 or store_id = :storeId), cannot
-- seek a store-led index), the filter columns included so the count reads the index alone. In the entities as @Index
-- (Hibernate makes them on a new database, the date ones without INCLUDE: HoHistoryIndexes gives them their final form
-- at the start, with these statements). Guarded on the definition (the key column alone, no filter, the included
-- columns): made when missing or different, nothing on a second run. Measured at ZEN's size (3.1M tickets, 9.3M lines,
-- 3.4M payments): about 20 s for the five, the head office stopped (docs/roadmap/conventions.md, "Step 5", H1).
IF OBJECT_ID(N'ho_ticket_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_line', N'ticket_id') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'ix_ho_ticket_line_ticket'
		AND i.object_id = OBJECT_ID(N'ho_ticket_line') AND i.has_filter = 0
		AND INDEX_COL(N'ho_ticket_line', i.index_id, 1) = N'ticket_id' AND INDEX_COL(N'ho_ticket_line', i.index_id, 2) IS NULL)
BEGIN
	IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_line_ticket' AND object_id = OBJECT_ID(N'ho_ticket_line'))
		EXEC(N'DROP INDEX ix_ho_ticket_line_ticket ON ho_ticket_line');
	EXEC(N'CREATE INDEX ix_ho_ticket_line_ticket ON ho_ticket_line (ticket_id)');
END
IF OBJECT_ID(N'ho_ticket_payment', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_payment', N'ticket_id') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'ix_ho_ticket_payment_ticket'
		AND i.object_id = OBJECT_ID(N'ho_ticket_payment') AND i.has_filter = 0
		AND INDEX_COL(N'ho_ticket_payment', i.index_id, 1) = N'ticket_id' AND INDEX_COL(N'ho_ticket_payment', i.index_id, 2) IS NULL)
BEGIN
	IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_payment_ticket' AND object_id = OBJECT_ID(N'ho_ticket_payment'))
		EXEC(N'DROP INDEX ix_ho_ticket_payment_ticket ON ho_ticket_payment');
	EXEC(N'CREATE INDEX ix_ho_ticket_payment_ticket ON ho_ticket_payment (ticket_id)');
END
IF OBJECT_ID(N'ho_return_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return_line', N'return_id') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'ix_ho_return_line_return'
		AND i.object_id = OBJECT_ID(N'ho_return_line') AND i.has_filter = 0
		AND INDEX_COL(N'ho_return_line', i.index_id, 1) = N'return_id' AND INDEX_COL(N'ho_return_line', i.index_id, 2) IS NULL)
BEGIN
	IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_return_line_return' AND object_id = OBJECT_ID(N'ho_return_line'))
		EXEC(N'DROP INDEX ix_ho_return_line_return ON ho_return_line');
	EXEC(N'CREATE INDEX ix_ho_return_line_return ON ho_return_line (return_id)');
END
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'sales_date') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'ix_ho_ticket_sales_date'
		AND i.object_id = OBJECT_ID(N'ho_ticket') AND i.has_filter = 0
		AND INDEX_COL(N'ho_ticket', i.index_id, 1) = N'sales_date' AND INDEX_COL(N'ho_ticket', i.index_id, 2) IS NULL
		AND (SELECT COUNT(*) FROM sys.index_columns ic JOIN sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id
			WHERE ic.object_id = i.object_id AND ic.index_id = i.index_id AND ic.is_included_column = 1
			AND c.name IN (N'store_id', N'status', N'session_number', N'sales_number')) = 4)
BEGIN
	IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_sales_date' AND object_id = OBJECT_ID(N'ho_ticket'))
		EXEC(N'DROP INDEX ix_ho_ticket_sales_date ON ho_ticket');
	EXEC(N'CREATE INDEX ix_ho_ticket_sales_date ON ho_ticket (sales_date) INCLUDE (store_id, status, session_number, sales_number)');
END
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'return_date') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'ix_ho_return_return_date'
		AND i.object_id = OBJECT_ID(N'ho_return') AND i.has_filter = 0
		AND INDEX_COL(N'ho_return', i.index_id, 1) = N'return_date' AND INDEX_COL(N'ho_return', i.index_id, 2) IS NULL
		AND (SELECT COUNT(*) FROM sys.index_columns ic JOIN sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id
			WHERE ic.object_id = i.object_id AND ic.index_id = i.index_id AND ic.is_included_column = 1
			AND c.name IN (N'store_id', N'status', N'session_number', N'return_number')) = 4)
BEGIN
	IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_return_return_date' AND object_id = OBJECT_ID(N'ho_return'))
		EXEC(N'DROP INDEX ix_ho_return_return_date ON ho_return');
	EXEC(N'CREATE INDEX ix_ho_return_return_date ON ho_return (return_date) INCLUDE (store_id, status, session_number, return_number)');
END
GO

-- Conventions, step 6, part S1 (docs/modules/conventions.md, "The 'online only' switch"): per store, set at the head
-- office next to the loyalty switches, sent with each heartbeat answer. Head office table only (guarded: a store
-- database has no ho_store since 2.3). Nullable, no default, no backfill: null is read as off (as today). In
-- Hibernate's form (Store.conventionRequiresOnline). At the store the value is a row of hol_link_right (code
-- CONVENTION_REQUIRES_ONLINE), written when received: no statement.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'convention_requires_online') IS NULL
	alter table ho_store add convention_requires_online bit;
GO

-- Conventions, step 5, part B5 (docs/modules/conventions.md, "The convention in the histories"): the head office's
-- tickets history filtered on one convention (the copies' code), sorted by the sales date then the id, paged, and its
-- count. Led by the code then the date, filtered on the convention copies (a copy without one costs nothing more to
-- write), the list's other filters included so the count reads the index alone. Without it the list walks the
-- network's date index (H1) and reads each ticket: at ZEN's size a convention without tickets took 9.5 million reads
-- and 10.5 s; with it 3 reads, a page 34, the largest convention's whole count 1,592 (about 25 MB, made in 1 s).
-- Head office table only; guarded on the definition (the two key columns, the filter, the four included columns):
-- made when missing or different, nothing on a second run (nor at a start, where ConventionScriptObjects runs the same
-- statement). QUOTED_IDENTIFIER as above (sqlcmd -I).
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'convention_code') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'ix_ho_ticket_convention_history'
		AND i.object_id = OBJECT_ID(N'ho_ticket') AND i.filter_definition = N'([convention_code] IS NOT NULL)'
		AND INDEX_COL(N'ho_ticket', i.index_id, 1) = N'convention_code' AND INDEX_COL(N'ho_ticket', i.index_id, 2) = N'sales_date'
		AND INDEX_COL(N'ho_ticket', i.index_id, 3) IS NULL
		AND (SELECT COUNT(*) FROM sys.index_columns ic JOIN sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id
			WHERE ic.object_id = i.object_id AND ic.index_id = i.index_id AND ic.is_included_column = 1
			AND c.name IN (N'store_id', N'status', N'session_number', N'sales_number')) = 4)
BEGIN
	IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_convention_history' AND object_id = OBJECT_ID(N'ho_ticket'))
		EXEC(N'DROP INDEX ix_ho_ticket_convention_history ON ho_ticket');
	EXEC(N'CREATE INDEX ix_ho_ticket_convention_history ON ho_ticket (convention_code, sales_date)
		INCLUDE (store_id, status, session_number, sales_number) WHERE convention_code IS NOT NULL');
END
GO

-- Conventions, accepted payment methods (ZEN; docs/modules/conventions.md, "Accepted payment methods"): a convention's
-- payment methods, by their code (never an id: the list goes down to the stores with the convention, and a code unknown
-- at a store still applies). No row: every method, as before (no data written: no convention changes behaviour). On a
-- store and on a head office (core). In Hibernate's form (Convention.acceptedPaymentMethodCodes, an element collection;
-- ConventionTableTest): a start with ddl-auto=update adds nothing. The primary key serves the one read (by convention).
IF OBJECT_ID(N'convention_payment_method', N'U') IS NULL
	create table convention_payment_method (convention_id bigint not null, payment_method_code nvarchar(255) not null,
		primary key (convention_id, payment_method_code));
IF OBJECT_ID(N'fk_convention_payment_method_convention', N'F') IS NULL
	alter table convention_payment_method add constraint fk_convention_payment_method_convention foreign key (convention_id)
		references convention;
GO

-- The same, at a head office: the convention form's choices add the payment method codes of the stores' ticket copies,
-- walked by one seek per code on this index (HoConventionPaymentMethodSource), never a GROUP BY over the table (ZEN:
-- 3.4M payment copies). Head office table only (guarded; EXEC: a store database has no ho_ticket_payment). Also in the
-- entity (HoTicketPayment): Hibernate makes it on a new database, a start with ddl-auto=update on an older one.
IF OBJECT_ID(N'ho_ticket_payment', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_payment', N'payment_method_code') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_payment_method'
		AND object_id = OBJECT_ID(N'ho_ticket_payment'))
	EXEC(N'CREATE INDEX ix_ho_ticket_payment_method ON ho_ticket_payment (payment_method_code)');
GO

-- >>> section loyalty-earn-base
-- Loyalty step 3 (docs/modules/loyalty.md, "The amount the points were earned on"): sales_header.loyalty_earn_base, the
-- goods money (the total less the fiscal stamp) the member's points were earned on, times the share paid with methods
-- that give points (rule C); written at the sale. Every database (a head office has the table without using the
-- column). Nullable, in Hibernate's form (LoyaltyScriptsColumnsTest): a start before this script adds the same column.
-- No data: the tickets of before keep null, and their returns compute the points to remove as before.
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL AND COL_LENGTH(N'sales_header', N'loyalty_earn_base') IS NULL
	alter table sales_header add loyalty_earn_base double precision;
GO
-- <<< section loyalty-earn-base

-- >>> section loyalty-payment-methods
-- Loyalty rule C (docs/modules/loyalty.md, "Payment methods that give points"): payment_method.gives_loyalty_points,
-- the part of a ticket paid with the method earns points; null is yes. Every database. Nullable, in Hibernate's form.
IF OBJECT_ID(N'payment_method', N'U') IS NOT NULL AND COL_LENGTH(N'payment_method', N'gives_loyalty_points') IS NULL
	alter table payment_method add gives_loyalty_points bit;
GO

-- Yes for every method without a value (the return voucher and the scanned tickets included): the store then switches
-- off the ones it wants on the Payment methods page. Only the methods without a value: a second run never undoes a "no"
-- set on the page. EXEC: compiled only when run, once the column exists.
IF OBJECT_ID(N'payment_method', N'U') IS NOT NULL AND COL_LENGTH(N'payment_method', N'gives_loyalty_points') IS NOT NULL
BEGIN
	EXEC(N'UPDATE payment_method SET gives_loyalty_points = 1 WHERE gives_loyalty_points IS NULL');
	PRINT CONCAT(N'3.6.0 loyalty-payment-methods: ', @@ROWCOUNT, N' payment method(s) set to give loyalty points.');
END
GO
-- <<< section loyalty-payment-methods

-- >>> section loyalty-first-conversion
-- Loyalty rule D (docs/modules/loyalty.md, "Minimum balance for the first conversion"): loyalty_program.
-- first_conversion_min_balance (null or 0 = off) and loyalty_member.first_conversion_at (null = never converted).
-- Every database (both have the loyalty tables). Nullable, in Hibernate's form.
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'first_conversion_min_balance') IS NULL
	alter table loyalty_program add first_conversion_min_balance int;
IF OBJECT_ID(N'loyalty_member', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_member', N'first_conversion_at') IS NULL
	alter table loyalty_member add first_conversion_at datetime2;
GO

-- The members who converted before 3.6.0: the date of their first REDEEMED row (at a head office, the REDEEMED movements
-- its stores sent are rows of loyalty_transaction too). Only members still without a date: a second run changes
-- nothing and never touches a date the application wrote. Without it nothing is refused wrongly (the server reads the
-- member's REDEEMED rows), but the pages would show those members as never converted. EXEC: compiled only when run.
IF OBJECT_ID(N'loyalty_member', N'U') IS NOT NULL AND OBJECT_ID(N'loyalty_transaction', N'U') IS NOT NULL
	AND COL_LENGTH(N'loyalty_member', N'first_conversion_at') IS NOT NULL
BEGIN
	EXEC(N'UPDATE m SET m.first_conversion_at = r.first_at
		FROM loyalty_member m
		JOIN (SELECT loyalty_member_id, MIN(created_at) AS first_at FROM loyalty_transaction
			WHERE type = ''REDEEMED'' AND points > 0 AND created_at IS NOT NULL GROUP BY loyalty_member_id) r
			ON r.loyalty_member_id = m.id
		WHERE m.first_conversion_at IS NULL');
	PRINT CONCAT(N'3.6.0 loyalty-first-conversion: ', @@ROWCOUNT, N' member(s) given the date of their first conversion.');
END
GO
-- <<< section loyalty-first-conversion

-- >>> section loyalty-eligible-lines
-- Loyalty rules A and B (docs/modules/loyalty.md, "Lines that earn points"): loyalty_program.promotion_lines_earn_points
-- (rule A) and clearance_lines_earn_points (rule B), null is yes; sales_line.loyalty_eligible, 0 when the line earned no
-- points at the sale, null when it earned (every line of before). Every database. Nullable, in Hibernate's form. No
-- data: every programme earns on every line until a switch is turned off on the programme page.
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'promotion_lines_earn_points') IS NULL
	alter table loyalty_program add promotion_lines_earn_points bit;
GO
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'clearance_lines_earn_points') IS NULL
	alter table loyalty_program add clearance_lines_earn_points bit;
GO
IF OBJECT_ID(N'sales_line', N'U') IS NOT NULL AND COL_LENGTH(N'sales_line', N'loyalty_eligible') IS NULL
	alter table sales_line add loyalty_eligible bit;
GO
-- <<< section loyalty-eligible-lines

-- >>> section till-line-rights
-- Two till rights (ZEN; docs/modules/badge-permissions.md, "Removing a line, emptying the cart"): "Supprimer une ligne"
-- (till:remove-line) and "Vider le panier" (till:empty-cart), given to every role of the store (ADMIN, RESPONSIBLE,
-- POS_USER and any role made on the Roles page) that lacks them: after the upgrade nobody is asked a badge to remove a
-- line or empty the cart, as before; the store then restricts them on the Roles page. A new store database gets them
-- from the application (ZZDataInitializer), the role ADMIN of every store at each start.
-- A store only: a database where a role already holds a till right. Every store that passes the version check has some
-- (ADMIN got the five at 3.1.0, till:cash-movement at each start since 3.2.0); a head office never has any. Not the
-- ho_store table: a store database made before the two WARs (2.x, EMTOP's among them) has an empty one.
-- Only on the pass from 3.5.0: a database already at 3.6.0 gets nothing here, so a second run never gives back a right a
-- store took away on the Roles page. A run stopped before the end leaves 3.5.0: the next run gives what is missing only.
IF EXISTS (SELECT 1 FROM APP_VERSION WHERE version = '3.5.0')
	AND OBJECT_ID(N'app_role_permission', N'U') IS NOT NULL
	AND EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key LIKE N'till:%')
BEGIN
	INSERT INTO app_role_permission (role_id, permission_key)
	SELECT r.id, k.permission_key FROM app_role r
	CROSS JOIN (VALUES ('till:remove-line'), ('till:empty-cart')) AS k (permission_key)
	WHERE NOT EXISTS (SELECT 1 FROM app_role_permission p WHERE p.role_id = r.id AND p.permission_key = k.permission_key);
	PRINT N'3.6.0 till-line-rights: ' + CAST(@@ROWCOUNT AS nvarchar(10)) + N' role right(s) added.';
END
ELSE IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version = '3.5.0')
	PRINT N'3.6.0 till-line-rights: the database was already at 3.6.0: no right given (the Roles page keeps its choices).';
ELSE
	PRINT N'3.6.0 till-line-rights: no role holds a till right (a head office): nothing changed.';
GO
-- <<< section till-line-rights

-- >>> section transfer-reception
-- Réception transfert (docs/modules/transfer-reception.md): the transfers the ERP ships to a store, counted by scan and
-- received in the ERP. A store only: a database where a role holds a till right (as the till rights above, never the
-- ho_store table). Only a store with transferreception.enabled=true uses them; they exist, empty, on every store.
-- transfer_reception (one reception of a transfer) and transfer_reception_line (its lines, one per ERP line), in
-- Hibernate's form (TransferReceptionTableTest checks that every statement Hibernate writes for them is here, word for
-- word): a start with ddl-auto=update adds nothing, and a start before this script makes the same tables, the script
-- then adds only what Hibernate cannot write:
--   - ux_transfer_reception_open, the filtered unique index: at most one IN_PROGRESS or TO_VERIFY reception per
--     transfer (two people opening the same transfer at once: the second insert is refused);
--   - the defaults (named df_*), which only serve a row inserted by hand: the application writes every column.
-- Every text column is nvarchar (the driver sends nvarchar parameters), but for the audit columns of _BaseEntity and
-- validated_by (user names: varchar(255), as in every table). Each object only when missing; no data written.

-- What this section created, printed at its end (a temporary table lives across the batches of one session).
IF OBJECT_ID(N'tempdb..#transfer_reception_done') IS NOT NULL DROP TABLE #transfer_reception_done;
CREATE TABLE #transfer_reception_done (seq int IDENTITY(1,1), what nvarchar(200));
GO

-- The receptions. ix_transfer_reception_created serves the history page (newest first).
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

-- The lines: one row per reception and ERP line (ux_transfer_reception_line); ix_transfer_reception_line_item finds the
-- lines of a scanned item.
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
-- <<< section transfer-reception

-- >>> section ticket-settings-dropped
-- Ticket templates (3.5.0, docs/roadmap/ticket-templates.md, step 6, "Next release"): what 3.5.0 kept one release as
-- source data, read by nothing since (its script carried the values into ticket_template on the pass from 3.4.0): the
-- company_information columns of the old ticket and the general_setup rows of the old printing (GeneralSetupService
-- hid them). invoice_footer_note stays (the A4 invoices). Every database (a head office has both tables). Each column
-- only when there (its default, if a database has one, dropped first); a second run changes nothing.
DECLARE @defaults nvarchar(max) = N'';
SELECT @defaults = @defaults + N'ALTER TABLE company_information DROP CONSTRAINT ' + QUOTENAME(dc.name) + N'; '
FROM sys.default_constraints dc
JOIN sys.columns c ON c.object_id = dc.parent_object_id AND c.column_id = dc.parent_column_id
WHERE dc.parent_object_id = OBJECT_ID(N'company_information')
	AND c.name IN (N'receipt_print_address', N'receipt_show_thank_you', N'receipt_thank_you_text',
		N'receipt_show_software_label', N'receipt_footer_text');
IF @defaults <> N''
	EXEC(@defaults);
GO
DECLARE @dropped nvarchar(max) = N'';
IF COL_LENGTH(N'company_information', N'receipt_print_address') IS NOT NULL
BEGIN
	ALTER TABLE company_information DROP COLUMN receipt_print_address;
	SET @dropped = @dropped + N' receipt_print_address';
END
IF COL_LENGTH(N'company_information', N'receipt_show_thank_you') IS NOT NULL
BEGIN
	ALTER TABLE company_information DROP COLUMN receipt_show_thank_you;
	SET @dropped = @dropped + N' receipt_show_thank_you';
END
IF COL_LENGTH(N'company_information', N'receipt_thank_you_text') IS NOT NULL
BEGIN
	ALTER TABLE company_information DROP COLUMN receipt_thank_you_text;
	SET @dropped = @dropped + N' receipt_thank_you_text';
END
IF COL_LENGTH(N'company_information', N'receipt_show_software_label') IS NOT NULL
BEGIN
	ALTER TABLE company_information DROP COLUMN receipt_show_software_label;
	SET @dropped = @dropped + N' receipt_show_software_label';
END
IF COL_LENGTH(N'company_information', N'receipt_footer_text') IS NOT NULL
BEGIN
	ALTER TABLE company_information DROP COLUMN receipt_footer_text;
	SET @dropped = @dropped + N' receipt_footer_text';
END
-- The three rows, but for a row the General setup change log names (general_setup_change_log.general_setup_id, not
-- null, its foreign key refuses the delete): such a row stays, with its history, hidden as since 3.5.0
-- (GeneralSetupService.RETIRED_CODES). EXEC: a database without the change log table compiles the other branch only.
IF OBJECT_ID(N'general_setup', N'U') IS NOT NULL
BEGIN
	DECLARE @deleted int, @kept int;
	IF OBJECT_ID(N'general_setup_change_log', N'U') IS NOT NULL
	BEGIN
		EXEC(N'DELETE FROM general_setup WHERE code IN (''TICKET_RENDERER'', ''TICKET_SHOW_LOYALTY_BALANCE'', ''TICKET_SHOW_LOYALTY_EARNED'')
			AND NOT EXISTS (SELECT 1 FROM general_setup_change_log l WHERE l.general_setup_id = general_setup.id)');
		SET @deleted = @@ROWCOUNT;
	END
	ELSE
	BEGIN
		DELETE FROM general_setup WHERE code IN ('TICKET_RENDERER', 'TICKET_SHOW_LOYALTY_BALANCE', 'TICKET_SHOW_LOYALTY_EARNED');
		SET @deleted = @@ROWCOUNT;
	END
	SELECT @kept = COUNT(*) FROM general_setup
	WHERE code IN ('TICKET_RENDERER', 'TICKET_SHOW_LOYALTY_BALANCE', 'TICKET_SHOW_LOYALTY_EARNED');
	PRINT CONCAT(N'3.6.0 ticket-settings-dropped: company_information columns dropped:',
		CASE WHEN @dropped = N'' THEN N' none' ELSE @dropped END, N'; general_setup rows deleted: ', @deleted,
		N', kept (named in the change log): ', @kept, N'.');
END
GO
-- <<< section ticket-settings-dropped

UPDATE APP_VERSION SET version = '3.6.0';

-- The notes of 3.6.0 are written again on each run (the script may run more than once). Written from CHANGELOG.md when
-- the version was closed (2026-12-06).
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.6.0';

INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.6.0', 'NEW', N'Conventions (option, activée sur demande) : les conventions d''un organisme et les cartes de ses membres (création, import et export Excel), les promotions « Réservées à » une convention, la carte lue en caisse, les plafonds par jour et par mois, les retours.'),
('3.6.0', 'NEW', N'Conventions : le Relevé d''une convention (par carte, et par magasin au siège) et la page Dépassements du siège, chacun avec son fichier Excel ; la convention dans l''historique des tickets.'),
('3.6.0', 'NEW', N'Conventions au siège : le siège gère les conventions et les cartes de ses magasins, les plafonds comptent les ventes de tout le réseau, et un magasin peut exiger la réponse du siège (« en ligne uniquement »).'),
('3.6.0', 'NEW', N'Conventions : les modes de paiement acceptés par une convention.'),
('3.6.0', 'NEW', N'Promotions : « Dupliquer » crée une nouvelle promotion remplie à partir d''une autre.'),
('3.6.0', 'NEW', N'Fidélité, programme : les lignes en promotion ou en remise et les articles en prix de solde peuvent ne pas donner de points ; chaque mode de paiement donne ou non des points (page Modes de paiement) ; un solde minimum peut être exigé pour la première conversion de points.'),
('3.6.0', 'NEW', N'Fidélité, caisse : les points gagnés s''affichent ligne par ligne (« +n pts », « 0 pt » pour une ligne qui n''en donne pas) et « jusqu''à +n pts » sur le paiement.'),
('3.6.0', 'NEW', N'Droits de caisse « Supprimer une ligne » et « Vider le panier » (page Rôles) : sans le droit, le badge d''un responsable est demandé. À la mise à jour, tous les rôles les reçoivent.'),
('3.6.0', 'NEW', N'« Gestion » depuis la caisse (option, Configuration générale › Caisse et clôture) : un responsable ouvre les pages d''administration depuis la caisse d''un caissier, par mot de passe ou par badge, puis revient à la caisse ; le ticket en cours est conservé.'),
('3.6.0', 'NEW', N'Réception transfert (option, ERP ParaFendri) : les transferts envoyés au magasin sont comptés par scan puis réceptionnés dans l''ERP ; l''historique des réceptions.'),
('3.6.0', 'NEW', N'Stock dans tous les emplacements (option, ERP ParaFendri) : depuis une ligne du panier ou la fiche d''un article, son stock dans chaque emplacement de l''ERP.'),
('3.6.0', 'NEW', N'ERP ParaFendri : les retours, les clôtures de session avec leurs paiements, la facture immédiate d''un ticket et son PDF.'),
('3.6.0', 'IMPROVE', N'Caisse : le bouton « Clients » devient une option du magasin, désactivée par défaut ; sans elle, chaque vente va au client par défaut.'),
('3.6.0', 'IMPROVE', N'Dates : affichées et saisies en jj/mm/aaaa dans la langue de l''écran, au clavier ou au calendrier, sur toutes les pages.'),
('3.6.0', 'IMPROVE', N'Caisse : avec le catalogue masqué, la recherche l''ouvre le temps de la recherche ; le bandeau défilant au-dessus du catalogue disparaît.'),
('3.6.0', 'IMPROVE', N'Siège : l''historique des tickets et des retours et le tableau de bord s''ouvrent beaucoup plus vite sur un long historique.'),
('3.6.0', 'IMPROVE', N'Journal des communications ERP : une ligne par appel, avec la méthode, l''adresse, le statut HTTP et la durée.'),
('3.6.0', 'IMPROVE', N'ERP : un ticket, un retour ou une clôture déjà présent dans l''ERP avec un autre montant est signalé (badge orange) et n''est jamais facturé.'),
('3.6.0', 'FIX', N'Un retour ne peut plus être supprimé.'),
('3.6.0', 'FIX', N'Clôture de session sans aucun montant saisi : elle compte la caisse à 0 et vérifie l''écart comme tout comptage, après confirmation.'),
('3.6.0', 'FIX', N'Caisse : le panier est vidé à la déconnexion et quand un autre utilisateur se connecte après une session expirée.'),
('3.6.0', 'FIX', N'Caisse : annuler un ticket en attente demande le droit « Vider le panier ».'),
('3.6.0', 'FIX', N'Une session expirée ramène à la page de connexion.'),
('3.6.0', 'FIX', N'Historique des tickets : changer le mode de paiement d''un ticket est beaucoup plus rapide sur une longue session.'),
('3.6.0', 'FIX', N'Historique des badges : les passages les plus récents en premier.'),
('3.6.0', 'FIX', N'Retours envoyés à l''ERP : une ligne vendue avec une remise en montant est retournée avec son pourcentage de remise.'),
('3.6.0', 'FIX', N'Vente sans client par défaut configuré : un message clair désigne le réglage « Code client passager » de la Configuration générale.');

PRINT N'3.6.0: APP_VERSION is 3.6.0, release notes written.';
GO

SET NOEXEC OFF;
GO
