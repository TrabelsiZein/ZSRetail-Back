-- ============================================================
-- Version 3.6.0 (in progress) — conventions (docs/roadmap/conventions.md): the tables convention and convention_card
-- (step 1, part B2); the column promotion.convention_id (step 2, part B1: "Réservée à"); the ticket's card and the
-- lines' convention on sales_header / sales_line (step 2, part B3: the sale check); what a ticket with a card counts
-- and the indexes of the counts (step 3, part 2, L1: the limits); the ERP communications log's http_method,
-- http_status and wider url (one row per HTTP call, ParaFendri step 4); at a head office, the convention card of the
-- ticket and return copies and the indexes of a card's counts across the network (step 6, part U1); at a head office,
-- a store's "online only" switch of the conventions (step 6, part S1); the accepted payment methods of a convention
-- (convention_payment_method) and, at a head office, the index of the payment copies by method code (ZEN)
-- ============================================================
-- Deployment order (a database at 3.5.0; CHANGELOG.md, 3.6.0, "Before deployment"):
--   1) Bring the database to 3.5.0 first (db/3.5.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.5.0 or 3.6.0.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.6.0 (from the
-- version step of before) passes the check and gets what it lacks. APP_VERSION is set to 3.6.0 at the end.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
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

UPDATE APP_VERSION SET version = '3.6.0';

-- The release notes of 3.6.0 are written from CHANGELOG.md when the version is closed (nothing to tell the users yet).

GO

SET NOEXEC OFF;
GO
