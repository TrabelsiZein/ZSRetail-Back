-- ============================================================
-- Version 3.6.0 — two till rights (ZEN): "Supprimer une ligne" (till:remove-line) and "Vider le panier" (till:empty-cart)
-- ============================================================
-- Run on a store, before or after db/3.6.0/update.sql (it needs APP_VERSION 3.5.0 or 3.6.0 and does not change it). The
-- same file on a head office changes nothing (a database with ho_store has no till).
-- sqlcmd ... -f 65001 -i till-line-rights.sql (in SSMS open it as UTF-8).
-- See docs/modules/badge-permissions.md, "Removing a line, emptying the cart".
--
-- Gives the two rights to every role of the store (ADMIN, RESPONSIBLE, POS_USER and any role made on the Roles page)
-- that lacks them: after the upgrade nobody is asked a badge to remove a line or empty the cart, as before; the store
-- then restricts them on the Roles page. A new store database gets them from the application (ZZDataInitializer), and
-- the role ADMIN of every store at each start.
--
-- Re-runnable: a role that holds a right is not changed. But run again after a role was restricted on the Roles page,
-- it gives that role the right back (as db/3.2.0 step 16): run it once, at the upgrade.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
GO

-- 3.5.0 (or 3.6.0) first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.5.0', '3.6.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.6.0 till-line-rights: APP_VERSION is %s; bring the database to 3.5.0 first (db/3.5.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- Both rights on every role of a store that lacks them (a store only: no ho_store).
IF OBJECT_ID(N'ho_store', N'U') IS NULL AND OBJECT_ID(N'app_role_permission', N'U') IS NOT NULL
	INSERT INTO app_role_permission (role_id, permission_key)
	SELECT r.id, k.permission_key FROM app_role r
	CROSS JOIN (VALUES ('till:remove-line'), ('till:empty-cart')) AS k (permission_key)
	WHERE NOT EXISTS (SELECT 1 FROM app_role_permission p WHERE p.role_id = r.id AND p.permission_key = k.permission_key);
GO

SET NOEXEC OFF;
GO
