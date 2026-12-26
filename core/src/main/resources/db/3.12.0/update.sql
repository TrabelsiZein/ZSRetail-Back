-- ============================================================
-- Version 3.12.0 (closed 2026-12-26) — the discounts per item (item-discount, item-discount-stores); the new promotion offers
-- (promotion-progressive, promotion-per-piece, promotion-linked, return-with-gift-right); what a headoffice manages for its
-- stores (ho-payment-methods, ho-store-settings, sellers-from-headoffice); the promo codes of a held ticket (held-ticket-codes);
-- the speed (item-speed, catalogue-preparation); the sign-in (sign-in-key, admin-reset); the texts (headoffice-word,
-- zen-first-choice); release-notes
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

-- >>> section held-ticket-codes
-- The promo codes typed on a held ticket or a table's (SalesHeader.appliedCodes; HeldTicketCodesColumnTest): kept with it, applied
-- again when it is taken back. Empty on the tickets held before: they come back without a code, as until now.
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL AND COL_LENGTH(N'sales_header', N'applied_codes') IS NULL
	alter table sales_header add applied_codes nvarchar(1000);
GO
PRINT N'3.12.0 held-ticket-codes: a held ticket keeps its promo codes.';
GO
-- <<< section held-ticket-codes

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
-- A head office only: the changes of these discounts, who, when, and each code before and after (HoItemDiscountChange,
-- HoItemDiscountChangeLine; ItemDiscountHistoryTablesTest). A store database has no ho_store table and gets none of them.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_item_discount_change', N'U') IS NULL
	create table ho_item_discount_change (id bigint identity not null, active bit, created_at datetime2, created_by varchar(255),
		updated_at datetime2, updated_by varchar(255), cancels_id bigint, codes_cancelled int, codes_changed int not null,
		end_date date, file_name nvarchar(255), kind varchar(10) not null, lines_changed int not null, lines_new int not null, lines_read int not null,
		lines_refused int not null, lines_removed int not null, lines_repeated int not null, lines_unchanged int not null,
		mode varchar(10) not null, start_date date not null, stopped_not_in_file int not null, user_name nvarchar(100),
		primary key (id));
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_item_discount_change_line', N'U') IS NULL
	create table ho_item_discount_change_line (id bigint identity not null, cancelled_id bigint, change_id bigint not null,
		code nvarchar(255) not null, line_code nvarchar(255), new_end_date date, new_percentage numeric(10,8), new_start_date date, old_end_date date, old_percentage numeric(10,8),
		old_start_date date, planned_deleted int not null, primary key (id));
GO
IF OBJECT_ID(N'ho_item_discount_change_line', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'ix_ho_item_discount_change_line' AND object_id = OBJECT_ID(N'ho_item_discount_change_line'))
	create index ix_ho_item_discount_change_line on ho_item_discount_change_line (change_id, id);
GO
IF OBJECT_ID(N'ho_item_discount_change_line', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'ix_ho_item_discount_change_line_code' AND object_id = OBJECT_ID(N'ho_item_discount_change_line'))
	create index ix_ho_item_discount_change_line_code on ho_item_discount_change_line (code);
GO
-- The cancellation of a change: its marks, on tables created by an earlier run of this script too, and the rows of
-- item_discount as they were just before each change (HoItemDiscountChangeRow). A change written before has no such rows
-- (codes_cancelled empty): it stays in the history and cannot be cancelled.
IF OBJECT_ID(N'ho_item_discount_change', N'U') IS NOT NULL AND COL_LENGTH(N'ho_item_discount_change', N'codes_cancelled') IS NULL
	ALTER TABLE ho_item_discount_change ADD codes_cancelled int;
IF OBJECT_ID(N'ho_item_discount_change', N'U') IS NOT NULL AND COL_LENGTH(N'ho_item_discount_change', N'cancels_id') IS NULL
	ALTER TABLE ho_item_discount_change ADD cancels_id bigint;
IF OBJECT_ID(N'ho_item_discount_change_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_item_discount_change_line', N'line_code') IS NULL
	ALTER TABLE ho_item_discount_change_line ADD line_code nvarchar(255);
IF OBJECT_ID(N'ho_item_discount_change_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_item_discount_change_line', N'cancelled_id') IS NULL
	ALTER TABLE ho_item_discount_change_line ADD cancelled_id bigint;
GO
IF OBJECT_ID(N'ho_item_discount_change_line', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'ix_ho_item_discount_change_line_typed' AND object_id = OBJECT_ID(N'ho_item_discount_change_line'))
	create index ix_ho_item_discount_change_line_typed on ho_item_discount_change_line (line_code);
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_item_discount_change_row', N'U') IS NULL
	create table ho_item_discount_change_row (id bigint identity not null, active bit, change_id bigint not null,
		code nvarchar(255) not null, created_at datetime2, created_by varchar(255), end_date date, file_name nvarchar(255),
		origin nvarchar(20) not null, percentage numeric(10,8) not null, start_date date not null, updated_at datetime2,
		updated_by varchar(255), primary key (id));
GO
IF OBJECT_ID(N'ho_item_discount_change_row', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'ix_ho_item_discount_change_row' AND object_id = OBJECT_ID(N'ho_item_discount_change_row'))
	create index ix_ho_item_discount_change_row on ho_item_discount_change_row (change_id, code);
GO
PRINT N'3.12.0 item-discount: the table item_discount is there, and on a head office the history of its changes.';
GO
-- <<< section item-discount

-- >>> section ho-payment-methods
-- 3.12.0 (ZEN): the payment methods managed from the head office (docs/modules/payment-methods-head-office.md). A head office
-- only (guarded by ho_store); a store has nothing to add. Hibernate's form (HoPaymentMethodTablesTest). Can be run again.
-- The list sent to the stores: one row once a user validated it, none before.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_payment_method_list', N'U') IS NULL
	create table ho_payment_method_list (id bigint identity not null, changed_at datetime2 not null, validated_at datetime2 not null,
		validated_by nvarchar(255) not null, version varchar(16) not null, primary key (id));
GO
-- The history: who changed what and when.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_payment_method_change', N'U') IS NULL
	create table ho_payment_method_change (id bigint identity not null, action varchar(20) not null, changed_at datetime2 not null,
		changed_by nvarchar(255) not null, changes nvarchar(MAX), method_code nvarchar(255), method_name nvarchar(255),
		subject nvarchar(255), primary key (id));
GO
-- What each store's heartbeat tells of them: who decides, the version it applied, the version it refused and why.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'owner_payment_methods') IS NULL
	alter table ho_store add owner_payment_methods varchar(20);
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'payment_methods_version') IS NULL
	alter table ho_store add payment_methods_version varchar(16);
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'payment_methods_refused') IS NULL
	alter table ho_store add payment_methods_refused varchar(16);
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'payment_methods_refusal') IS NULL
	alter table ho_store add payment_methods_refusal nvarchar(1000);
GO
-- After the review: the codes of each store's fixed methods (cash, card, cheque...), told by its heartbeat, and the code each had
-- before the head office's list replaced it: the head office's page shows them.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'payment_method_codes') IS NULL
	alter table ho_store add payment_method_codes nvarchar(2000);
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL
	PRINT N'3.12.0 ho-payment-methods: the tables ho_payment_method_list and ho_payment_method_change and the five columns of ho_store are there.';
ELSE
	PRINT N'3.12.0 ho-payment-methods: nothing to add on a store.';
GO
-- <<< section ho-payment-methods

-- >>> section item-discount-stores
-- 3.12.0 (ZEN): what each store's heartbeat tells of the discounts per item: the last change it has, and since when (the Stores
-- page). A head office only (guarded by ho_store). Hibernate's form (ItemDiscountHistoryTablesTest). Can be run again.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'item_discounts_version') IS NULL
	alter table ho_store add item_discounts_version bigint;
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'item_discounts_received_at') IS NULL
	alter table ho_store add item_discounts_received_at datetime2;
GO
-- <<< section item-discount-stores

-- >>> section item-speed
-- 3.12.0: three indexes for a large catalogue, on a store and on a head office: the till's search in the order of its answer
-- (PosItemSearchRepository); the levels of its grid that hold an item (ItemRepository.findPosGridLevels) and the filters of the
-- items list; the lines of that list (ItemCatalogueQuery), beside ix_item_nav_item_no of Hibernate's. No column a sale changes.
-- The table item is locked while each is created: under one second with 172,641 items (9, 8 and 17 MB). In this script
-- only, not on the entity (ItemPosIndexesTest). Can be run again.
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_item_pos_name' AND object_id = OBJECT_ID(N'item'))
	CREATE INDEX ix_item_pos_name ON item (name) INCLUDE (item_code, active, show_in_pos, unit_price, item_sub_family_id);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_item_pos_place' AND object_id = OBJECT_ID(N'item'))
	CREATE INDEX ix_item_pos_place ON item (item_sub_family_id, section_code, item_family_id)
		INCLUDE (category_code, division_code, active, show_in_pos, unit_price);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_item_lines' AND object_id = OBJECT_ID(N'item'))
	CREATE INDEX ix_item_lines ON item (nav_item_no) INCLUDE (item_code, name, barcode, active, unit_price, defaultvat,
		item_family_id, item_sub_family_id, category_code, section_code, division_code);
GO
-- <<< section item-speed

-- >>> section catalogue-preparation
-- 3.12.0: the catalogue of a new store, or of a store whose point de stock changes, prepared in the background
-- (docs/modules/head-office.md, "A store's catalogue prepared in the background"): one row per store being prepared, deleted at
-- the end. A head office only (guarded by ho_store). Hibernate's form (HoCataloguePreparationTableTest). Can be run again.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_catalogue_preparation', N'U') IS NULL
	create table ho_catalogue_preparation (id bigint identity not null, active bit, created_at datetime2, created_by varchar(255),
		updated_at datetime2, updated_by varchar(255), done_items bigint not null, failure varchar(500), last_item_id bigint not null,
		point_ids varchar(1000) not null, store_id bigint not null, total_items bigint not null, primary key (id));
GO
IF OBJECT_ID(N'ho_catalogue_preparation', N'U') IS NOT NULL AND OBJECT_ID(N'uk_ho_catalogue_preparation', N'UQ') IS NULL
	alter table ho_catalogue_preparation add constraint uk_ho_catalogue_preparation unique (store_id);
GO
-- <<< section catalogue-preparation

-- >>> section ho-store-settings
-- 3.12.0 (ZEN): the settings a head office sends to its stores (docs/modules/store-settings.md). A head office only (guarded by
-- ho_store); a store has nothing to add. Hibernate's form (HoStoreSettingTablesTest). Can be run again.
-- The value of each setting set for the stores: no row at the beginning, nothing is sent.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_store_setting', N'U') IS NULL
	create table ho_store_setting (id bigint identity not null, changed_at datetime2 not null, changed_by nvarchar(255) not null,
		code varchar(64) not null, revision bigint not null, setting_value nvarchar(255) not null, primary key (id));
GO
IF OBJECT_ID(N'ho_store_setting', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'UK_52hpw6u9thk14jpf08j95p6hm' AND object_id = OBJECT_ID(N'ho_store_setting'))
	alter table ho_store_setting add constraint UK_52hpw6u9thk14jpf08j95p6hm unique (code);
GO
-- What each store last told of its settings: one row per store.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_store_setting_report', N'U') IS NULL
	create table ho_store_setting_report (store_id bigint not null, mark varchar(16) not null, report nvarchar(MAX) not null,
		reported_at datetime2 not null, primary key (store_id));
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL
	PRINT N'3.12.0 ho-store-settings: the tables ho_store_setting and ho_store_setting_report are there.';
ELSE
	PRINT N'3.12.0 ho-store-settings: nothing to add on a store.';
GO
-- <<< section ho-store-settings

-- >>> section sellers-from-headoffice
-- 3.12.0 (ZEN): the sellers of the stores managed from the head office (docs/modules/sellers.md, "Sellers from the headoffice").
-- A head office (guarded by ho_store): its sellers, their stores, the validation, what each store last told. A store (guarded by its
-- table seller): one column. Hibernate's form (HoSellerTablesTest, SellerTableTest). Can be run again.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_seller', N'U') IS NULL
	create table ho_seller (id bigint identity not null, active bit, created_at datetime2, created_by varchar(255), updated_at datetime2,
		updated_by varchar(255), card_number nvarchar(30) not null, code nvarchar(20) not null, name nvarchar(100) not null,
		seller_key varchar(36) not null, primary key (id));
GO
IF OBJECT_ID(N'ho_seller', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'UK_2lx2mef0aq6x7b6is30grolwi' AND object_id = OBJECT_ID(N'ho_seller'))
	alter table ho_seller add constraint UK_2lx2mef0aq6x7b6is30grolwi unique (card_number);
GO
IF OBJECT_ID(N'ho_seller', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'UK_ocl2ufl6cqxuhwfthmak87s7y' AND object_id = OBJECT_ID(N'ho_seller'))
	alter table ho_seller add constraint UK_ocl2ufl6cqxuhwfthmak87s7y unique (code);
GO
IF OBJECT_ID(N'ho_seller', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'UK_misxjkfr8ixql7mwwrkn8tmuj' AND object_id = OBJECT_ID(N'ho_seller'))
	alter table ho_seller add constraint UK_misxjkfr8ixql7mwwrkn8tmuj unique (seller_key);
GO
-- The stores of a seller: no row, every store.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_seller_store', N'U') IS NULL
	create table ho_seller_store (id bigint identity not null, seller_id bigint not null, store_id bigint not null, primary key (id));
GO
IF OBJECT_ID(N'ho_seller_store', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'uk_ho_seller_store' AND object_id = OBJECT_ID(N'ho_seller_store'))
	alter table ho_seller_store add constraint uk_ho_seller_store unique (seller_id, store_id);
GO
-- The validation: one row once a user validated the list, none before (nothing is sent).
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_seller_list', N'U') IS NULL
	create table ho_seller_list (id bigint identity not null, validated_at datetime2 not null, validated_by nvarchar(255) not null,
		primary key (id));
GO
-- The history: who changed what and when.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_seller_change', N'U') IS NULL
	create table ho_seller_change (id bigint identity not null, action varchar(20) not null, changed_at datetime2 not null,
		changed_by nvarchar(255) not null, changes nvarchar(MAX), seller_code nvarchar(20), seller_name nvarchar(100),
		primary key (id));
GO
-- What each store that follows last told of its sellers: one row per store.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_seller_report', N'U') IS NULL
	create table ho_seller_report (store_id bigint not null, mark varchar(16) not null, report nvarchar(MAX) not null,
		reported_at datetime2 not null, primary key (store_id));
GO
-- Who decides the sellers of a store, from its heartbeat.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'owner_sellers') IS NULL
	alter table ho_store add owner_sellers varchar(20);
GO
-- On a store: which seller of the head office a seller is; empty, the store's own.
IF OBJECT_ID(N'seller', N'U') IS NOT NULL AND COL_LENGTH(N'seller', N'head_office_key') IS NULL
	alter table seller add head_office_key varchar(36);
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL
	PRINT N'3.12.0 sellers-from-headoffice: the five tables ho_seller, ho_seller_store, ho_seller_list, ho_seller_change and ho_seller_report and the column ho_store.owner_sellers are there.';
ELSE IF COL_LENGTH(N'seller', N'head_office_key') IS NOT NULL
	PRINT N'3.12.0 sellers-from-headoffice: the column seller.head_office_key is there.';
ELSE
	PRINT N'3.12.0 sellers-from-headoffice: nothing to add here.';
GO
-- <<< section sellers-from-headoffice

-- >>> section sign-in-key
-- 3.12.0: the key this installation signs its sign-ins with (docs/modules/sign-in.md; SignInKeyRow, SignInKeyTest), on a store and
-- on a head office. The table only: the application makes the key itself at its first start and never shows it. Nothing to do by
-- hand, never copy a row from another database. Can be run again: a key already made stays.
IF OBJECT_ID(N'sign_in_key', N'U') IS NULL
	create table sign_in_key (id bigint not null, made_at datetime2 not null, made_for varchar(64) not null,
		secret varchar(64) not null, primary key (id));
GO
PRINT N'3.12.0 sign-in-key: the table is there; the application makes its key at its first start.';
GO
-- <<< section sign-in-key

-- >>> section admin-reset
-- 3.12.0: the values of signin.reset-admin already used (docs/modules/sign-in.md; AdminResetRow), on a store and on a head office: each
-- one works once. The table only, the application writes it. Can be run again.
IF OBJECT_ID(N'admin_reset', N'U') IS NULL
	create table admin_reset (reset_value varchar(64) not null, done_at datetime2 not null, primary key (reset_value));
GO
PRINT N'3.12.0 admin-reset: the table is there.';
GO
-- <<< section admin-reset

-- >>> section headoffice-word
-- 3.12.0: the French texts say "headoffice". The one text the program had saved in a table: who saved a ticket template received
-- from the head office (TicketTemplateService.HEAD_OFFICE_BY, shown on the page "Modeles de tickets"). NCHAR(232) is the e with
-- its accent, whatever the code page the script is read with. Can be run again: the old word is no longer found.
IF OBJECT_ID(N'ticket_template', N'U') IS NOT NULL
BEGIN
	UPDATE ticket_template SET created_by = 'headoffice' WHERE created_by = N'si' + NCHAR(232) + N'ge';
	UPDATE ticket_template SET updated_by = 'headoffice' WHERE updated_by = N'si' + NCHAR(232) + N'ge';
END
GO
IF OBJECT_ID(N'ticket_template_saved', N'U') IS NOT NULL
	UPDATE ticket_template_saved SET template_updated_by = 'headoffice' WHERE template_updated_by = N'si' + NCHAR(232) + N'ge';
GO
-- <<< section headoffice-word

-- >>> section promotion-progressive
-- 3.12.0, topic 3: the progressive promotion (docs/modules/promotion.md, "The progressive promotion"): its steps, one text
-- ("2:10;3:30;4:40": the percentage of each piece from the 2nd one), and what the pieces past the last step get (NEW_CYCLE,
-- KEEP_LAST). A store and a head office: null, every promotion of before, has none. In Hibernate's form
-- (PromotionStepsRuleTest): nullable, no default, no data. Can be run again.
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND COL_LENGTH(N'promotion', N'progressive_steps') IS NULL
	alter table promotion add progressive_steps varchar(255);
GO
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND COL_LENGTH(N'promotion', N'progressive_after_last') IS NULL
	alter table promotion add progressive_after_last varchar(20);
GO
-- <<< section promotion-progressive

-- >>> section promotion-per-piece
-- 3.12.0, topic 4c: a fixed amount taken on each piece of the line (docs/modules/promotion.md, "A fixed amount per piece").
-- A store and a head office: null, every promotion of before, is once for the line. In Hibernate's form
-- (PromotionPerPieceRuleTest): nullable, no default, no data. Can be run again.
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND COL_LENGTH(N'promotion', N'discount_per_piece') IS NULL
	alter table promotion add discount_per_piece bit;
GO
-- <<< section promotion-per-piece

-- >>> section promotion-linked
-- 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"), a store and a head office: the parts of a promotion
-- of scope LINKED (the articles to buy, the articles the gift is taken from), one row for each level and code, and the gift's
-- label. No promotion of before is written. In Hibernate's form (PromotionLinkedRuleTest). Can be run again.
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND OBJECT_ID(N'promotion_part', N'U') IS NULL
	create table promotion_part (promotion_id bigint not null, code varchar(255) not null,
		target_level varchar(30) not null, part varchar(10) not null, primary key (promotion_id, code, target_level, part));
GO
IF OBJECT_ID(N'promotion_part', N'U') IS NOT NULL AND OBJECT_ID(N'fk_promotion_part_promotion', N'F') IS NULL
	alter table promotion_part add constraint fk_promotion_part_promotion foreign key (promotion_id) references promotion;
GO
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND COL_LENGTH(N'promotion', N'gift_label') IS NULL
	alter table promotion add gift_label varchar(100);
GO
-- <<< section promotion-linked

-- >>> section return-with-gift-right
-- 3.12.0, the linked offers (docs/modules/badge-permissions.md): the till right "Retourner un article sans le cadeau de son
-- offre" (till:return-with-gift), given to the roles ADMIN and RESPONSIBLE of a store (its table cashier_change), once: when
-- the right is created. Never POS_USER: a cashier asks the responsible's badge. A right taken away on the Roles page stays
-- away: nothing is given when a role holds it, nor when this section already ran, which the database keeps in its extended
-- property zsretail.return-with-gift-right (both roles may have lost it). A new store database gets the right from the
-- application (ZZDataInitializer), which never gives it back at a start.
IF OBJECT_ID(N'cashier_change', N'U') IS NULL
	PRINT N'3.12.0 return-with-gift-right: not a store database, no right given.';
ELSE IF EXISTS (SELECT 1 FROM sys.extended_properties WHERE class = 0 AND name = N'zsretail.return-with-gift-right')
		OR EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key = N'till:return-with-gift')
	PRINT N'3.12.0 return-with-gift-right: created before, nothing given (the Roles page keeps its choices).';
ELSE
BEGIN
	INSERT INTO app_role_permission (role_id, permission_key)
	SELECT r.id, N'till:return-with-gift' FROM app_role r WHERE r.name IN (N'ADMIN', N'RESPONSIBLE');
	PRINT N'3.12.0 return-with-gift-right: ' + CAST(@@ROWCOUNT AS nvarchar(10)) + N' role(s).';
END
GO
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL
		AND NOT EXISTS (SELECT 1 FROM sys.extended_properties WHERE class = 0 AND name = N'zsretail.return-with-gift-right')
	EXEC sys.sp_addextendedproperty @name = N'zsretail.return-with-gift-right', @value = N'3.12.0';
GO
-- <<< section return-with-gift-right

-- >>> section zen-first-choice
-- 3.12.0 (ZEN): the first choice is no longer written in a variant's description ("Taille STD / Gris / Premier choix" becomes
-- "Taille STD / Gris"), as the connector now builds it (ZenMapper.variantDescription, the same two pairs; docs/modules/erp-sync.md).
-- A store and a head office, each with this script: the texts end the same, and the next import finds no item changed.
-- The first choice is a code AND its description, whatever the case and the spaces: 001 "Premier choix" (own stores), 01 "1er
-- Choix" (franchise). Any other pair stays written. Written only where the description is, letter for letter, the one the
-- connector built: size / colour / choice, the blank ones left out. Nothing for a customer without variants (nav_item_no), nor for
-- a variant without a choice. choice_code, choice_description and updated_at are not touched: the item card keeps its column and
-- its filter. A variant with a first choice only, no size and no colour: empty, its name alone is shown. Can be run again.
IF OBJECT_ID(N'item', N'U') IS NOT NULL
BEGIN
	UPDATE i SET variant_description = NULLIF(STUFF(p.size_part + p.color_part, 1, 3, ''), '')
	FROM item i
	CROSS APPLY (SELECT ISNULL(' / ' + NULLIF(LTRIM(RTRIM(i.size_description)), ''), '') AS size_part,
		ISNULL(' / ' + NULLIF(LTRIM(RTRIM(i.color_description)), ''), '') AS color_part,
		' / ' + LTRIM(RTRIM(i.choice_description)) AS choice_part,
		UPPER(REPLACE(i.choice_code, ' ', '')) COLLATE Latin1_General_BIN2 AS code,
		UPPER(REPLACE(i.choice_description, ' ', '')) COLLATE Latin1_General_BIN2 AS label) p
	WHERE i.nav_item_no IS NOT NULL
		AND ((p.code = '001' AND p.label = 'PREMIERCHOIX') OR (p.code = '01' AND p.label = '1ERCHOIX'))
		AND i.variant_description COLLATE Latin1_General_BIN2 = STUFF(p.size_part + p.color_part + p.choice_part, 1, 3, '');
	PRINT N'3.12.0 zen-first-choice: ' + CAST(@@ROWCOUNT AS nvarchar(10)) + N' variant description(s) without the first choice.';
END
GO
-- <<< section zen-first-choice

-- >>> section release-notes
-- What the application shows of 3.12.0 (French), written again at each run, from CHANGELOG.md at the close.
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.12.0';
INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.12.0', 'NEW', N'Promotions : de nouvelles offres. Elles n''apparaissent que si elles sont activées pour votre installation. Remise progressive par pièce : 2e pièce à -10 %, 3e à -30 %, 4e à -40 %. Montant par pièce : 5 TND de moins sur chaque pièce. Avantage sur un groupe d''articles : pour 2 pièces achetées, une ceinture à -50 % ; pour une chemise et un pantalon, une ceinture offerte ; pour un ticket qui atteint 200 TND, un article offert.'),
('3.12.0', 'NEW', N'Remises par article, fonction masquée par défaut : le headoffice importe un fichier Excel avec une remise en pourcentage ou un nouveau prix par article, à partir d''une date, avec ou sans date de fin. L''aperçu montre le résultat avant de confirmer, l''historique garde chaque changement et un changement peut être annulé. Les magasins reçoivent les remises tout seuls et les voient dans la liste et la fiche des articles.'),
('3.12.0', 'IMPROVE', N'Promotions, le meilleur prix pour le client : entre deux promotions de même niveau et de même priorité, la caisse applique celle qui coûte le moins cher au client. Exemple : pour un ticket de 200 TND, entre 10 % et 30 TND de remise, le client paie 170 TND (180 avant). La priorité passe toujours en premier. L''ordre des articles scannés ne change plus le total.'),
('3.12.0', 'IMPROVE', N'Promotions, le même article sur plusieurs lignes du ticket : ses pièces sont maintenant comptées ensemble pour « N achetés, M offerts » et « à partir de N pièces ». Le client paie le plus souvent moins cher. Il peut payer plus dans un cas : quand les lignes atteignent ensemble une promotion qui passe avant celle que chacune avait.'),
('3.12.0', 'IMPROVE', N'Promotions, avantage sur un autre article : les autres pièces de la même ligne gardent leur propre remise. Le prix d''un membre fidélité ou d''une convention remplace une offre « N achetés, M offerts » quand le client paie alors moins cher.'),
('3.12.0', 'IMPROVE', N'Remise ou promotion en pourcentage sur le ticket : le timbre fiscal n''est plus compté dans la remise, ni dans le montant minimum. Exemple : 100 TND d''articles, 1 TND de timbre et 10 % de remise donnent 91,000 TND (90,900 avant).'),
('3.12.0', 'NEW', N'Modes de paiement gérés par le headoffice, fonction masquée par défaut : le headoffice prépare la liste des modes de paiement et l''envoie aux magasins qui le suivent. Rien ne part avant « Valider la liste ». Un mode absent de la liste est désactivé au magasin, jamais supprimé. Le magasin prend les codes du headoffice. Ce sont ces codes qu''il envoie à l''ERP à chaque clôture. Comparez donc les codes espèces, carte et chèque de chaque magasin avec la liste du headoffice avant de le brancher.'),
('3.12.0', 'NEW', N'Réglages des magasins depuis le headoffice, fonction masquée par défaut : le headoffice peut changer un réglage de la Configuration générale pour tous les magasins en une fois. Un magasin peut encore changer ses réglages : la dernière modification compte. Le headoffice voit les magasins qui ont une autre valeur et peut renvoyer la sienne.'),
('3.12.0', 'NEW', N'Vendeurs gérés par le headoffice, fonction masquée par défaut : le headoffice crée les vendeurs, choisit leurs magasins et imprime leur carte. Rien ne part avant « Valider la liste ». Un vendeur du magasin qui a le même code et le même nom est repris avec son historique ; son ancienne carte ne marche plus : imprimez les nouvelles cartes avant de valider.'),
('3.12.0', 'IMPROVE', N'Connexion : après la mise à jour, chacun se connecte à nouveau une fois. Ensuite, une connexion reste ouverte tant que l''on travaille ; après 10 heures sans activité, l''application demande de se connecter à nouveau et le ticket en cours est gardé pour le même utilisateur. Un utilisateur désactivé, ou dont le mot de passe vient d''être changé, est refusé à son action suivante.'),
('3.12.0', 'IMPROVE', N'Mots de passe : les utilisateurs « admin » et « responsible » qui ont encore le mot de passe donné à l''installation choisissent le leur à leur prochaine connexion. La page Utilisateurs signale tout utilisateur qui l''a encore.'),
('3.12.0', 'IMPROVE', N'Sécurité : la Configuration générale, le client par défaut et l''emplacement par défaut ne peuvent être changés que par un utilisateur qui en a le droit.'),
('3.12.0', 'IMPROVE', N'Caisse : une page de caisse trop ancienne ne peut plus enregistrer de ticket. Elle demande de recharger la page (F5) ; les tickets en attente sont gardés.'),
('3.12.0', 'IMPROVE', N'Rapidité avec un grand catalogue : la recherche à la caisse et la liste des articles répondent plus vite. Un nouveau magasin est créé tout de suite, son catalogue se prépare ensuite et l''avancement est affiché.'),
('3.12.0', 'IMPROVE', N'Articles à variantes : le premier choix n''est plus écrit dans la description de la variante (« Taille STD / Gris » au lieu de « Taille STD / Gris / Premier choix »), à la caisse, sur les tickets et dans les listes. Un autre choix reste écrit. La colonne et le filtre « Choix » de la fiche article ne changent pas.'),
('3.12.0', 'FIX', N'Fermeture de session : le crédit d''un échange n''est plus attendu dans le comptage. Il donnait un faux écart. Il reste affiché pour information, et les sessions déjà fermées montrent le bon écart.'),
('3.12.0', 'FIX', N'Page de paiement : le paiement attend toujours le dernier calcul du ticket. Si le calcul échoue, le bouton « Recalculer » le demande à nouveau. Une remise en pourcentage sur le ticket suit le total quand il change.'),
('3.12.0', 'FIX', N'Tickets en attente et tables : les codes promo saisis sont gardés avec le ticket et appliqués à nouveau à sa reprise.'),
('3.12.0', 'FIX', N'Retour d''un ticket qui avait une remise sur le ticket : le montant rendu est exactement celui payé pour les articles, sans une part du timbre fiscal.'),
('3.12.0', 'FIX', N'Timbre fiscal changé pendant qu''un ticket est ouvert à la caisse : le ticket garde le timbre affiché au client, le nouveau compte à partir du ticket suivant.'),
('3.12.0', 'FIX', N'Rapport des promotions : les pièces offertes sont comptées et le chiffre d''affaires ne contient plus le timbre fiscal. Le fichier Excel donne le nom de l''offre, comme à l''écran.');
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.12.0';

PRINT N'3.12.0: APP_VERSION is 3.12.0.';
GO

SET NOEXEC OFF;
GO
