-- ============================================================
-- Version 3.6.0 - Loyalty step 3: the amount a ticket's points were earned on, kept on the ticket for its returns
-- ============================================================
-- Run on every store and every head office, before or after db/3.6.0/update.sql, before or after the 3.6.0 WAR's first
-- start (it needs APP_VERSION 3.5.0 or 3.6.0 and does not change it): sqlcmd ... -I -f 65001 -i loyalty-earn-base.sql
-- See docs/modules/loyalty.md, "The amount the points were earned on (3.6.0, step 3)".
--
-- Schema, in Hibernate's form (a start with ddl-auto=update before this script adds the same column, and this script then
-- changes nothing):
--   - sales_header.loyalty_earn_base double precision (float(53)), nullable: the goods money (the total less the fiscal
--     stamp) the member's points were earned on, times the share paid with methods that give points (step 4); written
--     at the sale.
--
-- No data: the tickets of before keep null, and their returns compute the points to remove on the total less the stamp,
-- exactly as before. A second run changes nothing. A head office has the table without using the column.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
GO

-- 3.5.0 (or 3.6.0) first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.5.0', '3.6.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.6.0 loyalty-earn-base: APP_VERSION is %s; bring the database to 3.5.0 first (db/3.5.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL AND COL_LENGTH(N'sales_header', N'loyalty_earn_base') IS NULL
	alter table sales_header add loyalty_earn_base double precision;
GO

SET NOEXEC OFF;
GO
