-- ============================================================
-- Version 3.6.0 - Loyalty rule C: the payment methods that give loyalty points
-- ============================================================
-- Run on every store and every head office, before or after db/3.6.0/update.sql, before or after the 3.6.0 WAR's first
-- start (it needs APP_VERSION 3.5.0 or 3.6.0 and does not change it): sqlcmd ... -I -f 65001 -i loyalty-payment-methods.sql
-- See docs/modules/loyalty.md, "Payment methods that give points (3.6.0, rule C)".
--
-- Schema, in Hibernate's form (a start with ddl-auto=update before this script adds the same column):
--   - payment_method.gives_loyalty_points bit, nullable: the part of a ticket paid with the method earns points; null is
--     yes.
--
-- Data: every method without a value gets yes (1), the return voucher and the scanned tickets included: the store then
-- switches off the ones it wants on the Payment methods page. Nothing changes for a sale until a method is switched off.
-- Only the methods without a value: a second run changes nothing, and never undoes a "no" set on the page.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
GO

-- 3.5.0 (or 3.6.0) first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.5.0', '3.6.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.6.0 loyalty-payment-methods: APP_VERSION is %s; bring the database to 3.5.0 first (db/3.5.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

IF OBJECT_ID(N'payment_method', N'U') IS NOT NULL AND COL_LENGTH(N'payment_method', N'gives_loyalty_points') IS NULL
	alter table payment_method add gives_loyalty_points bit;
GO

-- Yes for every method without a value. EXEC: compiled only when run, once the column exists.
IF OBJECT_ID(N'payment_method', N'U') IS NOT NULL AND COL_LENGTH(N'payment_method', N'gives_loyalty_points') IS NOT NULL
BEGIN
	EXEC(N'UPDATE payment_method SET gives_loyalty_points = 1 WHERE gives_loyalty_points IS NULL');
	PRINT CONCAT(N'loyalty-payment-methods: ', @@ROWCOUNT, N' payment method(s) set to give loyalty points.');
END
GO

SET NOEXEC OFF;
GO
