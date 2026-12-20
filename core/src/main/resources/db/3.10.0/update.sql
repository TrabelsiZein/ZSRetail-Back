-- ============================================================
-- Version 3.10.0 (in progress) — the fixed key of each loyalty level (loyalty-level-key), the promotions
-- for loyalty members (promotion-members), the stores that receive them (ho-loyalty-enabled), the promotions on
-- several targets (promotion-targets), their soldé condition (promotion-clearance), the address of a store
-- (ho-store-address), the suspension of the use of loyalty points (loyalty-suspension), release-notes
-- ============================================================
-- Deployment order (a database at 3.9.1; CHANGELOG.md, 3.10.0, "Before deployment"):
--   1) Bring the database to 3.9.1 first (db/3.9.1/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.9.1 or 3.10.0.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.10.0 passes the
-- check and gets what it lacks. APP_VERSION is set to 3.10.0 at the end. One script for the whole version: a step that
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

-- 3.9.1 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.9.1', '3.10.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.10.0: APP_VERSION is %s; bring the database to 3.9.1 first (db/3.9.1/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section loyalty-level-key
-- The fixed key of each level of a loyalty programme (docs/modules/loyalty.md, "The level's fixed key"), a store and a
-- head office. In Hibernate's form (LoyaltyLevelKeyScriptTest): nullable, no default.
IF OBJECT_ID(N'loyalty_program_level', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program_level', N'level_key') IS NULL
	alter table loyalty_program_level add level_key varchar(36);
GO
-- The levels that have none yet, computed from the programme's code, the name and the starting points: the head office
-- and its stores hold the same programme, so each script gives the same key. A key already there never changes.
IF OBJECT_ID(N'loyalty_program_level', N'U') IS NOT NULL
BEGIN
	UPDATE l SET level_key = LOWER(CONVERT(varchar(36), CONVERT(uniqueidentifier, CONVERT(binary(16),
		HASHBYTES('SHA2_256', CONCAT(p.program_code, N'|', l.name, N'|', l.min_points))))))
	FROM loyalty_program_level l JOIN loyalty_program p ON p.id = l.loyalty_program_id
	WHERE l.level_key IS NULL;
	PRINT N'3.10.0 loyalty-level-key: ' + CAST(@@ROWCOUNT AS nvarchar(10)) + N' level(s) given their key.';
END
ELSE
	PRINT N'3.10.0 loyalty-level-key: no loyalty_program_level table, nothing to add.';
GO
-- <<< section loyalty-level-key

-- >>> section promotion-members
-- A promotion for loyalty members (docs/modules/promotion.md, "For loyalty members"), a store and a head office: null,
-- every promotion of before, is for everybody. In Hibernate's form (PromotionConventionColumnTest): nullable, no default.
IF COL_LENGTH(N'promotion', N'member_only') IS NULL
	alter table promotion add member_only bit;
GO
IF COL_LENGTH(N'promotion', N'member_level_keys') IS NULL
	alter table promotion add member_level_keys varchar(1000);
GO
-- <<< section promotion-members

-- >>> section promotion-targets
-- A promotion on several targets of the same level (docs/modules/promotion.md, "Several targets of the same level"), a
-- store and a head office: one row for each target, its level and its code. A promotion on one target has no row here: it
-- keeps its own column, and no promotion of before is written. In Hibernate's form (PromotionTargetsScriptTest).
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND OBJECT_ID(N'promotion_target', N'U') IS NULL
	create table promotion_target (promotion_id bigint not null, code varchar(255) not null,
		target_level varchar(30) not null, primary key (promotion_id, code, target_level));
GO
IF OBJECT_ID(N'promotion_target', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'idx_promotion_target_code' AND object_id = OBJECT_ID(N'promotion_target'))
	create index idx_promotion_target_code on promotion_target (target_level, code);
GO
IF OBJECT_ID(N'promotion_target', N'U') IS NOT NULL AND OBJECT_ID(N'fk_promotion_target_promotion', N'F') IS NULL
	alter table promotion_target add constraint fk_promotion_target_promotion foreign key (promotion_id) references promotion;
GO
-- <<< section promotion-targets

-- >>> section promotion-clearance
-- The soldé condition of a promotion (docs/modules/promotion.md, "Soldé condition"), a store and a head office: null, every
-- promotion of before, is for all the articles. In Hibernate's form (PromotionTargetsScriptTest): nullable, no default.
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND COL_LENGTH(N'promotion', N'clearance_condition') IS NULL
	alter table promotion add clearance_condition varchar(20);
GO
-- <<< section promotion-clearance

-- >>> section ho-loyalty-enabled
-- Whether a store's loyalty is switched on, reported by its heartbeat (docs/modules/head-office.md, "What each store
-- owns"): a head office sends the promotions for loyalty members only to the stores where it is. In Hibernate's form:
-- nullable, no default; null until a store of 3.10.0 says it. A store keeps the table empty, or has none.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'loyalty_enabled') IS NULL
	alter table ho_store add loyalty_enabled bit;
GO
-- <<< section ho-loyalty-enabled

-- >>> section ho-store-address
-- "Adresse du magasin" (docs/modules/head-office.md, "Open a store"): the address the head office's users open in their
-- browser to reach the store, typed on the Stores page. In Hibernate's form: nullable, no default; null: no button.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'web_address') IS NULL
	alter table ho_store add web_address varchar(255);
GO
-- <<< section ho-store-address

-- >>> section loyalty-suspension
-- The days when loyalty points cannot be used, both included (docs/modules/loyalty.md, "Suspension of the use of points"),
-- a store and a head office: null, every programme of before, is no suspension. In Hibernate's form
-- (LoyaltySuspensionScriptTest): nullable, no default, no data.
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'redemption_suspended_from') IS NULL
	alter table loyalty_program add redemption_suspended_from date;
GO
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'redemption_suspended_to') IS NULL
	alter table loyalty_program add redemption_suspended_to date;
GO
-- <<< section loyalty-suspension

-- >>> section release-notes
-- What the application shows of 3.10.0 (French), written again at each run. Empty until a step tells the users
-- something: each step adds its lines here (an INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
-- ('3.10.0', 'NEW' | 'IMPROVE' | 'FIX', N'...') after the DELETE); the whole note is read again when the version is closed.
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.10.0';
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.10.0';

PRINT N'3.10.0: APP_VERSION is 3.10.0.';
GO

SET NOEXEC OFF;
GO
