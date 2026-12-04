-- ============================================================
-- Version 3.6.0 - Loyalty rule D: a minimum balance for a member's first conversion of points
-- ============================================================
-- Run on every store and every head office, before or after db/3.6.0/update.sql, before or after the 3.6.0 WAR's first
-- start (it needs APP_VERSION 3.5.0 or 3.6.0 and does not change it): sqlcmd ... -I -f 65001 -i loyalty-first-conversion.sql
-- See docs/modules/loyalty.md, "Minimum balance for the first conversion (3.6.0, rule D)".
--
-- Schema, a store and a head office alike (both have the loyalty tables), in Hibernate's form (a start with
-- ddl-auto=update before this script adds the same columns, and this script then only fills the dates):
--   - loyalty_program.first_conversion_min_balance int, nullable: null (every programme of before) or 0 = off;
--   - loyalty_member.first_conversion_at datetime2, nullable: when the member first converted points; null = never.
--
-- Data: the members who already converted points get the date of their first REDEEMED row (at a head office, the
-- REDEEMED movements its stores sent are rows of loyalty_transaction too). Only members still without a date: a second
-- run changes nothing, and never touches a date the application wrote. Nothing is ever cleared.
--
-- Without this script the application stays correct (LoyaltyService reads the REDEEMED rows of a member without a date
-- before refusing), but the members' pages and the till would show "never converted" for them, and a store whose
-- loyalty the head office owns would not learn about conversions made at another store before 3.6.0 until the member
-- is selected at its till (GET /loyalty/member/{id}/fresh) or changes at the head office.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
GO

-- 3.5.0 (or 3.6.0) first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.5.0', '3.6.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.6.0 loyalty-first-conversion: APP_VERSION is %s; bring the database to 3.5.0 first (db/3.5.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'first_conversion_min_balance') IS NULL
	alter table loyalty_program add first_conversion_min_balance int;
IF OBJECT_ID(N'loyalty_member', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_member', N'first_conversion_at') IS NULL
	alter table loyalty_member add first_conversion_at datetime2;
GO

-- The members who converted before 3.6.0: the date of their first REDEEMED row. EXEC: compiled only when run, once the
-- column exists.
IF OBJECT_ID(N'loyalty_member', N'U') IS NOT NULL AND OBJECT_ID(N'loyalty_transaction', N'U') IS NOT NULL
	AND COL_LENGTH(N'loyalty_member', N'first_conversion_at') IS NOT NULL
BEGIN
	EXEC(N'UPDATE m SET m.first_conversion_at = r.first_at
		FROM loyalty_member m
		JOIN (SELECT loyalty_member_id, MIN(created_at) AS first_at FROM loyalty_transaction
			WHERE type = ''REDEEMED'' AND points > 0 AND created_at IS NOT NULL GROUP BY loyalty_member_id) r
			ON r.loyalty_member_id = m.id
		WHERE m.first_conversion_at IS NULL');
	PRINT CONCAT(N'loyalty-first-conversion: ', @@ROWCOUNT, N' member(s) given the date of their first conversion.');
END
GO

SET NOEXEC OFF;
GO
