-- ============================================================
-- Version 3.9.1 (in progress) — the pending tickets may be turned off (no table changed); the authorisation number of a
-- prélèvement (cash_movement); the rights of a return's type; the settings are created by the start; the release notes
-- ============================================================
-- Deployment order (a database at 3.9.0; CHANGELOG.md, 3.9.1, "Before deployment"):
--   1) Bring the database to 3.9.0 first (db/3.9.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.9.0 or 3.9.1.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.9.1 passes the
-- check and gets what it lacks. APP_VERSION is set to 3.9.1 at the end. One script for the whole version: a step that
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

-- 3.9.0 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.9.0', '3.9.1'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.9.1: APP_VERSION is %s; bring the database to 3.9.0 first (db/3.9.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section withdrawal-authorisation
-- The authorisation number of a prélèvement recorded at the till (cash_movement, a store only), null for every movement of
-- before. The settings WITHDRAWAL_NOTE_REQUIRED (false) and WITHDRAWAL_AUTHORISATION_NUMBER (NOT_ASKED) are created by the
-- start of the application. No data changed.
IF OBJECT_ID(N'cash_movement', N'U') IS NOT NULL AND COL_LENGTH(N'cash_movement', N'authorisation_number') IS NULL
BEGIN
	ALTER TABLE cash_movement ADD authorisation_number varchar(50) NULL;
	PRINT N'3.9.1: cash_movement.authorisation_number added.';
END
GO
-- <<< section withdrawal-authorisation

-- >>> section return-type-rights
-- Two till rights split from "Effectuer un retour" (docs/modules/badge-permissions.md, "A return's type"): "Rembourser en
-- espèces" (till:cash-refund) and "Émettre un bon de retour" (till:issue-return-voucher), given to every role that holds
-- till:make-return: nothing changes for a store until it restricts them on the Roles page. Once: nothing when a role holds
-- one of them already (a second run), so a right taken away on the Roles page is never given back here. No role of a head
-- office holds till:make-return: nothing there. A new store database gets them from the application (ZZDataInitializer); a
-- store of before 3.1.0 with till:make-return at its first start (TillRightsMigration).
IF OBJECT_ID(N'app_role_permission', N'U') IS NULL
	PRINT N'3.9.1 return-type-rights: no table app_role_permission, nothing given.';
ELSE IF EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key IN (N'till:cash-refund', N'till:issue-return-voucher'))
	PRINT N'3.9.1 return-type-rights: a role holds one of them already, nothing given (the Roles page keeps its choices).';
ELSE
BEGIN
	INSERT INTO app_role_permission (role_id, permission_key)
	SELECT p.role_id, k.permission_key FROM app_role_permission p
	CROSS JOIN (VALUES (N'till:cash-refund'), (N'till:issue-return-voucher')) AS k (permission_key)
	WHERE p.permission_key = N'till:make-return';
	PRINT N'3.9.1 return-type-rights: ' + CAST(@@ROWCOUNT AS nvarchar(10)) + N' role right(s) added.';
END
GO
-- <<< section return-type-rights

-- >>> section release-notes
-- What the application shows of 3.9.1 (French), written again at each run (type 'NEW' | 'IMPROVE' | 'FIX'). Each step that
-- tells the users something adds its lines here; the whole note is read again when the version is closed.
-- The setting PENDING_TICKETS_ENABLED (true) is created by the start of the application, on a store only.
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.9.1';
INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.9.1', 'NEW', N'Paramètres généraux : un magasin peut désactiver les tickets en attente (« Caisse et clôture »). La caisse ne met alors plus aucune vente en attente ; les tickets déjà en attente restent accessibles pour être terminés ou annulés.'),
('3.9.1', 'NEW', N'Paramètres généraux : un magasin peut exiger un motif et demander un numéro d''autorisation (optionnel ou obligatoire) pour chaque prélèvement fait à la caisse pendant la session (« Caisse et clôture »). Le numéro figure sur le bon, dans le Journal et dans les détails de la session. Le retrait du tiroir à la clôture n''est pas concerné.'),
('3.9.1', 'NEW', N'Rôles : deux nouveaux droits dans « Actions de caisse », « Rembourser en espèces » et « Émettre un bon de retour ». Un magasin peut ainsi laisser le caissier faire un échange seul et demander le badge du responsable pour un remboursement ou un bon de retour. Les rôles qui avaient « Effectuer un retour » gardent les deux : rien ne change tant qu''ils ne sont pas retirés.'),
('3.9.1', 'FIX', N'Caisse : la carte fidélité reste attachée au ticket au retour de la page de paiement, quand un ticket en attente est repris et après un rechargement de la page pendant une visite « Gestion ». Une carte désactivée entre-temps est retirée, avec un message.');
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.9.1';

PRINT N'3.9.1: APP_VERSION is 3.9.1.';
GO

SET NOEXEC OFF;
GO
