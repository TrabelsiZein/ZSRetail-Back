# ZS Retail Documentation

Reference documentation for the ZS Retail POS suite (backend + frontend). It lives in
the `ZSRetail-Back` repo so it is versioned alongside the code, but it describes **both**
repositories.

## Orientation

| File | Covers |
|---|---|
| `overview.md` | Domains implemented, roles, high-level architecture |
| `projects.md` | The Maven projects (erp-api, the connectors, core, store, headoffice, network-tests), where a class goes, the guards |
| `deploy-note.md` | The two applications and their WARs: what is built, how each is delivered and deployed as `zsretailws` |
| `deployment-modes.md` | With or without an ERP, ownership settings, the two types, the configuration files and the outside file (`configs/`) |
| `config/reference-store.properties`, `config/reference-headoffice.properties` | Every configuration key of a store / a head office, the models of a new outside file (`ReferenceConfigFilesTest` keeps them complete) |
| `backend.md` | Backend behaviour notes and recent changes |
| `frontend.md` | Frontend behaviour notes and recent changes |
| `generics.md` | `_BaseEntity` / `_BaseService` / `_BaseController` / `_CrudController` CRUD scaffolding |
| `ui-design-system.md` | Touch-screen POS layout rules (Payment, ItemSelection) |
| `admin-pages.md` | Inventory of admin screens |
| `printing-barcodes.md` | Receipts, return vouchers, CODE128 |
| `development-contract.md` | Working agreement for AI-assisted development |

## Modules — `modules/`

`promotion` · `discounts` · `pricing` · `loyalty` · `franchise` · `head-office` · `licensing` ·
`erp-sync` (the ERP jobs, the connectors, how to add one) · `reporting` · `global-search` · `i18n` · `data-import` ·
`customers` · `company-information` · `general-setup` · `table-management` · `badge-permissions` · `inventory-count` ·
`decimal-quantities` · `rfid` (3.1.0: the store's RFID readers, tags and reads) · `pos-machines` (3.2.0: the POS
machines of every store) · `cash-sessions` (3.1.0: the
session tickets X and Z) · `store-orders` (3.1.1: the orders of a store to its head office, "Commandes centrale") ·
`bulk-sale` (3.1.2: "vente en vrac", the item flag and the quick quantities; the till step to come) ·
`warranties` (3.3.0: the optional Warranties page, `warranty.enabled`) ·
`communication` (3.3.0: messages to loyalty members by WhatsApp, SMS and email; steps 1 to 8d) · `communication-setup`
(3.3.0: the installer's guide: the switches, each channel's lines with an example, what to get from each provider, the
real-test checklist, what the screens mean) · `event-log` (3.4.0: the "Journal des événements", `eventlog.enabled`; step 1,
the tables, the catalogue and the helper) · `ticket-templates` (3.5.0, released 2026-11-27: "Modèles de tickets", the table `ticket_template`,
the blocks and their locks, the API, the page, the print's width, size and compact, VAT by rate) · `conventions` (3.6.0:
an organisation's members and their cards; `convention.enabled`, the tables, the API `/conventions`, its rules, rights
and events; the cards and the pages to come) · `transfer-reception` (3.6.0: "Réception transfert", a ParaFendri store
receives the ERP's transfers by scan; `transferreception.enabled`, the flow, the statuses, the refusal codes) ·
`location-stock` (3.6.0: an item's stock in every location of the ERP, read live, `locationstock.enabled`,
`GET /location-stock/{itemId}`, the till's and the Articles card's popup; ParaFendri first) ·
`pos-management-access` (3.6.0: "Gestion" from a POS machine, a responsible's visit of the admin pages from a cashier's
POS; the three `POS_MANAGEMENT_*` settings, `posManagement` in `/config`, `POST /pos-access` by password or by badge and
its refusal codes, the block after 5 refusals, the visit token, `POST /pos-access/end`, the events; back end B1 to B4
built; front F1, the identity module `src/auth/identity.js`; F2, the "Gestion" button and the "Accès à la gestion"
popup in password mode; F3, the visit's strip, "Retour à la caisse" and the route guard; F4, the automatic return
(idle, the token's end, the 30-second countdown) and the cashier's ticket kept for a reload; F5, the badge mode and
the "Badge | Mot de passe" switch; F6, the settings on the General setup page and the unsaved-work warning: the topic
is closed) · `pos-management-access-guide` (its user's guide, in French) · `exchange-guide` (3.7.0: the exchange at
the till, user's guide in French) · `sellers` (3.7.0: "Vendeurs", a seller on
each ticket line set at the till; 3.12.0, managed from the headoffice with `ownership.sellers=HEAD_OFFICE`; `seller.enabled`, `SELLER_MODE`, the table `seller`, the API `/sellers` and its
refusal codes, the cards `VND-`, `sales_line.seller_id`, the head office copies; back end B1 to B6 built, the report
B7 and the screens to come)
 ·
`cashier-change` (3.9.0: "passation de caisse", several cashiers one after the other in one session; step 4a: the drawer taken, changed and left at the till; step 4b: the held ticket's user, the badge at the login page; step 6, in progress: the count at the passation, `CASHIER_CHANGE_COUNT`; `CASHIER_CHANGE`,
the table `cashier_change`; a responsible opens the session of a POS machine; step 5: the passations shown) ·
`drawer-opening` (3.9.0: the button "Ouvrir le tiroir" of the closing, the clôture and the count at a change of cashier; `DRAWER_OPEN_BUTTON`) ·
`pending-tickets` (3.9.1: the switch "Tickets en attente", `PENDING_TICKETS_ENABLED`, on by default) ·
`cash-count` (3.11.0: the cash counted by notes and coins, `CASH_COUNT_INPUT`, `TOTAL` by default) ·
`payment-methods-head-office` (3.12.0: the payment methods set once at the head office for its stores,
shown unless `paymentmethod.enabled=false` there (3.14.0), `ownership.payment-methods=HEAD_OFFICE` at a store: the validation, the list, what a store does with it, its states, the history, the screens) ·
`sign-in` (3.12.0: the key of an installation, how long a sign-in lasts, `signin.hours`, the factory passwords, its refusals, the images' rights, the closed
addresses) ·
`api-rights` (3.12.0: the right each address that changes something needs, the one list `api-rights.txt`, `apirights.mode` LOG or REFUSE) ·
`store-settings` (3.12.0: settings of the General setup sent by the head office to its stores, shown unless
`storesettings.enabled=false` there (3.14.0): the rules, the 40 settings, the API, what a store tells) ·
`pos-variants` (3.13.0: one tile per article in the POS screen and a window of its variants, `POS_GROUP_VARIANTS`, off by default) ·
`store-company-info` (3.13.0: the company name, the logo, the matricule fiscal, the bank... of the stores sent by the head office, hidden
without `companyinfo.enabled=true` there) ·
`store-users` (3.13.0: the users and the roles of the stores managed from the headoffice, hidden without `user.enabled=true` there,
`ownership.users=HEAD_OFFICE` at a store: the rules, the first password, a switch-off with an open session, the API, the states) ·
`store-jobs` (3.14.0, in progress: the ERP jobs of the stores seen and changed from the headoffice, hidden without `storejobs.enabled=true`
there; built: what a store tells, the orders it applies or refuses, the documents waiting, the headoffice's tables, API and page, "run now") ·
`list-exports` (3.14.0: the Excel files of the headoffice's lists, tickets and returns with or without lines, vouchers, sessions, and
"Tickets avec lignes" in a store: the rules, the limit of 50,000 rows, the columns, how to add a list)

## Specs and plans

- `specs/` — client-facing specifications (`DOC_FIDELITE_POS`, `DOC_PROMOTION_POS`, `.md` + `.docx`)
- `roadmap/head-office-design.md` — the store / head office model (ownership table, the three movements)
- `roadmap/regression-checklist.md` — the scenarios replayed by hand before a merge, per installation
- `roadmap/standalone-tasks.md` — standalone backlog
- `roadmap/2.3-families-by-stock-point.md` — 2.3 analysis, not built
- `roadmap/ticket-templates.md` — 3.5.0 ticket templates: today's tickets, the agreed design, the steps
- `roadmap/conventions.md` — 3.6.0 conventions: the decisions (the reference), step 1's parts B1 to B5 and F1 to F4
- `roadmap/pos-management-access.md` — 3.6.0 "Gestion" from a POS machine: the decisions, the steps B1 to B5 and F1 to F6
- `roadmap/exchange.md` — 3.7.0 exchange (échange, ZEN, generic): the model, the decisions, step 1's parts 1a to 1e
- `roadmap/linked-promotions.md` — 3.12.0 topics 4 and 5: the linked offers ("for N of A, one of B", "A + B gives C"), the amount per piece: Zein's answers, what was built and how, what is left to decide
- `roadmap/progressive-promotion.md` — 3.12.0 topic 3: the plan (a member's or a convention's price against "buy N, get M free", the progressive promotion); built in 3.12.0, back end and front
- `roadmap/open-points.md` — gaps seen and left for later (split bill, the item cost in the till's JSON, a badge visit's
  sensitive changes)

## History — `history/`

What past steps did, kept for reference; not a description of the code of today.
- `history/head-office-plan.md` — the head office plan, steps 0 to 9 (all done)
- `history/project-sorting.md` — the code cleanup that made the projects (steps 5 to 7)

## Rule

When a module changes materially, update its file here **in the same commit**. These
files are what the next Claude session reads instead of re-scanning the codebase.
