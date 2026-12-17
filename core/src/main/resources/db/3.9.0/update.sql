-- ============================================================
-- Version 3.9.0 (in progress) — "passation de caisse": the store's table cashier_change; a session may have no cashier; the fixed opening amount, the right to open a POS machine's session; the release notes
-- ============================================================
-- Deployment order (a database at 3.8.0; CHANGELOG.md, 3.9.0, "Before deployment"):
--   1) Bring the database to 3.8.0 first (db/3.8.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.8.0 or 3.9.0.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.9.0 passes the
-- check and gets what it lacks. APP_VERSION is set to 3.9.0 at the end. One script for the whole version: a step that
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

-- 3.8.0 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.8.0', '3.9.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.9.0: APP_VERSION is %s; bring the database to 3.8.0 first (db/3.8.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section cashier-change
-- "Passation de caisse" (docs/modules/cashier-change.md): one line each time the drawer of an open session changes
-- hands (first take, change, leave), added only, never edited or deleted. A store's table: created where quick_quantity
-- (a store's table) is, never on a head office. In Hibernate's form (CashierChange; CashierChangeTableTest checks that
-- every statement Hibernate writes for it is here, word for word). Created whatever the setting; empty until the change
-- of cashier is used. The settings CASHIER_CHANGE (OFF) and CASHIER_CHANGE_COUNT (NEVER) are created by the start. No data.
IF OBJECT_ID(N'quick_quantity', N'U') IS NOT NULL AND OBJECT_ID(N'cashier_change', N'U') IS NULL
	create table cashier_change (id bigint identity not null, changed_at datetime2 not null, count_state varchar(20),
		counted_cash double precision, expected_cash double precision, type varchar(20) not null, counted_by_id bigint,
		counted_for_id bigint, new_cashier_id bigint, old_cashier_id bigint, recorded_by_id bigint not null,
		cashier_session_id bigint not null, primary key (id));
GO
-- Step 6, the count at the passation: a database that got the table before has not these columns. Empty for its lines.
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL AND COL_LENGTH(N'cashier_change', N'count_state') IS NULL
	ALTER TABLE cashier_change ADD count_state varchar(20) NULL;
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL AND COL_LENGTH(N'cashier_change', N'counted_by_id') IS NULL
	ALTER TABLE cashier_change ADD counted_by_id bigint NULL;
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL AND COL_LENGTH(N'cashier_change', N'counted_for_id') IS NULL
	ALTER TABLE cashier_change ADD counted_for_id bigint NULL;
GO
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_cashier_change_session' AND object_id = OBJECT_ID(N'cashier_change'))
	create index ix_cashier_change_session on cashier_change (cashier_session_id);
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL AND OBJECT_ID(N'fk_cashier_change_counted_by', N'F') IS NULL
	alter table cashier_change add constraint fk_cashier_change_counted_by foreign key (counted_by_id) references user_account;
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL AND OBJECT_ID(N'fk_cashier_change_counted_for', N'F') IS NULL
	alter table cashier_change add constraint fk_cashier_change_counted_for foreign key (counted_for_id) references user_account;
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL AND OBJECT_ID(N'fk_cashier_change_new_cashier', N'F') IS NULL
	alter table cashier_change add constraint fk_cashier_change_new_cashier foreign key (new_cashier_id) references user_account;
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL AND OBJECT_ID(N'fk_cashier_change_old_cashier', N'F') IS NULL
	alter table cashier_change add constraint fk_cashier_change_old_cashier foreign key (old_cashier_id) references user_account;
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL AND OBJECT_ID(N'fk_cashier_change_recorded_by', N'F') IS NULL
	alter table cashier_change add constraint fk_cashier_change_recorded_by foreign key (recorded_by_id) references user_account;
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL AND OBJECT_ID(N'fk_cashier_change_session', N'F') IS NULL
	alter table cashier_change add constraint fk_cashier_change_session foreign key (cashier_session_id) references cashier_session;
GO
IF OBJECT_ID(N'cashier_change', N'U') IS NOT NULL
	PRINT N'3.9.0 cashier-change: the table cashier_change is there, with the count''s columns.';
ELSE
	PRINT N'3.9.0 cashier-change: not a store database, no cashier_change table.';
GO
-- <<< section cashier-change

-- >>> section session-without-cashier
-- "Passation de caisse": cashier_session.cashier_id accepts NULL, a session whose drawer waits for a cashier
-- (CashierSession). Every database with the table, store and head office (core's entity). Only the NOT NULL goes: the
-- type, the link to user_account and the rows stay, and no session loses its cashier. Hibernate never does it itself
-- (ddl-auto=update does not change a column that exists).
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'cashier_session') AND name = N'cashier_id' AND is_nullable = 0)
	ALTER TABLE cashier_session ALTER COLUMN cashier_id bigint NULL;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'cashier_session') AND name = N'cashier_id' AND is_nullable = 1)
	PRINT N'3.9.0 session-without-cashier: cashier_session.cashier_id accepts NULL.';
ELSE
	PRINT N'3.9.0 session-without-cashier: no column cashier_session.cashier_id, nothing to change.';
GO
-- <<< section session-without-cashier

-- >>> section opening-float-source
-- "Passation de caisse" step 3: cashier_session_opening_float.source_session_id accepts NULL: the float proposed to an
-- opening may be the fixed opening amount of General setup, which no session left (OpeningFloat). A store's table. Only the
-- NOT NULL goes: the type, the link and the rows stay.
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'cashier_session_opening_float') AND name = N'source_session_id' AND is_nullable = 0)
	ALTER TABLE cashier_session_opening_float ALTER COLUMN source_session_id bigint NULL;
GO
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'cashier_session_opening_float') AND name = N'source_session_id' AND is_nullable = 1)
	PRINT N'3.9.0 opening-float-source: cashier_session_opening_float.source_session_id accepts NULL.';
ELSE
	PRINT N'3.9.0 opening-float-source: not a store database, nothing to change.';
GO
-- <<< section opening-float-source

-- >>> section open-machine-session-right
-- "Passation de caisse" step 3: the right to open the session of a POS machine (write:open-machine-session), given to
-- ADMIN and RESPONSIBLE of a store. Once: nothing when a role holds it already (a second run, or ADMIN at a start of the
-- 3.9.0 application), so a right taken away on the Roles page is never given back here. Other roles: the Roles page. A
-- store only (its table cashier_change). The setting FIXED_OPENING_AMOUNT (empty) is created by the start.
IF OBJECT_ID(N'cashier_change', N'U') IS NULL
	PRINT N'3.9.0 open-machine-session-right: not a store database, no right given.';
ELSE IF EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key = N'write:open-machine-session')
	PRINT N'3.9.0 open-machine-session-right: a role holds it already, nothing given.';
ELSE
BEGIN
	INSERT INTO app_role_permission (role_id, permission_key)
	SELECT r.id, N'write:open-machine-session' FROM app_role r WHERE r.name IN (N'ADMIN', N'RESPONSIBLE');
	PRINT N'3.9.0 open-machine-session-right: ' + CAST(@@ROWCOUNT AS nvarchar(10)) + N' role(s).';
END
GO
-- <<< section open-machine-session-right

-- >>> section release-notes
-- What the application shows of 3.9.0 (French), written again at each run. Each step that tells the users something
-- adds its lines here (type 'NEW' | 'IMPROVE' | 'FIX'); the whole note is read again when the version is closed.
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.9.0';
INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.9.0', 'NEW', N'Caisse en direct : avec la passation de caisse activée, un responsable ouvre la session de chaque poste de caisse, avec un montant d''ouverture fixe si la dernière clôture n''a rien laissé dans le tiroir. L''écart d''ouverture est compté à celui qui a ouvert.'),
('3.9.0', 'NEW', N'Caisse : avec la passation de caisse activée, les caissiers se relaient sur la session d''un poste de caisse (« Changer de caissier », « Quitter la caisse »), par badge ou par identifiant et mot de passe. Seul le caissier qui tient la caisse vend, rend, saisit un mouvement et ferme la session.'),
('3.9.0', 'NEW', N'Connexion : avec la passation de caisse activée, un caissier se connecte avec son badge sur un poste de caisse. Si la session du poste attend un caissier, ce même passage du badge lui donne la caisse. Un badge ouvre seulement la caisse, jamais la gestion.'),
('3.9.0', 'NEW', N'Sessions : quand plusieurs caissiers se sont relayés sur une session, son détail montre les passations de caisse et les ventes par caissier, les tickets X, Z et de fermeture listent les caissiers, et « Écarts de caisse » indique que l''écart de fermeture est partagé entre eux.'),
('3.9.0', 'NEW', N'Tiroir-caisse : un bouton « Ouvrir le tiroir », à activer dans les paramètres généraux, ouvre le tiroir depuis « Fermer la session » et depuis la clôture. Chaque ouverture est enregistrée dans le journal des événements et imprime un petit ticket.'),
('3.9.0', 'IMPROVE', N'Connexion : nouvelle page de connexion aux couleurs de ZS Retail, adaptée aux écrans de caisse, aux tablettes et aux téléphones, en français, en anglais et en arabe.'),
('3.9.0', 'IMPROVE', N'Tickets en attente : avec la passation de caisse activée, un ticket mis en attente compte pour le caissier qui l''encaisse ou le supprime. Le rapport des sessions par caissier compte une seule fois, dans son total, une session partagée.'),
('3.9.0', 'FIX', N'Échange : quand le tiroir appartient au poste de caisse, un échange se fait seulement sur le poste de la session, comme une vente.'),
('3.9.0', 'IMPROVE', N'Caisse : le journal, les rapports des ventes et des sessions par caissier et le filtre « Caissier » de l''historique des tickets se basent sur l''utilisateur qui a fait le ticket, et non plus sur le caissier de la session.');
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.9.0';

PRINT N'3.9.0: APP_VERSION is 3.9.0.';
GO

SET NOEXEC OFF;
GO
