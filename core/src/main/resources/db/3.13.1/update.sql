-- ============================================================
-- Version 3.13.1 — the version check, the release note, the version. No table and no column changes.
-- ============================================================
-- Deployment order (a database at 3.13.0; CHANGELOG.md, 3.13.1, "Before deployment"):
--   1) Bring the database to 3.13.0 first (db/3.13.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.13.0 or 3.13.1.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: the release note is deleted, then written again. APP_VERSION is set to 3.13.1 at the end.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET NUMERIC_ROUNDABORT OFF;
SET NOCOUNT ON; -- what it did is printed, no "(1 rows affected)" per statement
GO

-- 3.13.0 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end). A database without the table
-- APP_VERSION is not one of ZS Retail, or older than any version this script knows: stopped too.
IF OBJECT_ID(N'APP_VERSION', N'U') IS NULL
BEGIN
	RAISERROR(N'3.13.1: this database has no APP_VERSION table. Nothing was changed.', 16, 1);
	SET NOEXEC ON;
END
GO
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.13.0', '3.13.1'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.13.1: APP_VERSION is %s; bring the database to 3.13.0 first (db/3.13.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section release-notes
-- What the application shows of 3.13.1 (French): deleted, then written again at each run (type 'NEW' | 'IMPROVE' | 'FIX').
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.13.1';
INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.13.1', 'FIX', N'Licence : une licence à l''ancien format est de nouveau acceptée sur sa machine, jusqu''au 28 février 2027 au plus tard, même si sa date de fin est plus éloignée. La page Licence affiche cette date. Chaque machine doit recevoir sa nouvelle licence avant le 28 février 2027.'),
('3.13.1', 'IMPROVE', N'Badges : le code d''un badge déjà imprimé est accepté tel quel, de 1 à 50 caractères, avec des accents et des espaces. Seules les lettres d''un autre alphabet (arabe par exemple) sont refusées. Un badge reste celui d''une seule personne.'),
('3.13.1', 'IMPROVE', N'Promotions et conventions : leur code a maintenant 20 caractères au plus, ce que garde l''ERP. Une promotion ou une convention qui a déjà un code plus long continue de fonctionner et peut être modifiée. « Dupliquer » propose un code libre pour la copie.');
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.13.1';

PRINT N'3.13.1: APP_VERSION is 3.13.1.';
GO

SET NOEXEC OFF;
GO
