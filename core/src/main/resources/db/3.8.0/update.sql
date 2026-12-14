-- ============================================================
-- Version 3.8.0 (released 2026-12-14) — the loyalty member levels (loyalty-levels: B1, B2, B5, F2), release-notes
-- ============================================================
-- Deployment order (a database at 3.7.0; CHANGELOG.md, 3.8.0, "Before deployment"):
--   1) Bring the database to 3.7.0 first (db/3.7.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.7.0 or 3.8.0.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.8.0 passes the
-- check and gets what it lacks. APP_VERSION is set to 3.8.0 at the end. One script for the whole version: a step that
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

-- 3.7.0 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end).
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.7.0', '3.8.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.8.0: APP_VERSION is %s; bring the database to 3.7.0 first (db/3.7.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section loyalty-levels
-- Loyalty member levels, B1 (docs/modules/loyalty.md, "Levels (3.8.0)"): the programme's switch levels_enabled (off
-- when NULL), its validity in months level_validity_months (0 when NULL) and its levels (a name, the points a level
-- starts at) in loyalty_program_level. On a store and on a head office (loyalty_program is in both). In Hibernate's
-- form (LoyaltyProgram, LoyaltyProgramLevel; LoyaltyLevelsScriptTest checks every statement word for word): a start
-- with ddl-auto=update adds nothing. Nullable, no default, no data: an existing programme reads as "levels off".
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'levels_enabled') IS NULL
	alter table loyalty_program add levels_enabled bit;
GO
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'level_validity_months') IS NULL
	alter table loyalty_program add level_validity_months int;
GO
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND OBJECT_ID(N'loyalty_program_level', N'U') IS NULL
	create table loyalty_program_level (loyalty_program_id bigint not null, min_points int not null,
		name nvarchar(50) not null);
GO
IF OBJECT_ID(N'loyalty_program_level', N'U') IS NOT NULL AND OBJECT_ID(N'FK475sjrbwrabki95im13nrhfuk', N'F') IS NULL
	alter table loyalty_program_level add constraint FK475sjrbwrabki95im13nrhfuk foreign key (loyalty_program_id) references loyalty_program;
GO
IF OBJECT_ID(N'loyalty_program', N'U') IS NULL
	PRINT N'3.8.0 loyalty-levels: no loyalty_program table, nothing to add.';
ELSE IF COL_LENGTH(N'loyalty_program', N'levels_enabled') IS NOT NULL
	AND COL_LENGTH(N'loyalty_program', N'level_validity_months') IS NOT NULL
	AND OBJECT_ID(N'loyalty_program_level', N'U') IS NOT NULL
	PRINT N'3.8.0 loyalty-levels: the levels columns of loyalty_program and the table loyalty_program_level are there.';
GO
-- B2: the member's level (level_name, the name of a level of the list; NULL: none yet) and the last sale that moved its
-- points (last_purchase_at), written by LoyaltyService while the levels are on (LoyaltyMember). Nullable, no backfill:
-- a member of before has no level until its balance next moves.
IF OBJECT_ID(N'loyalty_member', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_member', N'level_name') IS NULL
	alter table loyalty_member add level_name nvarchar(50);
GO
IF OBJECT_ID(N'loyalty_member', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_member', N'last_purchase_at') IS NULL
	alter table loyalty_member add last_purchase_at datetime2;
GO
IF OBJECT_ID(N'loyalty_member', N'U') IS NULL
	PRINT N'3.8.0 loyalty-levels: no loyalty_member table, nothing to add.';
ELSE IF COL_LENGTH(N'loyalty_member', N'level_name') IS NOT NULL
	AND COL_LENGTH(N'loyalty_member', N'last_purchase_at') IS NOT NULL
	PRINT N'3.8.0 loyalty-levels: loyalty_member.level_name and last_purchase_at are there.';
GO
-- B5: a reclassification of every member asked by a change of the levels (the switch going on, the list, the validity)
-- or a new programme with its levels on: the time of the change, cleared by the run of the levels that classified
-- every member (LoyaltyProgram.levelsReclassRequestedAt, LoyaltyLevelsRun). Nullable, no backfill: none asked.
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'levels_reclass_requested_at') IS NULL
	alter table loyalty_program add levels_reclass_requested_at datetime2;
GO
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL
	AND COL_LENGTH(N'loyalty_program', N'levels_reclass_requested_at') IS NOT NULL
	PRINT N'3.8.0 loyalty-levels: loyalty_program.levels_reclass_requested_at is there.';
GO
-- F2: the Members page counts the members per level at each load (one GROUP BY on level_name) and filters them by a
-- level: an index on level_name, read in place of the whole table (LoyaltyMember's @Table, Hibernate's form).
IF OBJECT_ID(N'loyalty_member', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_member', N'level_name') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_loyalty_member_level_name' AND object_id = OBJECT_ID(N'loyalty_member'))
	create index ix_loyalty_member_level_name on loyalty_member (level_name);
GO
IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_loyalty_member_level_name' AND object_id = OBJECT_ID(N'loyalty_member'))
	PRINT N'3.8.0 loyalty-levels: the index ix_loyalty_member_level_name is there.';
GO
-- <<< section loyalty-levels

-- >>> section release-notes
-- What the application shows of 3.8.0 (French), written again at each run, from CHANGELOG.md at the close: the
-- loyalty member levels, the new right and its sign-in, the level at a store held by the head office, the members' filter.
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.8.0';
INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.8.0', 'NEW', N'Fidélité : niveaux de fidélité, une option du programme (désactivée par défaut) : une liste de niveaux (un nom et les points à partir desquels un adhérent l''atteint) et une durée de validité en mois. Chaque adhérent a le niveau de son solde, dès son adhésion ou son import, et monte dès que son solde atteint un niveau supérieur.'),
('3.8.0', 'NEW', N'Fidélité : avec une validité de 0 mois, le niveau suit le solde à chaque achat, à la hausse comme à la baisse. Avec une validité de N mois, le niveau est gardé tant que l''adhérent fait au moins un achat dans les N mois ; sinon il est recalculé sur son solde, chaque nuit.'),
('3.8.0', 'NEW', N'Fidélité : un changement des niveaux (liste, validité, activation) ou un nouveau programme reclasse tous les adhérents sur leur solde à la tâche de nuit suivante, ou tout de suite à la demande. Le siège calcule les niveaux de tout le réseau et les envoie aux magasins. Le calcul des points ne change pas.'),
('3.8.0', 'NEW', N'Fidélité : nouveau droit « Niveaux fidélité (reclassifier maintenant) », donné aux administrateurs, pour le bouton « Reclassifier maintenant » de la page des programmes. Après la mise à jour, chaque utilisateur doit se déconnecter et se reconnecter pour obtenir ce droit.'),
('3.8.0', 'NEW', N'Fidélité : dans un magasin dont la fidélité est gérée par le siège, les points d''une vente sont pris en compte tout de suite ; le niveau affiché est mis à jour au prochain échange du magasin avec le siège.'),
('3.8.0', 'IMPROVE', N'Fidélité : la liste des adhérents montre le niveau de chacun, se filtre par niveau (ou « sans niveau ») et compte les adhérents de chaque niveau ; la fiche d''un adhérent montre son niveau et son dernier achat (sans modification à la main). La caisse et l''écran de paiement montrent le niveau de l''adhérent à côté de ses points. Rien de cela quand les niveaux sont désactivés.'),
('3.8.0', 'FIX', N'Fidélité : le filtre « Actifs / Inactifs » de la liste des adhérents porte sur toute la liste, avec la recherche et les autres filtres ; le total et les pages sont justes (avant, il ne triait que la page affichée).');
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.8.0';

PRINT N'3.8.0: APP_VERSION is 3.8.0.';
GO

SET NOEXEC OFF;
GO
