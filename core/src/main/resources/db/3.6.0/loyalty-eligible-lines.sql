-- ============================================================
-- Version 3.6.0 - Loyalty rules A and B: lines with a promotion or a discount, items at clearance price
-- ============================================================
-- Run on every store and every head office, before or after db/3.6.0/update.sql, before or after the 3.6.0 WAR's first
-- start (it needs APP_VERSION 3.5.0 or 3.6.0 and does not change it): sqlcmd ... -I -f 65001 -i loyalty-eligible-lines.sql
-- See docs/modules/loyalty.md, "Lines that earn points (3.6.0, rules A and B)".
--
-- Schema, in Hibernate's form (a start with ddl-auto=update before this script adds the same columns):
--   - loyalty_program.promotion_lines_earn_points bit, nullable: lines with a promotion or a discount earn points (rule A);
--     null is yes.
--   - loyalty_program.clearance_lines_earn_points bit, nullable: items at clearance price earn points (rule B); null is
--     yes.
--   - sales_line.loyalty_eligible bit, nullable: 0 when the line earned no points at the sale; null when it earned (every
--     line of before).
--
-- No data: null keeps the behaviour of before everywhere (every programme earns on every line, every ticket's returns
-- use the formula of before). A second run changes nothing.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
GO

-- 3.5.0 (or 3.6.0) first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.5.0', '3.6.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.6.0 loyalty-eligible-lines: APP_VERSION is %s; bring the database to 3.5.0 first (db/3.5.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'promotion_lines_earn_points') IS NULL
	alter table loyalty_program add promotion_lines_earn_points bit;
GO

IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'clearance_lines_earn_points') IS NULL
	alter table loyalty_program add clearance_lines_earn_points bit;
GO

IF OBJECT_ID(N'sales_line', N'U') IS NOT NULL AND COL_LENGTH(N'sales_line', N'loyalty_eligible') IS NULL
	alter table sales_line add loyalty_eligible bit;
GO

PRINT N'loyalty-eligible-lines: columns present (loyalty_program.promotion_lines_earn_points, clearance_lines_earn_points; sales_line.loyalty_eligible).';
GO

SET NOEXEC OFF;
GO
