-- ============================================================
-- Version 3.14.0 (in progress) — an index on the tickets waiting for the ERP, the tables of the ERP jobs of the stores (a
-- headoffice), the old codes of the payment methods, the release notes section and the version
-- ============================================================
-- Deployment order (a database at 3.13.1; CHANGELOG.md, 3.14.0, "Before deployment"):
--   1) Bring the database to 3.13.1 first (db/3.13.1/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.13.1 or 3.14.0.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.14.0 passes the check
-- and gets what it lacks. APP_VERSION is set to 3.14.0 at the end. One script for the whole version: a step that needs the
-- database adds its section here (-- >>> section <name> ... -- <<< section <name>), never a file beside it.

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET NUMERIC_ROUNDABORT OFF;
SET NOCOUNT ON; -- what it did is printed, no "(1 rows affected)" per statement
GO

-- 3.13.1 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end). A database without the table
-- APP_VERSION is not one of ZS Retail, or older than any version this script knows: stopped too.
IF OBJECT_ID(N'APP_VERSION', N'U') IS NULL
BEGIN
	RAISERROR(N'3.14.0: this database has no APP_VERSION table. Nothing was changed.', 16, 1);
	SET NOEXEC ON;
END
GO
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.13.1', '3.14.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.14.0: APP_VERSION is %s; bring the database to 3.13.1 first (db/3.13.1/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section erp-waiting
-- The tickets waiting for the ERP, counted at each heartbeat of a store whose head office follows its ERP jobs (every 3 minutes,
-- SalesHeaderRepository.countWaitingForErp): only those tickets are in the index, the count never reads the whole table. Not
-- Hibernate's (an entity cannot declare a filter), as ix_sales_header_convention (db/3.6.0). A store and a head office have the table.
IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_sales_header_erp_waiting' AND object_id = OBJECT_ID(N'sales_header'))
	EXEC(N'CREATE INDEX ix_sales_header_erp_waiting ON sales_header (synchronization_status, status)
		WHERE status = ''COMPLETED'' AND synchronization_status <> ''TOTALLY_SYNCHED''');
GO
-- <<< section erp-waiting

-- >>> section ho-store-jobs
-- The ERP jobs of the stores seen and changed from a headoffice (storejobs.enabled; docs/modules/store-jobs.md). A headoffice only
-- (guarded by ho_store); a store has nothing to add. Hibernate's form (HoStoreJobTablesTest).
-- The last order of each value (on or off, schedule) of each job of each store: no row at the beginning, nothing is sent.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_store_job_order', N'U') IS NULL
	create table ho_store_job_order (id bigint identity not null, order_code varchar(64) not null, revision bigint not null, sent_at datetime2 not null, sent_by nvarchar(255) not null, store_id bigint not null, order_value varchar(64) not null, primary key (id));
GO
IF OBJECT_ID(N'ho_store_job_order', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'uk_ho_store_job_order' AND object_id = OBJECT_ID(N'ho_store_job_order'))
	alter table ho_store_job_order add constraint uk_ho_store_job_order unique (store_id, order_code);
GO
-- What each store last told: its jobs and their last run, the documents waiting, the memory of its Tomcat. One row per store.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_store_job_report', N'U') IS NULL
	create table ho_store_job_report (store_id bigint not null, mark varchar(16), memory_at datetime2, memory_max_mb bigint, memory_used_mb bigint, report nvarchar(MAX), reported_at datetime2, waiting varchar(1000), waiting_at datetime2, primary key (store_id));
GO
-- The history: one row per action, with what each store was sent.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_store_job_change', N'U') IS NULL
	create table ho_store_job_change (id bigint identity not null, action varchar(20) not null, changed_at datetime2 not null, changed_by nvarchar(255) not null, from_store nvarchar(50), gap_minutes int, job varchar(64), schedule varchar(64), stores nvarchar(MAX) not null, primary key (id));
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL
	PRINT N'3.14.0 ho-store-jobs: the tables ho_store_job_order, ho_store_job_report and ho_store_job_change are there.';
ELSE
	PRINT N'3.14.0 ho-store-jobs: nothing to add on a store.';
GO
-- <<< section ho-store-jobs

-- >>> section payment-method-old-codes
-- The codes a payment method had before at a headoffice (a JSON list, the oldest first). Those of a method without a fixed type are sent
-- with the list: a store finds its own row by them and gives it the new code (docs/modules/payment-methods-head-office.md). Empty everywhere at the
-- beginning, and always on a store: the two applications have the same table. Hibernate's form (HoPaymentMethodTablesTest).
IF OBJECT_ID(N'payment_method', N'U') IS NOT NULL AND COL_LENGTH(N'payment_method', N'old_codes') IS NULL
	ALTER TABLE payment_method ADD old_codes nvarchar(max);
GO
PRINT N'3.14.0 payment-method-old-codes: the column payment_method.old_codes is there.';
GO
-- <<< section payment-method-old-codes

-- >>> section release-notes
-- What the application shows of 3.14.0 (French), written again at each run. Each step adds its lines here (an INSERT INTO
-- APP_RELEASE_NOTES (version, type, description) VALUES ('3.14.0', 'NEW' | 'IMPROVE' | 'FIX', N'...') after the DELETE); the whole note is read again when the version is closed.
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.14.0';
INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.14.0', 'NEW', N'Tâches ERP des magasins gérées par le headoffice, là où cette fonction est activée : une page montre les tâches de chaque magasin, leur planification, leur dernière exécution et les documents en attente. Le headoffice active, désactive ou planifie une tâche pour un magasin ou pour tous. Un envoi vers l''ERP ne s''active qu''après une confirmation. Le magasin peut toujours changer ses tâches : le dernier changement compte.'),
('3.14.0', 'NEW', N'Le headoffice peut exécuter maintenant une tâche ERP activée d''un magasin en ligne, et en voir le résultat. Pour un envoi vers l''ERP, le nombre de documents en attente est confirmé avant. Une demande que le magasin n''a pas reçue dans les 15 minutes expire.'),
('3.14.0', 'NEW', N'Headoffice : les listes des tickets, des retours, des bons et des sessions ont un bouton « Exporter Excel ». Le fichier contient toutes les lignes des filtres choisis, avec le magasin. Les tickets et les retours existent aussi avec le détail des articles. Un fichier a 50 000 lignes au plus : au-delà, la page demande de réduire les filtres.'),
('3.14.0', 'NEW', N'Magasin : l''historique des tickets propose un deuxième fichier Excel, « Tickets avec lignes », avec une ligne par article vendu. Le fichier habituel ne change pas.'),
('3.14.0', 'IMPROVE', N'Headoffice, page Magasins : des filtres par statut, par version et « À vérifier », qui montre les magasins qui n''ont pas reçu ou ont refusé quelque chose. La colonne « Point de stock » n''est plus affichée quand aucun magasin n''en a besoin.'),
('3.14.0', 'IMPROVE', N'Headoffice, utilisateurs et vendeurs des magasins : la recherche et l''état sont maintenant dans « Filtres », avec les autres filtres.'),
('3.14.0', 'FIX', N'Une tâche ERP ne s''exécute plus deux fois en même temps : si elle est déjà en cours, la page le dit.'),
('3.14.0', 'IMPROVE', N'La page des tâches ERP ne montre plus les tâches que la connexion à l''ERP du magasin ne fait pas.'),
('3.14.0', 'NEW', N'Modes de paiement gérés par le headoffice : le code d''un mode ajouté (Ticket Restaurant, Chèque Cadeau, ou un mode créé à la main) peut maintenant être corrigé, même après la validation de la liste. Chaque magasin retrouve son mode et lui donne le nouveau code : ses paiements, ses tickets acceptés et ses conventions suivent. L''ancien code reste réservé à ce mode. Avant la confirmation, la page nomme les magasins qui n''ont pas encore la version 3.14.0 : mettez-les à jour d''abord.'),
('3.14.0', 'IMPROVE', N'Avant la validation de la liste des modes de paiement, le headoffice montre aussi les modes désactivés dans la liste mais utilisés dans les magasins, avec le nombre de paiements reçus.'),
('3.14.0', 'IMPROVE', N'Un nouveau headoffice reçoit, comme un nouveau magasin, les modes Ticket Restaurant et Chèque Cadeau avec leurs émetteurs habituels, désactivés.'),
('3.14.0', 'NEW', N'Headoffice : les pages « Modes de paiement », « Vendeurs » et « Réglages des magasins » sont maintenant affichées sans activation. Rien ne part vers les magasins avant la validation d''une liste ou l''enregistrement d''un réglage. Un magasin gère toujours lui-même ses modes de paiement et ses vendeurs, sauf s''il a été configuré pour suivre le headoffice.'),
('3.14.0', 'NEW', N'Promotions : la remise progressive par pièce, l''avantage sur d''autres articles et le montant par pièce sont maintenant proposés partout. Les promotions existantes ne changent pas.'),
('3.14.0', 'IMPROVE', N'Promotions avec un montant : « Une fois par ligne » est maintenant choisi au départ, pour une nouvelle promotion et quand un pourcentage devient un montant. Avant, c''était « Par pièce ». Pour enlever le montant sur chaque pièce, choisissez « Par pièce ». Une promotion enregistrée garde son choix, aussi quand elle est dupliquée.'),
('3.14.0', 'IMPROVE', N'Headoffice : quand le code d''un mode de paiement change, les conventions gardent aussi l''ancien code tant qu''un magasin gère lui-même ses modes de paiement. Le mode y reste accepté : il n''y a rien à corriger à la main.'),
('3.14.0', 'FIX', N'Headoffice, page Magasins : un magasin qui n''utilise pas les vendeurs n''est plus marqué en rouge, ni compté dans « À vérifier », quand le headoffice envoie le réglage des vendeurs.');
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.14.0';

PRINT N'3.14.0: APP_VERSION is 3.14.0.';
GO

SET NOEXEC OFF;
GO
