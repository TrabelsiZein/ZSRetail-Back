-- ============================================================
-- Version 3.13.0 (closed 2026-12-27, release notes completed 2026-12-29) — the version check, the release notes, the index of
-- the POS search by article, the version
-- ============================================================
-- Deployment order (a database at 3.12.0; CHANGELOG.md, 3.13.0, "Before deployment"):
--   1) Bring the database to 3.12.0 first (db/3.12.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.12.0 or 3.13.0.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.13.0 passes the
-- check and gets what it lacks. APP_VERSION is set to 3.13.0 at the end. One script for the whole version: a step that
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

-- 3.12.0 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end). A database without the table
-- APP_VERSION is not one of ZS Retail, or older than any version this script knows: stopped too.
IF OBJECT_ID(N'APP_VERSION', N'U') IS NULL
BEGIN
	RAISERROR(N'3.13.0: this database has no APP_VERSION table. Nothing was changed.', 16, 1);
	SET NOEXEC ON;
END
GO
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.12.0', '3.13.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.13.0: APP_VERSION is %s; bring the database to 3.12.0 first (db/3.12.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section release-notes
-- What the application shows of 3.13.0 (French), from CHANGELOG.md at the close: deleted, then written again at each run
-- (type 'NEW' | 'IMPROVE' | 'FIX').
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.13.0';
INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.13.0', 'NEW', N'Écran de caisse : une seule tuile par article, ses tailles et couleurs dans une fenêtre. À activer dans Configuration générale › Comportement POS › « Regrouper les variantes dans l''écran de caisse ». Désactivé : rien ne change.'),
('3.13.0', 'IMPROVE', N'Tailles et couleurs : le choix d''un article (« 1er choix », « 2e choix ») n''est plus affiché en caisse, sur les tickets et sur les étiquettes. Il reste visible dans la fiche article, colonne « Choix ».'),
('3.13.0', 'IMPROVE', N'Badges : le code d''un badge peut contenir des caractères spéciaux (& ! % # $...), de 6 à 50 caractères, sans espace ni accent. Page Utilisateurs, onglet « Badge » : il suffit de scanner le badge. Si le badge est refusé, le message dit pourquoi : son format, ou l''utilisateur qui l''a déjà.'),
('3.13.0', 'IMPROVE', N'Détails d''un ticket, d''un retour, d''une facture et d''une session : la même présentation partout. Les informations en haut, les lignes à gauche avec une recherche, les totaux toujours visibles à droite. Dans le ticket, un bouton affiche ou masque le HT, la TVA et le coût.'),
('3.13.0', 'IMPROVE', N'Utilisateurs : désactiver un utilisateur qui a une session de caisse ouverte demande maintenant une confirmation. Le message donne la session, son ouverture et sa caisse, et dit ce qui va se passer.'),
('3.13.0', 'IMPROVE', N'Vendeurs gérés par le headoffice : l''état de chaque vendeur dans chaque magasin. Après un changement, seul le vendeur changé est « En attente », les autres restent « Reçu ».'),
('3.13.0', 'FIX', N'Badge scanné du côté « Mot de passe » (« Gestion », prise du tiroir, page de connexion) : il est lu comme un badge, là où les badges sont acceptés. Avant, il comptait comme un mot de passe erroné.'),
('3.13.0', 'FIX', N'Application en arabe : les montants, les dates, les titres et les boutons se lisent dans le bon sens, à la caisse et dans les pages de gestion. Les textes qui restaient en anglais sont traduits.');
GO
-- <<< section release-notes

-- >>> section pos-variants
-- 3.13.0: the search of the POS screen by article (POS_GROUP_VARIANTS; PosItemSearchRepository.findArticles): the names and the ERP
-- item numbers alone, in the order of its answer. On a store and on a head office; no column a sale changes. The table item is
-- locked while it is created: under one second with 172,641 items (8 MB). In this script only, not on the entity
-- (ItemPosIndexesTest). Can be run again. The setting's row (false) is created by the start of the application, on a store only.
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_item_pos_article' AND object_id = OBJECT_ID(N'item'))
	CREATE INDEX ix_item_pos_article ON item (name, nav_item_no);
GO
-- <<< section pos-variants

-- >>> section zen-choice
-- 3.13.0 (ZEN): no choice, first or second, in a variant's description ("Taille 39 / Marron / 2e choix" becomes "Taille 39 /
-- Marron"), as the connector now builds it (ZenMapper.variantDescription; docs/modules/erp-sync.md). 3.12.0 took out the first
-- one only. A store and a headoffice, each with this script. Written only where the description ends, letter for letter, with
-- the item's own choice_description, after its separator (or is it alone: empty then, the name alone is shown). A description
-- that already is size / colour is left alone, even when the colour is named as the choice: it can be run again. choice_code,
-- choice_description and updated_at are not touched: the item card keeps its column and its filter.
IF OBJECT_ID(N'item', N'U') IS NOT NULL
BEGIN
	UPDATE i SET variant_description = CASE WHEN p.saved = p.choice THEN NULL
		ELSE LEFT(p.saved, LEN(p.saved) - LEN(p.choice) - 3) END
	FROM item i
	CROSS APPLY (SELECT LTRIM(RTRIM(i.variant_description)) COLLATE Latin1_General_BIN2 AS saved,
		LTRIM(RTRIM(i.choice_description)) COLLATE Latin1_General_BIN2 AS choice,
		ISNULL(STUFF(ISNULL(' / ' + NULLIF(LTRIM(RTRIM(i.size_description)), ''), '')
			+ ISNULL(' / ' + NULLIF(LTRIM(RTRIM(i.color_description)), ''), ''), 1, 3, ''), '') COLLATE Latin1_General_BIN2 AS size_color) p
	WHERE i.nav_item_no IS NOT NULL AND p.choice <> ''
		AND (p.saved = p.choice OR RIGHT(p.saved, LEN(p.choice) + 3) = ' / ' + p.choice)
		AND p.saved <> p.size_color;
	PRINT N'3.13.0 zen-choice: ' + CAST(@@ROWCOUNT AS nvarchar(10)) + N' variant description(s) without the choice.';
END
GO
-- <<< section zen-choice

-- >>> section ho-line-promotion-name
-- 3.13.0: the name of each line's promotion in the copies of the stores' tickets, as an up-to-date store sends it; null for the
-- tickets already there and those of an older store (the code alone is shown, as before). Head office only.
IF OBJECT_ID(N'ho_ticket_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_line', N'promotion_name') IS NULL
	ALTER TABLE ho_ticket_line ADD promotion_name nvarchar(255);
GO
-- <<< section ho-line-promotion-name

-- >>> section ho-company-info
-- 3.13.0: the company information a headoffice sends to its stores (companyinfo.enabled; docs/modules/store-company-info.md). A
-- headoffice only (guarded by ho_store); a store has nothing to add, and its company_information is not touched, nor the
-- headoffice's own. Hibernate's form (HoCompanyInfoTablesTest). Can be run again, also on a database already at 3.13.0.
-- The value of each field set for the stores: no row at the beginning, nothing is sent. field_value: the logo's mark, its image in
-- logo.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_company_info', N'U') IS NULL
	create table ho_company_info (id bigint identity not null, changed_at datetime2 not null, changed_by nvarchar(255) not null,
		code varchar(32) not null, logo varchar(MAX), revision bigint not null, field_value nvarchar(1000) not null, primary key (id));
GO
IF OBJECT_ID(N'ho_company_info', N'U') IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys.indexes
		WHERE name = N'UK_3s9dsu72bd6rkg1cdens6y32g' AND object_id = OBJECT_ID(N'ho_company_info'))
	alter table ho_company_info add constraint UK_3s9dsu72bd6rkg1cdens6y32g unique (code);
GO
-- What each store last told of its company information: one row per store.
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND OBJECT_ID(N'ho_company_info_report', N'U') IS NULL
	create table ho_company_info_report (store_id bigint not null, mark varchar(16) not null, report nvarchar(MAX) not null,
		reported_at datetime2 not null, primary key (store_id));
GO
IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL
	PRINT N'3.13.0 ho-company-info: the tables ho_company_info and ho_company_info_report are there.';
ELSE
	PRINT N'3.13.0 ho-company-info: nothing to add on a store.';
GO
-- <<< section ho-company-info

UPDATE APP_VERSION SET version = '3.13.0';

PRINT N'3.13.0: APP_VERSION is 3.13.0.';
GO

SET NOEXEC OFF;
GO
