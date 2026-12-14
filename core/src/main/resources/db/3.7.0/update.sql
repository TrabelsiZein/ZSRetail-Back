-- ============================================================
-- Version 3.7.0 (released 2026-12-14) — the sellers (seller-table, sales-line-seller, ho-line-seller); loyalty
-- members (loyalty-members, arabic-names, loyalty-import); the exchange at the till and between stores, the vouchers
-- of other stores (return-settings, exchange-columns, ho-exchange, ho-foreign-returns, ho-returned-lines,
-- store-foreign-returns, ho-loyalty-returns, ho-foreign-vouchers, number-counter, ho-vouchers, voucher-checks,
-- voucher-uses, payment-reference); the release notes
-- ============================================================
-- Deployment order (a database at 3.6.0; CHANGELOG.md, 3.7.0, "Before deployment"):
--   1) Bring the database to 3.6.0 first (db/3.6.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.6.0 or 3.7.0.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.7.0 passes the
-- check and gets what it lacks. APP_VERSION is set to 3.7.0 at the end. One script for the whole version: a step that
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

-- 3.6.0 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.6.0', '3.7.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.7.0: APP_VERSION is %s; bring the database to 3.6.0 first (db/3.6.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section seller-table
-- Sellers, B2 (docs/modules/sellers.md): the store's sellers ("conseillers de vente"), no login: a code (unique), a
-- name, a card VND-000001 (unique, made by the server), active. A store's table only: created where quick_quantity (a
-- store's table) is, never on a head office. In Hibernate's form (Seller; SellerTableTest checks that every statement
-- Hibernate writes for it is here, word for word): a start with ddl-auto=update adds nothing. Created whether the
-- module is on or off (Hibernate would make it at the start anyway); empty until the Sellers page is used. No data.
IF OBJECT_ID(N'quick_quantity', N'U') IS NOT NULL AND OBJECT_ID(N'seller', N'U') IS NULL
	create table seller (id bigint identity not null, active bit, created_at datetime2, created_by varchar(255),
		updated_at datetime2, updated_by varchar(255), card_number nvarchar(30) not null, code nvarchar(20) not null,
		name nvarchar(100) not null, primary key (id));
GO
IF OBJECT_ID(N'seller', N'U') IS NOT NULL AND OBJECT_ID(N'uk_seller_code', N'UQ') IS NULL
	alter table seller add constraint uk_seller_code unique (code);
IF OBJECT_ID(N'seller', N'U') IS NOT NULL AND OBJECT_ID(N'uk_seller_card_number', N'UQ') IS NULL
	alter table seller add constraint uk_seller_card_number unique (card_number);
IF OBJECT_ID(N'seller', N'U') IS NOT NULL
BEGIN
	DECLARE @sellers int;
	SELECT @sellers = COUNT(*) FROM seller;
	PRINT CONCAT(N'3.7.0 seller-table: seller is there, ', @sellers, N' seller(s).');
END
ELSE
	PRINT N'3.7.0 seller-table: not a store database, no seller table.';
GO
-- <<< section seller-table

-- >>> section sales-line-seller
-- Sellers, B3 (docs/modules/sellers.md): the seller of a ticket line, sales_line.seller_id, nullable (null: no seller,
-- every line of before), and its index (is a seller used, the report per seller). On every database that has sales_line
-- (a head office has the table, empty: the same as Hibernate makes it). No foreign key: core's SalesLine does not know
-- the store's table seller (a seller a line names is never deleted). In Hibernate's form (SalesLineSellerColumnTest).
IF OBJECT_ID(N'sales_line', N'U') IS NOT NULL AND COL_LENGTH(N'sales_line', N'seller_id') IS NULL
	alter table sales_line add seller_id bigint;
GO
IF OBJECT_ID(N'sales_line', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_sales_line_seller' AND object_id = OBJECT_ID(N'sales_line'))
	create index ix_sales_line_seller on sales_line (seller_id);
GO
IF COL_LENGTH(N'sales_line', N'seller_id') IS NOT NULL
	PRINT N'3.7.0 sales-line-seller: sales_line.seller_id and ix_sales_line_seller are there.';
GO
-- <<< section sales-line-seller

-- >>> section ho-line-seller
-- Sellers, B6 (decision 8): the head office's copies of the ticket and return lines keep the seller's code and name as
-- the store sent them (ho_ticket_line, ho_return_line: seller_code nvarchar(20), seller_name nvarchar(100), nullable;
-- null: no seller, every copy of before). On a head office database only (guarded by its tables). In Hibernate's form
-- (HoLineSellerColumnsTest).
IF OBJECT_ID(N'ho_ticket_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_line', N'seller_code') IS NULL
	alter table ho_ticket_line add seller_code nvarchar(20);
GO
IF OBJECT_ID(N'ho_ticket_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_line', N'seller_name') IS NULL
	alter table ho_ticket_line add seller_name nvarchar(100);
GO
IF OBJECT_ID(N'ho_return_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return_line', N'seller_code') IS NULL
	alter table ho_return_line add seller_code nvarchar(20);
GO
IF OBJECT_ID(N'ho_return_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return_line', N'seller_name') IS NULL
	alter table ho_return_line add seller_name nvarchar(100);
GO
IF OBJECT_ID(N'ho_ticket_line', N'U') IS NULL
	PRINT N'3.7.0 ho-line-seller: not a head office database, nothing to add.';
ELSE IF COL_LENGTH(N'ho_ticket_line', N'seller_name') IS NOT NULL AND COL_LENGTH(N'ho_return_line', N'seller_name') IS NOT NULL
	PRINT N'3.7.0 ho-line-seller: the seller columns of ho_ticket_line and ho_return_line are there.';
GO
-- <<< section ho-line-seller

-- >>> section loyalty-members
-- Loyalty members, step 1 (docs/modules/loyalty.md, "Members: indexes, names, search, numbering"): before the members
-- import, on every store and head office (both have the loyalty tables). In Hibernate's form (LoyaltyMembersScriptTest):
-- a start with ddl-auto=update creates the two indexes itself, the script then adds nothing; it never changes a column's
-- type, hence the names below.
--   ix_loyalty_member_phone: the phone uniqueness check reads the members by phone at each enrolment (a scan before).
--   ix_loyalty_transaction_member: a member's movements (history, first conversion rule, returns; a scan before).
--   first_name, last_name: nvarchar(100), an Arabic name was stored as "?". Each column keeps its nullability (NOT NULL
--   as Hibernate made it); a column longer than 100 (never made by this application) is left as it is, with a message.
IF OBJECT_ID(N'loyalty_member', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_loyalty_member_phone' AND object_id = OBJECT_ID(N'loyalty_member'))
	create index ix_loyalty_member_phone on loyalty_member (phone);
GO
IF OBJECT_ID(N'loyalty_transaction', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_loyalty_transaction_member' AND object_id = OBJECT_ID(N'loyalty_transaction'))
	create index ix_loyalty_transaction_member on loyalty_transaction (loyalty_member_id);
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'loyalty_member') AND name = N'first_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 100 AND is_nullable = 0)
	alter table loyalty_member alter column first_name nvarchar(100) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'loyalty_member') AND name = N'first_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 100 AND is_nullable = 1)
	alter table loyalty_member alter column first_name nvarchar(100) null;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'loyalty_member') AND name = N'last_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 100 AND is_nullable = 0)
	alter table loyalty_member alter column last_name nvarchar(100) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'loyalty_member') AND name = N'last_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 100 AND is_nullable = 1)
	alter table loyalty_member alter column last_name nvarchar(100) null;
GO
IF OBJECT_ID(N'loyalty_member', N'U') IS NULL
	PRINT N'3.7.0 loyalty-members: no loyalty_member table, nothing to do.';
ELSE IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'loyalty_member')
	AND name IN (N'first_name', N'last_name') AND system_type_id = TYPE_ID(N'varchar'))
	PRINT N'3.7.0 loyalty-members: WARNING, a name column of loyalty_member is still varchar (longer than 100): not changed.';
ELSE IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_loyalty_member_phone' AND object_id = OBJECT_ID(N'loyalty_member'))
	AND EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_loyalty_transaction_member' AND object_id = OBJECT_ID(N'loyalty_transaction'))
	PRINT N'3.7.0 loyalty-members: the two indexes are there, the names are nvarchar.';
GO
-- <<< section loyalty-members
-- >>> section arabic-names
-- Loyalty members, step 1 clean-up (docs/modules/loyalty.md, "Members: indexes, names, search, numbering"): the
-- columns a member's name reaches besides loyalty_member, from varchar to nvarchar of the same length, so an Arabic
-- name is no longer stored as "?". The entities say @Nationalized (ArabicNameColumnsTest in headoffice and store):
-- ddl-auto never changes a type, the script does. Each column keeps its nullability; a table this database does not
-- have (ho_ticket on a store made since 2.3, hol_* on a head office) is passed; a column longer than its length here
-- (never made by this application) is left as it is, with a message.
--   ho_ticket: customer_name, cashier_name, loyalty_member_name (the head office's copies of the tickets).
--   hol_down_record: record_name (a member copied down), reason, info (may quote a name).
--   hol_loyalty_member_copy.last_error, hol_exchange_log.error (a head office message may quote a name).
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'ho_ticket') AND name = N'customer_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 255 AND is_nullable = 0)
	alter table ho_ticket alter column customer_name nvarchar(255) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'ho_ticket') AND name = N'customer_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 255 AND is_nullable = 1)
	alter table ho_ticket alter column customer_name nvarchar(255) null;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'ho_ticket') AND name = N'cashier_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 255 AND is_nullable = 0)
	alter table ho_ticket alter column cashier_name nvarchar(255) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'ho_ticket') AND name = N'cashier_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 255 AND is_nullable = 1)
	alter table ho_ticket alter column cashier_name nvarchar(255) null;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'ho_ticket') AND name = N'loyalty_member_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 255 AND is_nullable = 0)
	alter table ho_ticket alter column loyalty_member_name nvarchar(255) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'ho_ticket') AND name = N'loyalty_member_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 255 AND is_nullable = 1)
	alter table ho_ticket alter column loyalty_member_name nvarchar(255) null;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_down_record') AND name = N'record_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 255 AND is_nullable = 0)
	alter table hol_down_record alter column record_name nvarchar(255) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_down_record') AND name = N'record_name'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 255 AND is_nullable = 1)
	alter table hol_down_record alter column record_name nvarchar(255) null;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_down_record') AND name = N'reason'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 1000 AND is_nullable = 0)
	alter table hol_down_record alter column reason nvarchar(1000) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_down_record') AND name = N'reason'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 1000 AND is_nullable = 1)
	alter table hol_down_record alter column reason nvarchar(1000) null;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_down_record') AND name = N'info'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 1000 AND is_nullable = 0)
	alter table hol_down_record alter column info nvarchar(1000) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_down_record') AND name = N'info'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 1000 AND is_nullable = 1)
	alter table hol_down_record alter column info nvarchar(1000) null;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_loyalty_member_copy') AND name = N'last_error'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 1000 AND is_nullable = 0)
	alter table hol_loyalty_member_copy alter column last_error nvarchar(1000) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_loyalty_member_copy') AND name = N'last_error'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 1000 AND is_nullable = 1)
	alter table hol_loyalty_member_copy alter column last_error nvarchar(1000) null;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_exchange_log') AND name = N'error'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 1000 AND is_nullable = 0)
	alter table hol_exchange_log alter column error nvarchar(1000) not null;
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'hol_exchange_log') AND name = N'error'
	AND system_type_id = TYPE_ID(N'varchar') AND max_length BETWEEN 1 AND 1000 AND is_nullable = 1)
	alter table hol_exchange_log alter column error nvarchar(1000) null;
GO
DECLARE @left int = (SELECT COUNT(*) FROM sys.columns c
	JOIN (VALUES (N'ho_ticket', N'customer_name'), (N'ho_ticket', N'cashier_name'), (N'ho_ticket', N'loyalty_member_name'),
		(N'hol_down_record', N'record_name'), (N'hol_down_record', N'reason'), (N'hol_down_record', N'info'),
		(N'hol_loyalty_member_copy', N'last_error'), (N'hol_exchange_log', N'error')) AS v(t, c)
	ON c.object_id = OBJECT_ID(v.t) AND c.name = v.c WHERE c.system_type_id = TYPE_ID(N'varchar'));
IF @left > 0
	PRINT N'3.7.0 arabic-names: WARNING, ' + CAST(@left AS nvarchar(10)) + N' column(s) still varchar (longer than here): not changed.';
ELSE
	PRINT N'3.7.0 arabic-names: the name and message columns of this database are nvarchar.';
GO
-- <<< section arabic-names

-- >>> section loyalty-import
-- Loyalty members step 2b (docs/modules/loyalty.md, "Members import"): the record of each members import run
-- (loyalty_import_run: who, when, the file, dry run or not, status, counts) and its lines refused or warned about
-- (loyalty_import_line, per run and Excel row). On every database (the import is the head office's today; a store whose
-- loyalty is its own may get it later), in Hibernate's form (LoyaltyImportTablesTest): a start adds nothing. No data.
IF OBJECT_ID(N'loyalty_import_run', N'U') IS NULL
	create table loyalty_import_run (id bigint identity not null, active bit, created_at datetime2,
		created_by varchar(255), updated_at datetime2, updated_by varchar(255), dry_run bit not null, ended_at datetime2,
		error_code varchar(60), error_params nvarchar(1000), file_name nvarchar(255), file_size bigint, imported int,
		lines_read int, member_function_id bigint, member_function_name nvarchar(100), phase varchar(20),
		progress_done int, progress_total int, refused int, started_at datetime2, status varchar(20) not null,
		user_name nvarchar(100), warnings int, primary key (id));
GO
IF OBJECT_ID(N'loyalty_import_line', N'U') IS NULL
	create table loyalty_import_line (id bigint identity not null, card_number nvarchar(100), code varchar(60) not null,
		excel_column int, excel_row int not null, params nvarchar(1000), run_id bigint not null,
		severity varchar(10) not null, primary key (id));
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_loyalty_import_line_run'
		AND object_id = OBJECT_ID(N'loyalty_import_line'))
	create index ix_loyalty_import_line_run on loyalty_import_line (run_id, excel_row);
GO
BEGIN
	DECLARE @runs int;
	SELECT @runs = COUNT(*) FROM loyalty_import_run;
	PRINT CONCAT(N'3.7.0 loyalty-import: loyalty_import_run and loyalty_import_line are there, ', @runs, N' run(s).');
END
GO
-- <<< section loyalty-import

-- >>> section return-settings
-- Exchange, part 1a (docs/roadmap/exchange.md): two store settings of the returns. RETURN_VOUCHER_ENABLED true (a return
-- given as a voucher stays allowed: every store did it before) and EXCHANGE_ENABLED false (the exchange at the till, off
-- until the store asks for it). A store database only (quick_quantity is a store's table): a head office never sells.
-- A row already there keeps its value. The application seeds the same rows at its start (ZZDataInitializer); a row
-- absent is read as these defaults anyway (ReturnSettings), so nothing changes for a store whatever runs first.
IF OBJECT_ID(N'quick_quantity', N'U') IS NOT NULL AND OBJECT_ID(N'general_setup', N'U') IS NOT NULL
BEGIN
	IF NOT EXISTS (SELECT 1 FROM general_setup WHERE code = 'RETURN_VOUCHER_ENABLED')
		INSERT INTO general_setup (active, created_at, created_by, updated_at, updated_by, code, valeur, description,
			read_only, config_type, config_options)
		VALUES (1, SYSDATETIME(), 'System', SYSDATETIME(), 'System', 'RETURN_VOUCHER_ENABLED', 'true',
			'If true, a return can be given as a return voucher (bon de retour). If false, no voucher is made at a return: a cash refund (if allowed) or an exchange only.',
			0, 'BOOLEAN', NULL);
	IF NOT EXISTS (SELECT 1 FROM general_setup WHERE code = 'EXCHANGE_ENABLED')
		INSERT INTO general_setup (active, created_at, created_by, updated_at, updated_by, code, valeur, description,
			read_only, config_type, config_options)
		VALUES (1, SYSDATETIME(), 'System', SYSDATETIME(), 'System', 'EXCHANGE_ENABLED', 'false',
			'If true, the till offers the exchange: the customer returns items and takes others in one operation, paying the difference. Never cash back.',
			0, 'BOOLEAN', NULL);
	DECLARE @voucher nvarchar(255), @exchange nvarchar(255);
	SELECT @voucher = valeur FROM general_setup WHERE code = 'RETURN_VOUCHER_ENABLED';
	SELECT @exchange = valeur FROM general_setup WHERE code = 'EXCHANGE_ENABLED';
	PRINT CONCAT(N'3.7.0 return-settings: RETURN_VOUCHER_ENABLED = ', @voucher, N', EXCHANGE_ENABLED = ', @exchange, N'.');
END
ELSE
	PRINT N'3.7.0 return-settings: not a store database, nothing to add.';
GO
-- <<< section return-settings

-- >>> section exchange-columns
-- Exchange, part 1b (docs/roadmap/exchange.md): four nullable columns, null on every row of before (nothing changes for
-- them): the return and the ticket of an exchange name each other (return_header.exchange_sales_header_id,
-- sales_header.exchange_return_id), the payment made with the exchange's own voucher is marked
-- (payment.exchange_credit: it always earns loyalty points), and the credit a customer gave up is kept on its voucher
-- (return_voucher.forfeited_amount, the voucher closed). On every database that has the tables (a head office has them,
-- empty: the same as Hibernate makes them). No foreign key, no index. In Hibernate's form (ExchangeColumnsTest).
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL AND COL_LENGTH(N'sales_header', N'exchange_return_id') IS NULL
	alter table sales_header add exchange_return_id bigint;
GO
IF OBJECT_ID(N'return_header', N'U') IS NOT NULL AND COL_LENGTH(N'return_header', N'exchange_sales_header_id') IS NULL
	alter table return_header add exchange_sales_header_id bigint;
GO
IF OBJECT_ID(N'payment', N'U') IS NOT NULL AND COL_LENGTH(N'payment', N'exchange_credit') IS NULL
	alter table payment add exchange_credit bit;
GO
IF OBJECT_ID(N'return_voucher', N'U') IS NOT NULL AND COL_LENGTH(N'return_voucher', N'forfeited_amount') IS NULL
	alter table return_voucher add forfeited_amount double precision;
GO
IF COL_LENGTH(N'sales_header', N'exchange_return_id') IS NOT NULL
	PRINT N'3.7.0 exchange-columns: the exchange columns are there.';
GO
-- <<< section exchange-columns

-- >>> section ho-exchange
-- Exchange, part 1d (docs/roadmap/exchange.md): the head office's copies keep the exchange's link as the store sent it,
-- by number (ho_ticket.exchange_return_number, ho_return.exchange_sales_number: varchar(50)) and the credit the customer
-- gave up (ho_return.voucher_forfeited_amount); nullable, null on every copy of before and from an older store. On a
-- head office database only (guarded by its tables). In Hibernate's form (HoExchangeColumnsTest).
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'exchange_return_number') IS NULL
	alter table ho_ticket add exchange_return_number varchar(50);
GO
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'exchange_sales_number') IS NULL
	alter table ho_return add exchange_sales_number varchar(50);
GO
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'voucher_forfeited_amount') IS NULL
	alter table ho_return add voucher_forfeited_amount double precision;
GO
IF OBJECT_ID(N'ho_ticket', N'U') IS NULL
	PRINT N'3.7.0 ho-exchange: not a head office database, nothing to add.';
ELSE IF COL_LENGTH(N'ho_ticket', N'exchange_return_number') IS NOT NULL AND COL_LENGTH(N'ho_return', N'voucher_forfeited_amount') IS NOT NULL
	PRINT N'3.7.0 ho-exchange: the exchange columns of ho_ticket and ho_return are there.';
GO
-- <<< section ho-exchange

-- >>> section ho-foreign-returns
-- Exchange step 2, part 2a (docs/roadmap/exchange.md): the switch "Participe aux échanges inter-magasins" of a store's
-- row on the head office Stores page (ho_store.foreign_returns, bit); nullable, null read as off: every store of before
-- stays out of the exchanges between stores until the switch is turned on. On a head office database only (guarded by
-- its table). In Hibernate's form (HoExchangeColumnsTest).
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'foreign_returns') IS NULL
	alter table ho_store add foreign_returns bit;
GO
IF OBJECT_ID(N'ho_store', N'U') IS NULL
	PRINT N'3.7.0 ho-foreign-returns: not a head office database, nothing to add.';
ELSE IF COL_LENGTH(N'ho_store', N'foreign_returns') IS NOT NULL
	PRINT N'3.7.0 ho-foreign-returns: ho_store.foreign_returns is there.';
GO
-- <<< section ho-foreign-returns

-- >>> section ho-returned-lines
-- Exchange step 2, part 2b (docs/roadmap/exchange.md): what is returned of each ticket line is counted from the return
-- copies (no table of its own). ho_return_line.original_line_no (int) is the returned line's position in its ticket's
-- copy, ho_return.original_store_code (varchar(50)) the selling store on the return of another store's ticket; both
-- nullable, null on every copy of before. The two indexes find a ticket by its number alone and the returns of a ticket.
-- On a head office database only (guarded by its tables). In Hibernate's form (HoExchangeColumnsTest). The indexes read
-- every ticket and return once: on a large head office, run it outside the opening hours.
IF OBJECT_ID(N'ho_return_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return_line', N'original_line_no') IS NULL
	alter table ho_return_line add original_line_no int;
GO
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'original_store_code') IS NULL
	alter table ho_return add original_store_code varchar(50);
GO
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_sales_number' AND object_id = OBJECT_ID(N'ho_ticket'))
	create index ix_ho_ticket_sales_number on ho_ticket (sales_number);
GO
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_return_original_sales_number' AND object_id = OBJECT_ID(N'ho_return'))
	create index ix_ho_return_original_sales_number on ho_return (original_sales_number);
GO
IF OBJECT_ID(N'ho_ticket', N'U') IS NULL
	PRINT N'3.7.0 ho-returned-lines: not a head office database, nothing to add.';
ELSE IF COL_LENGTH(N'ho_return_line', N'original_line_no') IS NOT NULL
		AND COL_LENGTH(N'ho_return', N'original_store_code') IS NOT NULL
		AND EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_sales_number')
		AND EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_return_original_sales_number')
	PRINT N'3.7.0 ho-returned-lines: the two columns and the two indexes are there.';
GO
-- <<< section ho-returned-lines

-- >>> section store-foreign-returns
-- Exchange step 2, part 2c (docs/roadmap/exchange.md): a store gives back, in an exchange, a ticket of another store of
-- the network. That ticket is not in its database: return_header.original_sales_header_id and
-- return_line.original_sales_line_id become nullable (their foreign keys stay), and a snapshot of the ticket and of its
-- lines is kept on the return (all null on every return of before and on every return of the store's own tickets):
-- return_header original_store_code, original_store_name, original_sales_number, original_sales_date,
-- original_customer_code, original_loyalty_card (null until part 2e); return_line original_line_no,
-- original_discount_percentage, original_promotion_code, original_vat_percent. A column in an index cannot change, so
-- ix_return_line_original_sales_line is dropped and made again (the same). In Hibernate's form (ExchangeColumnsTest).
-- Run on a store database (the head office's return tables, empty, are changed the same, harmlessly).
IF OBJECT_ID(N'return_header', N'U') IS NOT NULL
	AND COLUMNPROPERTY(OBJECT_ID(N'return_header'), N'original_sales_header_id', 'AllowsNull') = 0
	alter table return_header alter column original_sales_header_id bigint null;
GO
IF OBJECT_ID(N'return_line', N'U') IS NOT NULL
	AND COLUMNPROPERTY(OBJECT_ID(N'return_line'), N'original_sales_line_id', 'AllowsNull') = 0
BEGIN
	IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_return_line_original_sales_line' AND object_id = OBJECT_ID(N'return_line'))
		drop index ix_return_line_original_sales_line on return_line;
	alter table return_line alter column original_sales_line_id bigint null;
END
GO
IF OBJECT_ID(N'return_line', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_return_line_original_sales_line' AND object_id = OBJECT_ID(N'return_line'))
	create index ix_return_line_original_sales_line on return_line (original_sales_line_id);
GO
IF OBJECT_ID(N'return_header', N'U') IS NOT NULL AND COL_LENGTH(N'return_header', N'original_store_code') IS NULL
	alter table return_header add original_store_code varchar(50);
GO
IF OBJECT_ID(N'return_header', N'U') IS NOT NULL AND COL_LENGTH(N'return_header', N'original_store_name') IS NULL
	alter table return_header add original_store_name varchar(255);
GO
IF OBJECT_ID(N'return_header', N'U') IS NOT NULL AND COL_LENGTH(N'return_header', N'original_sales_number') IS NULL
	alter table return_header add original_sales_number varchar(255);
GO
IF OBJECT_ID(N'return_header', N'U') IS NOT NULL AND COL_LENGTH(N'return_header', N'original_sales_date') IS NULL
	alter table return_header add original_sales_date datetime2;
GO
IF OBJECT_ID(N'return_header', N'U') IS NOT NULL AND COL_LENGTH(N'return_header', N'original_customer_code') IS NULL
	alter table return_header add original_customer_code varchar(255);
GO
IF OBJECT_ID(N'return_header', N'U') IS NOT NULL AND COL_LENGTH(N'return_header', N'original_loyalty_card') IS NULL
	alter table return_header add original_loyalty_card varchar(255);
GO
IF OBJECT_ID(N'return_line', N'U') IS NOT NULL AND COL_LENGTH(N'return_line', N'original_line_no') IS NULL
	alter table return_line add original_line_no int;
GO
IF OBJECT_ID(N'return_line', N'U') IS NOT NULL AND COL_LENGTH(N'return_line', N'original_discount_percentage') IS NULL
	alter table return_line add original_discount_percentage double precision;
GO
IF OBJECT_ID(N'return_line', N'U') IS NOT NULL AND COL_LENGTH(N'return_line', N'original_promotion_code') IS NULL
	alter table return_line add original_promotion_code varchar(100);
GO
IF OBJECT_ID(N'return_line', N'U') IS NOT NULL AND COL_LENGTH(N'return_line', N'original_vat_percent') IS NULL
	alter table return_line add original_vat_percent int;
GO
IF OBJECT_ID(N'return_header', N'U') IS NULL
	PRINT N'3.7.0 store-foreign-returns: no return table, nothing to change.';
ELSE IF COLUMNPROPERTY(OBJECT_ID(N'return_header'), N'original_sales_header_id', 'AllowsNull') = 1
		AND COLUMNPROPERTY(OBJECT_ID(N'return_line'), N'original_sales_line_id', 'AllowsNull') = 1
		AND COL_LENGTH(N'return_header', N'original_loyalty_card') IS NOT NULL
		AND COL_LENGTH(N'return_line', N'original_vat_percent') IS NOT NULL
		AND EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_return_line_original_sales_line')
	PRINT N'3.7.0 store-foreign-returns: the originals are nullable, the ten snapshot columns and the index are there.';
GO
-- <<< section store-foreign-returns

-- >>> section ho-loyalty-returns
-- Exchange step 2, part 2e (docs/roadmap/exchange.md): the loyalty of a ticket given back in another store. The head office
-- keeps what a ticket's points were earned on (ho_ticket.loyalty_earn_base) and which lines earned none
-- (ho_ticket_line.loyalty_eligible, false only), and what each return took of the member's points
-- (ho_return.loyalty_points_reversed, loyalty_points_given_back). All nullable, null on every copy of before: no data
-- written. On a head office database only (guarded by its tables). In Hibernate's form (HoExchangeColumnsTest).
IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket', N'loyalty_earn_base') IS NULL
	alter table ho_ticket add loyalty_earn_base double precision;
GO
IF OBJECT_ID(N'ho_ticket_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_line', N'loyalty_eligible') IS NULL
	alter table ho_ticket_line add loyalty_eligible bit;
GO
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'loyalty_points_reversed') IS NULL
	alter table ho_return add loyalty_points_reversed int;
GO
IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL AND COL_LENGTH(N'ho_return', N'loyalty_points_given_back') IS NULL
	alter table ho_return add loyalty_points_given_back int;
GO
IF OBJECT_ID(N'ho_ticket', N'U') IS NULL
	PRINT N'3.7.0 ho-loyalty-returns: not a head office database, nothing to add.';
ELSE IF COL_LENGTH(N'ho_ticket', N'loyalty_earn_base') IS NOT NULL
		AND COL_LENGTH(N'ho_ticket_line', N'loyalty_eligible') IS NOT NULL
		AND COL_LENGTH(N'ho_return', N'loyalty_points_reversed') IS NOT NULL
		AND COL_LENGTH(N'ho_return', N'loyalty_points_given_back') IS NOT NULL
	PRINT N'3.7.0 ho-loyalty-returns: the four columns are there.';
GO
-- <<< section ho-loyalty-returns

-- >>> section ho-foreign-vouchers
-- Exchange step 3, part 3a (docs/roadmap/exchange.md): the switch "Accepte les bons des autres magasins" of a store's
-- row on the head office Stores page (ho_store.foreign_vouchers, bit); nullable, null read as off: every store of
-- before stays out of the vouchers between stores until the switch is turned on. On a head office database only
-- (guarded by its table). In Hibernate's form (HoExchangeColumnsTest).
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'foreign_vouchers') IS NULL
	alter table ho_store add foreign_vouchers bit;
GO
IF OBJECT_ID(N'ho_store', N'U') IS NULL
	PRINT N'3.7.0 ho-foreign-vouchers: not a head office database, nothing to add.';
ELSE IF COL_LENGTH(N'ho_store', N'foreign_vouchers') IS NOT NULL
	PRINT N'3.7.0 ho-foreign-vouchers: ho_store.foreign_vouchers is there.';
GO
-- <<< section ho-foreign-vouchers

-- >>> section number-counter
-- Exchange step 3, part 3b (docs/roadmap/exchange.md): the store's number series, one row per series, its month and
-- its last value (number_counter). Series VOU: the vouchers numbered VOU-<store code>-<yyyyMM>-<NNNNNN> while the store
-- takes part in the vouchers between stores; the row is updated in the return's transaction (locked until it ends).
-- The row VOU is made here (month empty, 0: no number taken), so two first vouchers at the same time never both make
-- it. A store's table only: created where quick_quantity (a store's table) is, never on a head office. In Hibernate's
-- form (NumberCounterTableTest): a start with ddl-auto=update adds nothing. The vouchers of before keep their numbers.
IF OBJECT_ID(N'quick_quantity', N'U') IS NOT NULL AND OBJECT_ID(N'number_counter', N'U') IS NULL
	create table number_counter (id bigint identity not null, code varchar(20) not null,
		counter_month varchar(6) not null, last_value bigint not null, primary key (id));
GO
IF OBJECT_ID(N'number_counter', N'U') IS NOT NULL AND OBJECT_ID(N'uk_number_counter_code', N'UQ') IS NULL
	alter table number_counter add constraint uk_number_counter_code unique (code);
GO
-- Nested: SQL Server does not stop an AND at its first false part, and a head office has no number_counter.
IF OBJECT_ID(N'number_counter', N'U') IS NOT NULL
BEGIN
	IF NOT EXISTS (SELECT 1 FROM number_counter WHERE code = 'VOU')
		INSERT INTO number_counter (code, counter_month, last_value) VALUES ('VOU', '', 0);
END
GO
IF OBJECT_ID(N'number_counter', N'U') IS NOT NULL
BEGIN
	DECLARE @month varchar(6), @last bigint;
	SELECT @month = counter_month, @last = last_value FROM number_counter WHERE code = 'VOU';
	PRINT CONCAT(N'3.7.0 number-counter: number_counter is there, VOU month ''', @month, N''' last ', @last, N'.');
END
ELSE
	PRINT N'3.7.0 number-counter: not a store database, no number_counter table.';
GO
-- <<< section number-counter

-- >>> section ho-vouchers
-- Exchange step 3, part 3c (docs/roadmap/exchange.md): the head office's registry of the stores' return vouchers
-- (ho_voucher: issuing store, number, amount, used, given up, expiry, OPEN or CLOSED, how the row was made) and the uses
-- other stores hold of them (ho_voucher_use: voucher, using store, sale number, amount, HOLD / CONFIRMED / RELEASED).
-- On a head office database only (guarded by ho_store). In Hibernate's form (HoVoucherTablesTest): a start with
-- ddl-auto=update adds nothing. Then the vouchers of the return copies already here are loaded once (source LOADED,
-- used amount unknown until the store sends the return again or its snapshot): CLOSED when the return is cancelled or
-- its rest was given up in an exchange, else OPEN. Run again, it loads only a voucher not yet in the registry.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_voucher', N'U') IS NULL
	create table ho_voucher (id bigint identity not null, active bit, created_at datetime2, created_by varchar(255),
		updated_at datetime2, updated_by varchar(255), amount double precision, expiry_date date,
		forfeited_amount double precision, return_number varchar(50), source varchar(20) not null,
		status varchar(20) not null, used_amount double precision, voucher_date datetime2,
		voucher_number varchar(100) not null, store_id bigint not null, primary key (id));
GO
IF OBJECT_ID(N'ho_voucher', N'U') IS NOT NULL AND OBJECT_ID(N'uk_ho_voucher_store_number', N'UQ') IS NULL
	alter table ho_voucher add constraint uk_ho_voucher_store_number unique (store_id, voucher_number);
GO
IF OBJECT_ID(N'ho_voucher', N'U') IS NOT NULL AND OBJECT_ID(N'fk_ho_voucher_store', N'F') IS NULL
	alter table ho_voucher add constraint fk_ho_voucher_store foreign key (store_id) references ho_store;
GO
IF OBJECT_ID(N'ho_voucher', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_voucher_number' AND object_id = OBJECT_ID(N'ho_voucher'))
	create index ix_ho_voucher_number on ho_voucher (voucher_number);
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_voucher_use', N'U') IS NULL
	create table ho_voucher_use (id bigint identity not null, active bit, created_at datetime2, created_by varchar(255),
		updated_at datetime2, updated_by varchar(255), amount double precision not null, confirmed_at datetime2,
		held_at datetime2, released_at datetime2, released_by varchar(100), sales_number varchar(50) not null,
		status varchar(12) not null,
		store_id bigint not null, voucher_id bigint not null, primary key (id));
GO
IF OBJECT_ID(N'ho_voucher_use', N'U') IS NOT NULL AND OBJECT_ID(N'uk_ho_voucher_use_key', N'UQ') IS NULL
	alter table ho_voucher_use add constraint uk_ho_voucher_use_key unique (voucher_id, store_id, sales_number);
GO
IF OBJECT_ID(N'ho_voucher_use', N'U') IS NOT NULL AND OBJECT_ID(N'fk_ho_voucher_use_store', N'F') IS NULL
	alter table ho_voucher_use add constraint fk_ho_voucher_use_store foreign key (store_id) references ho_store;
GO
IF OBJECT_ID(N'ho_voucher_use', N'U') IS NOT NULL AND OBJECT_ID(N'fk_ho_voucher_use_voucher', N'F') IS NULL
	alter table ho_voucher_use add constraint fk_ho_voucher_use_voucher foreign key (voucher_id) references ho_voucher;
GO
IF OBJECT_ID(N'ho_voucher_use', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_voucher_use_status' AND object_id = OBJECT_ID(N'ho_voucher_use'))
	create index ix_ho_voucher_use_status on ho_voucher_use (status);
GO
-- Nested: SQL Server does not stop an AND at its first false part, and a store database has neither table.
IF OBJECT_ID(N'ho_voucher', N'U') IS NOT NULL
BEGIN
	DECLARE @loaded int, @total int;
	INSERT INTO ho_voucher (active, created_at, created_by, updated_at, store_id, voucher_number, return_number,
		voucher_date, amount, used_amount, forfeited_amount, expiry_date, status, source)
	SELECT 1, GETDATE(), 'db/3.7.0', GETDATE(), r.store_id, r.voucher_number, r.return_number,
		r.return_date, r.voucher_amount, NULL, r.voucher_forfeited_amount, r.voucher_expiry_date,
		CASE WHEN r.status = 'CANCELLED' OR COALESCE(r.voucher_forfeited_amount, 0) > 0 THEN 'CLOSED' ELSE 'OPEN' END,
		'LOADED'
	FROM ho_return r
	WHERE r.voucher_number IS NOT NULL
		AND r.id = (SELECT MAX(r2.id) FROM ho_return r2 WHERE r2.store_id = r.store_id AND r2.voucher_number = r.voucher_number)
		AND NOT EXISTS (SELECT 1 FROM ho_voucher v WHERE v.store_id = r.store_id AND v.voucher_number = r.voucher_number);
	SET @loaded = @@ROWCOUNT;
	SELECT @total = COUNT(*) FROM ho_voucher; -- PRINT takes no subquery (Msg 1046)
	PRINT CONCAT(N'3.7.0 ho-vouchers: ho_voucher and ho_voucher_use are there, ', @loaded,
		N' voucher(s) loaded from the return copies, ', @total, N' in the registry.');
END
ELSE
	PRINT N'3.7.0 ho-vouchers: not a head office database, nothing to add.';
GO
-- <<< section ho-vouchers

-- >>> section voucher-checks
-- Exchange step 3, parts 3d + 3e (docs/roadmap/exchange.md): two nullable columns, null on every row of before. A return
-- voucher payment held at the head office names the voucher's issuing store (payment.voucher_store_code: another
-- store's voucher, or this store's own checked there); the part of a voucher's used amount held at the head office
-- (return_voucher.checked_used_amount): the return's copy and the snapshot report only the rest, the head office counts
-- those uses from its holds. On every database that has the tables (a head office has them, empty: the same as
-- Hibernate makes them). No foreign key, no index. In Hibernate's form (VoucherCheckColumnsTest).
IF OBJECT_ID(N'payment', N'U') IS NOT NULL AND COL_LENGTH(N'payment', N'voucher_store_code') IS NULL
	alter table payment add voucher_store_code varchar(50);
GO
IF OBJECT_ID(N'return_voucher', N'U') IS NOT NULL AND COL_LENGTH(N'return_voucher', N'checked_used_amount') IS NULL
	alter table return_voucher add checked_used_amount double precision;
GO
IF COL_LENGTH(N'payment', N'voucher_store_code') IS NOT NULL AND COL_LENGTH(N'return_voucher', N'checked_used_amount') IS NOT NULL
	PRINT N'3.7.0 voucher-checks: payment.voucher_store_code and return_voucher.checked_used_amount are there.';
ELSE
	PRINT N'3.7.0 voucher-checks: no payment or return_voucher table here, nothing to add.';
GO
-- <<< section voucher-checks

-- >>> section voucher-uses
-- Exchange step 3, part 3f (docs/roadmap/exchange.md "Part 3f"). Store: return_voucher_use, the uses of the store's
-- vouchers made in other stores and confirmed by the head office, copied down (one row per voucher, using store, sale
-- number; each raised the voucher's used and checked amounts once). A store's table only: created where quick_quantity
-- (a store's table) is, never on a head office. Head office: ho_voucher_use.released_by, who released a hold that was
-- not the using store's own release (a user's login by hand, SALES_COPY when the sale's copy showed the answer was
-- lost); nullable, null on every row of before; where ho_voucher_use is (section ho-vouchers creates it with the
-- column on a new database; this adds it where ho-vouchers ran before part 3f). In Hibernate's form (VoucherUsesTablesTest,
-- HoVoucherUseReleasedByTest): a start with ddl-auto=update adds nothing. No row written.
IF OBJECT_ID(N'quick_quantity', N'U') IS NOT NULL AND OBJECT_ID(N'return_voucher_use', N'U') IS NULL
	create table return_voucher_use (id bigint identity not null, amount double precision not null,
		confirmed_at datetime2, head_office_code varchar(50), received_at datetime2 not null,
		sales_number varchar(50) not null, store_code varchar(50) not null, store_name varchar(255), used_at datetime2,
		return_voucher_id bigint not null, primary key (id));
GO
IF OBJECT_ID(N'return_voucher_use', N'U') IS NOT NULL AND OBJECT_ID(N'uk_return_voucher_use_key', N'UQ') IS NULL
	alter table return_voucher_use add constraint uk_return_voucher_use_key unique (return_voucher_id, store_code, sales_number);
GO
IF OBJECT_ID(N'return_voucher_use', N'U') IS NOT NULL AND OBJECT_ID(N'fk_return_voucher_use_voucher', N'F') IS NULL
	alter table return_voucher_use add constraint fk_return_voucher_use_voucher foreign key (return_voucher_id) references return_voucher;
GO
IF OBJECT_ID(N'ho_voucher_use', N'U') IS NOT NULL AND COL_LENGTH(N'ho_voucher_use', N'released_by') IS NULL
	alter table ho_voucher_use add released_by varchar(100);
GO
IF OBJECT_ID(N'return_voucher_use', N'U') IS NOT NULL
	PRINT N'3.7.0 voucher-uses: return_voucher_use is there.';
ELSE IF COL_LENGTH(N'ho_voucher_use', N'released_by') IS NOT NULL
	PRINT N'3.7.0 voucher-uses: ho_voucher_use.released_by is there.';
ELSE
	PRINT N'3.7.0 voucher-uses: nothing to add here.';
GO
-- <<< section voucher-uses

-- >>> section payment-reference
-- Exchange step 3, after the screen test: ix_payment_reference on payment (payment_reference). The detail of a return
-- lists where its voucher was used (PaymentRepository.findVoucherUses, the payments whose reference is the voucher's
-- number, the number sent as varchar): without the index each detail read the whole payment table. On every database
-- that has payment (a head office has the table, empty). In Hibernate's form (PaymentReferenceIndexTest): a start with
-- ddl-auto=update creates it itself, the script then adds nothing. No row written.
IF OBJECT_ID(N'payment', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_payment_reference' AND object_id = OBJECT_ID(N'payment'))
	create index ix_payment_reference on payment (payment_reference);
GO
IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_payment_reference' AND object_id = OBJECT_ID(N'payment'))
	PRINT N'3.7.0 payment-reference: ix_payment_reference is there.';
ELSE
	PRINT N'3.7.0 payment-reference: no payment table, nothing to do.';
GO
-- <<< section payment-reference

-- >>> section release-notes
-- What the application shows of 3.7.0 (French), written again at each run, from CHANGELOG.md at the close: the
-- sellers, the loyalty members, the exchange and the vouchers between stores, ZEN own stores, the improvements and fixes.
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.7.0';

INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.7.0', 'NEW', N'Vendeurs (option, activée sur demande) : la liste des vendeurs du magasin avec leur carte, un vendeur sur chaque ligne du ticket choisi en caisse, facultatif ou obligatoire (Configuration générale), repris sur les retours et dans les copies envoyées au siège ; le rapport par vendeur (ventes, retours de la période, net, export Excel) et le vendeur dans l''export Excel des tickets.'),
('3.7.0', 'NEW', N'Fidélité (siège) : import des adhérents depuis un fichier Excel, sur sa propre page « Import des adhérents » en quatre étapes (menu Clients & fidélité, bouton Importer de la page Membres Fidélité, carte « Adhérents fidélité » de la page Import de données ; avec le droit d''import) : modèle à télécharger, vérification du fichier sans rien enregistrer, lignes refusées et avertissements avec leur motif, rapport Excel, import confirmé puis envoi des adhérents à tous les magasins, historique des imports.'),
('3.7.0', 'IMPROVE', N'Fidélité : un numéro de carte complet, saisi ou scanné, trouve directement son adhérent (Entrée en caisse le sélectionne) ; la recherche en caisse affiche au plus 50 adhérents et le signale ; les noms en arabe sont enregistrés correctement ; recherche et historique plus rapides sur de grands fichiers d''adhérents.'),
('3.7.0', 'IMPROVE', N'Import de données : exécuter un import demande désormais le droit « Import données (exécuter) » (l''administrateur l''a ; un autre rôle se coche sur la page Rôles) ; le droit de lecture seul ouvre la page sans pouvoir importer. Au siège, le droit de la page suffit.'),
('3.7.0', 'NEW', N'Échange en magasin (option, Configuration générale « Autoriser l''échange ») : le client rend des articles et repart avec d''autres en une seule opération. L''avoir paie le nouveau ticket, le client paie la différence ; un avoir plus grand reste sur un bon, ou est abandonné après confirmation quand le bon n''est pas autorisé ; jamais de remboursement. Le nouveau ticket garde le client et l''adhérent fidélité du ticket rendu ; l''échange figure sur le ticket, les tickets X / Z, le Journal du jour, les listes de tickets et de retours, et au siège.'),
('3.7.0', 'IMPROVE', N'Retours : nouveau réglage « Autoriser le bon de retour » à côté du remboursement en espèces ; le bouton Retours de la caisse est caché quand aucun mode de retour n''est actif. Une durée de retour vide veut dire sans limite.'),
('3.7.0', 'NEW', N'Échanges entre magasins (siège, réglage par magasin « Participe aux échanges inter-magasins ») : un magasin qui participe échange un ticket vendu dans un autre magasin, retrouvé et vérifié au siège avec ce qui a déjà été rendu dans tous les magasins ; un ticket avec carte fidélité suit les règles du magasin vendeur (points repris une seule fois). Le magasin vendeur vérifie aussi au siège ses propres retours, pour qu''un article ne soit jamais rendu deux fois ; sans réponse du siège le retour se fait et une alerte le signale. Chaque refus est noté dans le Journal des événements.'),
('3.7.0', 'NEW', N'Bons d''achat entre magasins (siège, réglage par magasin « Accepte les bons des autres magasins ») : un magasin qui participe accepte les bons de retour des autres magasins, vérifiés et réservés au siège au moment du paiement ; la carte du paiement indique « Émis par X · reste Y » et chaque refus a sa phrase. Au siège, la page « Bons du réseau » (menu Ventes) liste les bons de chaque magasin, ce qu''il en reste et où ils ont été utilisés, et les réservations non confirmées, à libérer à la main (droit dédié). Le détail d''un retour en magasin montre où son bon a été utilisé ; le Journal du jour sépare les bons des autres magasins.'),
('3.7.0', 'IMPROVE', N'Bons de retour : après un paiement qui n''utilise qu''une partie d''un bon, la caisse imprime un bon « reste » (même numéro, montant restant en grand, montant initial et part utilisée), dans tous les magasins et aussi pour les bons du magasin lui-même.'),
('3.7.0', 'IMPROVE', N'Bons entre magasins : un magasin apprend les utilisations de ses bons dans les autres magasins dès son contact suivant avec le siège (quelques minutes) ; son solde est donc à jour quand il accepte son propre bon alors que le siège ne répond pas. Un bon utilisé au-delà de son montant est signalé : au siège, la page « Bons du réseau » montre le reste négatif, le statut « Dépassé » et le nombre de bons dépassés ; en magasin, une alerte dans le Journal des événements, et le détail du retour indique le dépassement et les utilisations non vérifiées par le siège. Le détail d''un retour s''ouvre plus vite.'),
('3.7.0', 'IMPROVE', N'Retours en magasin : la liste s''ouvre beaucoup plus vite, et ses filtres « Type » et « Statut du bon » fonctionnent (ils affichaient une erreur).'),
('3.7.0', 'NEW', N'ERP ZEN, magasins propres : le catalogue (avec les variantes taille / couleur et les prix de liquidation), le client du magasin, l''envoi des tickets, des factures avec leur PDF, des retours et des clôtures de session, le stock dans tous les emplacements et la réception des transferts, comme un magasin ParaFendri.'),
('3.7.0', 'IMPROVE', N'Stock dans tous les emplacements (ERP ZEN et ParaFendri) : seuls les magasins sont listés, plus les dépôts ; demande l''extension Business Central à jour.'),
('3.7.0', 'IMPROVE', N'Réception transfert : la désignation d''une ligne indique la taille et la couleur de l''article.'),
('3.7.0', 'IMPROVE', N'Journal des communications ERP : un import de codes-barres tient sur une seule ligne avec ses comptes (lus, enregistrés, ignorés), au lieu d''une ligne par code-barres ignoré.'),
('3.7.0', 'IMPROVE', N'Listes : une seule barre de défilement horizontale.'),
('3.7.0', 'FIX', N'Réception transfert : quand l''emplacement du magasin n''est pas encore choisi, un message le dit, au lieu de « l''ERP ne répond pas ».'),
('3.7.0', 'FIX', N'Catalogue ERP : un premier import fait avant tout article ne fait plus perdre leurs codes-barres aux articles importés ensuite.'),
('3.7.0', 'FIX', N'Catalogue ERP ZEN : les codes-barres de certains articles sont de nouveau lus (Business Central refusait la demande).'),
('3.7.0', 'FIX', N'Siège avec un grand fichier d''adhérents : la première mise à jour d''un magasin ne tombe plus en erreur.'),
('3.7.0', 'FIX', N'Promotion sur le panier : la remise et le total affichés en caisse sont ceux du ticket enregistré, au millime près.'),
('3.7.0', 'IMPROVE', N'Mise à jour d''un réseau : mettre à jour le siège avant ses magasins. Un siège plus ancien ne refuse pas un numéro de carte fidélité saisi déjà attribué par un autre magasin, et ignore les vendeurs des tickets envoyés par un magasin en 3.7.0.');
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.7.0';

PRINT N'3.7.0: APP_VERSION is 3.7.0.';
GO

SET NOEXEC OFF;
GO
