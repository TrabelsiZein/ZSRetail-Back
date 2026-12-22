-- ============================================================
-- Version 3.11.0 (closed 2026-12-22) — cash counted by notes and coins: the tables cash_denomination and cash_count_detail
-- (cash-count); the loyalty card numbers made by the application only (loyalty-card-automatic); the system amount of a
-- payment method shown at the count (payment-method-system-amount); the extra discount of a promotion (promotion-extra);
-- release-notes
-- ============================================================
-- Deployment order (a database at 3.10.0; CHANGELOG.md, 3.11.0, "Before deployment"):
--   1) Bring the database to 3.10.0 first (db/3.10.0/update.sql). This script stops, without changing anything, while
--      APP_VERSION is not 3.10.0 or 3.11.0.
--   2) Run this script against the database (the same script on a store and on a head office):
--      sqlcmd ... -I -f 65001 -i update.sql (in SSMS open it as UTF-8).
--   3) Deploy the WAR of the installation's type as zsretailws.war (docs/deploy-note.md).
-- The application refuses to start while APP_VERSION differs from its own version, so step 2 must be done before 3.
--
-- Re-runnable: each statement is guarded and changes nothing the second time. A database already at 3.11.0 passes the
-- check and gets what it lacks. APP_VERSION is set to 3.11.0 at the end. One script for the whole version: a step that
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

-- 3.10.0 first. Otherwise the rest of the script is not executed (NOEXEC, reset at the end). A database without the table
-- APP_VERSION is not one of ZS Retail, or older than any version this script knows: stopped too.
IF OBJECT_ID(N'APP_VERSION', N'U') IS NULL
BEGIN
	RAISERROR(N'3.11.0: this database has no APP_VERSION table. Nothing was changed.', 16, 1);
	SET NOEXEC ON;
END
GO
IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.10.0', '3.11.0'))
BEGIN
	DECLARE @current nvarchar(100) = ISNULL((SELECT TOP 1 version FROM APP_VERSION), N'(empty)');
	RAISERROR(N'3.11.0: APP_VERSION is %s; bring the database to 3.10.0 first (db/3.10.0/update.sql). Nothing was changed.', 16, 1, @current);
	SET NOEXEC ON;
END
GO

-- >>> section cash-count
-- Cash counted by notes and coins (docs/modules/cash-count.md): cash_denomination, the store's list of notes and coins,
-- and cash_count_detail, how many of each a count found (added only). A store's tables: created where quick_quantity (a
-- store's table) is, never on a head office. In Hibernate's form (CashDenomination, CashCountDetail; CashCountTablesTest
-- checks that every statement Hibernate writes for them is here, word for word). Both are created empty, whatever the
-- setting: the application writes the default list at its start when it is empty, and the setting CASH_COUNT_INPUT
-- (TOTAL). No data.
IF OBJECT_ID(N'quick_quantity', N'U') IS NOT NULL AND OBJECT_ID(N'cash_denomination', N'U') IS NULL
	create table cash_denomination (id bigint identity not null, active bit, created_at datetime2, created_by varchar(255),
		updated_at datetime2, updated_by varchar(255), display_order int not null, face_value numeric(10,3) not null,
		type varchar(10) not null, primary key (id));
IF OBJECT_ID(N'quick_quantity', N'U') IS NOT NULL AND OBJECT_ID(N'cash_count_detail', N'U') IS NULL
	create table cash_count_detail (id bigint identity not null, face_value numeric(10,3) not null, quantity int not null,
		step varchar(20) not null, type varchar(10) not null, cashier_change_id bigint, cashier_session_id bigint not null,
		primary key (id));
GO
IF OBJECT_ID(N'cash_denomination', N'U') IS NOT NULL AND OBJECT_ID(N'uk_cash_denomination', N'UQ') IS NULL
	alter table cash_denomination add constraint uk_cash_denomination unique (type, face_value);
IF OBJECT_ID(N'cash_count_detail', N'U') IS NOT NULL
	AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_cash_count_detail_session' AND object_id = OBJECT_ID(N'cash_count_detail'))
	create index ix_cash_count_detail_session on cash_count_detail (cashier_session_id);
IF OBJECT_ID(N'cash_count_detail', N'U') IS NOT NULL AND OBJECT_ID(N'fk_cash_count_detail_change', N'F') IS NULL
	alter table cash_count_detail add constraint fk_cash_count_detail_change foreign key (cashier_change_id) references cashier_change;
IF OBJECT_ID(N'cash_count_detail', N'U') IS NOT NULL AND OBJECT_ID(N'fk_cash_count_detail_session', N'F') IS NULL
	alter table cash_count_detail add constraint fk_cash_count_detail_session foreign key (cashier_session_id) references cashier_session;
GO
IF OBJECT_ID(N'cash_denomination', N'U') IS NOT NULL AND OBJECT_ID(N'cash_count_detail', N'U') IS NOT NULL
	PRINT N'3.11.0 cash-count: the tables cash_denomination and cash_count_detail are there.';
ELSE
	PRINT N'3.11.0 cash-count: not a store database, no table.';
GO
-- <<< section cash-count

-- >>> section loyalty-card-automatic
-- The loyalty card numbers made by the application only (docs/modules/loyalty.md, "Card numbers: free or automatic"), a
-- store and a head office: null, every programme of before, is free entry. In Hibernate's form
-- (LoyaltyCardAutomaticTest): nullable, no default, no data.
IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'card_number_automatic') IS NULL
	alter table loyalty_program add card_number_automatic bit;
GO
-- <<< section loyalty-card-automatic

-- >>> section payment-method-system-amount
-- A payment method whose system amount the till shows at the count (docs/modules/cash-sessions.md, "System amounts shown
-- at the count"), a store; the head office's table, when it has one, unused: null, every method of before, is off (the
-- count blind). In Hibernate's form (SessionSystemAmountsTest): nullable, no default, no data.
IF OBJECT_ID(N'payment_method', N'U') IS NOT NULL AND COL_LENGTH(N'payment_method', N'show_system_amount_at_count') IS NULL
	alter table payment_method add show_system_amount_at_count bit;
GO
-- <<< section payment-method-system-amount

-- >>> section promotion-extra
-- The extra discount of a promotion, "Remise supplémentaire" (docs/modules/promotion.md): its percentage and its own dates,
-- a store and a head office: null, every promotion of before, has none. In Hibernate's form (PromotionExtraRuleTest):
-- nullable, no default, no data.
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND COL_LENGTH(N'promotion', N'extra_discount_percentage') IS NULL
	alter table promotion add extra_discount_percentage double precision;
GO
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND COL_LENGTH(N'promotion', N'extra_start_date') IS NULL
	alter table promotion add extra_start_date date;
GO
IF OBJECT_ID(N'promotion', N'U') IS NOT NULL AND COL_LENGTH(N'promotion', N'extra_end_date') IS NULL
	alter table promotion add extra_end_date date;
GO
-- What a sale line took of it (SalesLine): the percentage and the amount, VAT included; null, every line of before: none.
IF OBJECT_ID(N'sales_line', N'U') IS NOT NULL AND COL_LENGTH(N'sales_line', N'promotion_extra_percentage') IS NULL
	alter table sales_line add promotion_extra_percentage double precision;
GO
IF OBJECT_ID(N'sales_line', N'U') IS NOT NULL AND COL_LENGTH(N'sales_line', N'promotion_extra_amount') IS NULL
	alter table sales_line add promotion_extra_amount double precision;
GO
-- The same two on a head office's copy of the line (HoTicketLine), a head office only: null, every copy of before.
IF OBJECT_ID(N'ho_ticket_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_line', N'promotion_extra_percentage') IS NULL
	alter table ho_ticket_line add promotion_extra_percentage double precision;
GO
IF OBJECT_ID(N'ho_ticket_line', N'U') IS NOT NULL AND COL_LENGTH(N'ho_ticket_line', N'promotion_extra_amount') IS NULL
	alter table ho_ticket_line add promotion_extra_amount double precision;
GO
-- <<< section promotion-extra

-- >>> section release-notes
-- What the application shows of 3.11.0 (French), written again at each run, from CHANGELOG.md at the close.
DELETE FROM APP_RELEASE_NOTES WHERE version = '3.11.0';
INSERT INTO APP_RELEASE_NOTES (version, type, description) VALUES
('3.11.0', 'NEW', N'Caisse : les espèces peuvent être comptées par billets et pièces à la fermeture de la session, à la passation de caisse et à la clôture. L''application fait le total et garde le détail avec la session. Pour l''activer : Configuration générale, « Saisie des espèces » ; chaque magasin a sa liste de billets et pièces. Sans ce réglage, rien ne change.'),
('3.11.0', 'NEW', N'Caisse : un moyen de paiement autre que les espèces peut montrer son montant système au comptage (option « Afficher le montant système au comptage » de sa fiche). Le caissier peut corriger ce montant ; la correction est notée dans le Journal des événements. Les espèces restent comptées sans montant attendu.'),
('3.11.0', 'NEW', N'Fidélité : à la page de paiement, le caissier saisit le montant à déduire et l''application calcule les points. Si le programme permet de payer 100 % du ticket, un ticket peut être payé entièrement avec des points.'),
('3.11.0', 'NEW', N'Fidélité : le programme peut réserver les numéros de carte à l''application (« Numéro de carte », « Automatique uniquement »). Le numéro n''est alors plus demandé à la création d''un membre.'),
('3.11.0', 'NEW', N'Promotions : une « Remise supplémentaire » peut s''ajouter à une promotion, avec ses propres dates. Elle se calcule sur le prix déjà remisé : 100 TND à -50 %, puis -20 %, donne 40 TND. Elle est indiquée à la caisse, sur le ticket, dans l''historique des tickets et dans le rapport des promotions.'),
('3.11.0', 'NEW', N'Promotions : le formulaire commence par le choix de l''offre, avec un exemple pour chacune : remise simple, à partir de N pièces, N achetés M offerts, avantage sur un autre article, remise sur le ticket. Une phrase résume la promotion et « Exemple à la caisse » montre le résultat avant d''enregistrer. Les promotions existantes ne changent pas.'),
('3.11.0', 'NEW', N'Promotions : la fiche d''un article montre ses promotions en cours et à venir. À la caisse, un bouton sur l''article ou sur la ligne du ticket montre la promotion appliquée et la raison pour laquelle les autres ne le sont pas.'),
('3.11.0', 'NEW', N'Promotions : la liste peut être filtrée par type, état, période, cible, clients concernés, articles soldés, code promo, magasin et article.'),
('3.11.0', 'IMPROVE', N'Siège et magasins : la remise supplémentaire et les numéros de carte automatiques demandent des magasins en version 3.11.0. Un magasin plus ancien applique la promotion sans la remise supplémentaire ; le formulaire indique lesquels. Une modification faite au siège arrive au magasin en 30 minutes au plus, ou tout de suite avec « Exécuter » sur la tâche « Copies depuis le siège ».'),
('3.11.0', 'IMPROVE', N'Promotions et historique des tickets : textes plus clairs, traduits en français, anglais et arabe.'),
('3.11.0', 'FIX', N'Caisse : un article scanné, retiré ou modifié pendant le calcul d''un prix n''est plus perdu. Le bouton « Paiement » attend les articles en cours de lecture, 10 secondes au plus, puis affiche un message.'),
('3.11.0', 'FIX', N'Tickets en attente : une ligne avec remise ou avec pièces offertes garde la remise de la caisse et le bon total HT, comme pour une vente directe. Le total TTC, la TVA et le montant payé ne changent pas. Les tickets déjà enregistrés ne sont pas corrigés.'),
('3.11.0', 'FIX', N'Promotion d''un montant fixe sur un article qui a aussi une remise ERP : la caisse compare les deux sur le total de la ligne et garde la plus avantageuse pour le client, à chaque changement de quantité.'),
('3.11.0', 'FIX', N'Clôture : un tiroir vide (0 TND) peut être clôturé, après une confirmation.'),
('3.11.0', 'FIX', N'Fidélité : le retour d''un ticket payé entièrement avec des points rend les points et ne crée plus de bon de retour à 0 TND.'),
('3.11.0', 'FIX', N'Promotions : le filtre par type trouve toutes les promotions de ce type. « Générer un code » ne change plus le code d''une promotion déjà utilisée.');
GO
-- <<< section release-notes

UPDATE APP_VERSION SET version = '3.11.0';

PRINT N'3.11.0: APP_VERSION is 3.11.0.';
GO

SET NOEXEC OFF;
GO
