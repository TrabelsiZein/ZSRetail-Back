# Head Office Module

**Status**: built by the head office plan, steps 0 to 9, all done (the steps and their tasks: `docs/history/head-office-plan.md`).
Since code cleanup step 6.5 the head office is its own application (`HeadOfficeApplication`, project `headoffice`, its WAR:
`docs/deploy-note.md`).

### Overview
- Two installation types, each its application and WAR since code cleanup step 6.5: a **store** sells; a **head office** manages several stores and never sells (no cashier session, no ticket).
- `node.type=STORE` or `node.type=HEAD_OFFICE`, given by the application itself (its default properties; code cleanup step 8: a file that states it is refused). Not a user role: `ADMIN`, `RESPONSIBLE`, `POS_USER` and the role tables are unchanged.
- A head office runs as its own instance with its own database, possibly on the same machine as a store.

### Installation type
- Backend: `ApplicationModeService.getNodeType()` and `isHeadOffice()`, resolved at startup by `core/config/NodeOwnership.java` (see `docs/deployment-modes.md`, "Ownership model").
- Head office only beans: `@ConditionalOnInstallation(HEAD_OFFICE)` (`core/config/Installation.java`, `HEAD_OFFICE`) reads `node.type` with the same parsing as the startup (`NodeOwnership.nodeTypeOf`: trimmed, case-insensitive, `STORE` when absent). On a store such a bean is not created, so its endpoints answer 404 (except under `/ho/**`, which answers 401 on a store: see "Store API").
- `GET /config` returns `nodeType`; the frontend store exposes the getter `appConfig/nodeType`.
- On a head office, sales go nowhere when `sales.upstream` is absent, whatever the mode flags.

**Startup checks** (the application does not start):

| Head office with | Message starts with |
|---|---|
| a `franchise.*` key, any value | Since step 9 (task 9.4a) `true` was refused; since code cleanup step 8 any value, on every installation: `Line no longer read: in the outside file <path>, franchise.customer. Remove the line: nothing reads it any more.` |
| an explicit owner `HEAD_OFFICE` (`ownership.<domain>`) | `Invalid value 'HEAD_OFFICE' for property ownership.<domain>: on a head office ... the owner cannot be HEAD_OFFICE` |
| a non-empty `sales.upstream` | `Invalid value '<value>' for property sales.upstream: a head office ... never sells` |
| `headoffice.offline-after-seconds` below 1 or not a whole number (task 1.5) | `Invalid value '<value>' for property headoffice.offline-after-seconds: a whole number of seconds, at least 1` |

An explicit owner `ERP` or `LOCAL` is accepted (for example a head office that imports items from the ERP, decision D2).

### Guards (task 1.1)
Backend:
- **No cashier session.** `CashierSessionService.openSession` and `save()` of a **new** session throw `IllegalStateException("This installation is a head office: cashier sessions cannot be opened.")`. `POST /cashier-session/open` answers 400 with that plain string (shown by `OpenSession.vue`); the generic `POST /cashier-session` answers 500 with the same string. Existing sessions are saved as before.
- Every selling endpoint that needs an open session (`process-sale`, `save-pending`, `complete-pending`, `cancel-pending`, `process-return`) is therefore refused too, with today's "No open cashier session found".
- **No cashier login.** `JWTAuthenticationFilter.successfulAuthentication`: when `isHeadOffice()` and the user's `AppRole.isPosRole` is true (the flag the login response sends as `isPosRole`), the answer is 403 `{"code":403,"msg":"This installation is a head office: cashier accounts cannot sign in here."}` and no token. `Login.vue` shows `msg`. On a store the check is not evaluated.
- The generic CRUD endpoints of `/sales-header`, `/payment`, `/sales-line`, `/return-header` and `/return-voucher`, a known gap of task 1.1, do not exist since 3.12.0 (`sign-in.md`).

Frontend: since task 1.6 a head office has only its own routes (see "Head office pages and menu"), so no POS route and no selling page exists there.
- Router guard (`src/router/index.js`), before the cashier session check: a store route redirects to its head office twin, or to the head office home. A head office never calls `/cashier-session/current`.
- `getHomeRouteForLoggedInUser` (`src/auth/utils.js`) returns the head office home (`admin-headoffice-home`) on a head office; `Login.vue` uses it instead of sending cashier roles straight to the POS. 3.13.0: only with the right of that home
  (`read:admin-headoffice-home`); without it, the first page of the user's menu, or the page that says the role gives none (`docs/frontend.md`, "the landing page").
- The six POS routes still carry `meta.pos: true` (store routes are not changed); nothing reads it since task 1.6.

### Head office pages and menu (task 1.6)
**Rule.** On a head office nothing is visible by default: a page exists there only when it is declared in `src/router/headoffice-routes.js`. A page shared with the store is never copied: its head office route points to the same component.

**Routes** (`src/router/headoffice-routes.js`, spread into the router):
- Paths start with `/headoffice`; route name and `meta.resource` are `admin-headoffice-<page>`, `meta.action` is `read`, and every route has `meta.headOffice: true`.
- A shared page names its store route in `meta.twinOf`.
- The guard step uses `installationRedirect(to)` in `src/navigation/head-office.js`, right after the login check:

| Installation | Route | Goes to |
|---|---|---|
| Head office | head office route, or a common page (`login`, `misc-not-authorized`, `error-404`, `admin-license-expired`: `HEAD_OFFICE_COMMON_ROUTES`) | itself |
| Head office | store route with a twin | the twin, params, query and hash kept (e.g. `/admin/users?userId=7` → `/headoffice/settings/users?userId=7`) |
| Head office | any other store route (POS, selling pages, reports, Head office link...) | head office home |
| Store | head office route | `home` |
| Store | Head office link page without `headoffice.url` | `home` (task 1.5, unchanged) |

- The later guard steps read `to.meta.twinOf || to.name`, so a twin follows the rules of its store route. The license exception covers the Licence twin, which holds the license upload. "Standalone only" sends data import home on a head office without `application.standalone=true`.
- Store routes and the store menu entries are unchanged. The Stores route moved from `/admin/headoffice/stores` to `/headoffice/stores`; the old address shows the 404 page. The backend API keeps `/admin/headoffice/stores`.
- `HEAD_OFFICE_HIDDEN_ROUTES` and `HEAD_OFFICE_ONLY_ROUTES` (tasks 1.1, 1.2) are gone.

**Pages on a head office today:**

| Menu | Page | Head office route | Path | Store twin (`twinOf`) |
|---|---|---|---|---|
| Home | Dashboard | `admin-headoffice-home` | `/headoffice` | `home` |
| Network | Stores | `admin-headoffice-stores` | `/headoffice/stores` | none (head office only) |
| Sales | Tickets history | `admin-headoffice-tickets` | `/headoffice/tickets` | none (head office only, task 2.5) |
| Sales | Sessions | `admin-headoffice-sessions` | `/headoffice/sessions` | none (head office only, task 2.5) |
| Sales | Returns | `admin-headoffice-returns` | `/headoffice/returns` | none (head office only, task 2.5) |
| Catalogue | Item cards (3.1.0) | `admin-headoffice-item-cards` | `/headoffice/item-cards` | none (head office only) |
| Catalogue | Items (ERP catalogue: no menu entry, redirected to Item cards, Item cards step 3) | `admin-headoffice-items` | `/headoffice/items` | `admin-item-management` |
| Catalogue | ERP items (no menu entry, always redirected to Item cards, Item cards step 3) | `admin-headoffice-nav-items` | `/headoffice/nav-items` | `admin-nav-items` (3.1.1: a redirect to Articles, grouped where items carry NAV numbers) |
| Catalogue | Families | `admin-headoffice-item-families` | `/headoffice/item-families` | `admin-item-families` |
| Catalogue | Sub-families | `admin-headoffice-item-subfamilies` | `/headoffice/item-subfamilies` | `admin-item-subfamilies` |
| Catalogue | Barcodes | `admin-headoffice-item-barcodes` | `/headoffice/item-barcodes` | `admin-item-barcodes` |
| Catalogue | Promotions | `admin-headoffice-promotions` | `/headoffice/promotions` | `admin-promotions` |
| Customers & loyalty | Customers | `admin-headoffice-customers` | `/headoffice/customers` | `admin-customers` |
| Customers & loyalty | Loyalty programs | `admin-headoffice-loyalty-programs` | `/headoffice/loyalty/programs` | `admin-loyalty-programs` |
| Customers & loyalty | Loyalty members | `admin-headoffice-loyalty-members` | `/headoffice/loyalty/members` | `admin-loyalty-members` |
| Customers & loyalty | Member functions (required to enrol a member) | `admin-headoffice-loyalty-member-functions` | `/headoffice/loyalty/member-functions` | `admin-loyalty-member-functions` |
| Customers & loyalty | Loyalty transactions (empty until step 4) | `admin-headoffice-loyalty-transactions` | `/headoffice/loyalty/transactions` | `admin-loyalty-transactions` |
| Customers & loyalty | Loyalty overspends (step 5) | `admin-headoffice-loyalty-overspends` | `/headoffice/loyalty/overspends` | none (head office only) |
| Settings | Company information (hidden when the stores' invoices come from the ERP, `meta.ownSupply`: only a head office that makes its own supply invoices reads its seller there) | `admin-headoffice-company-information` | `/headoffice/settings/company-information` | `admin-company-information` |
| Settings | Licence (status, upload, history; reached while the licence is blocked) | `admin-headoffice-license` | `/headoffice/settings/license` | `admin-license` |
| Settings | General setup | `admin-headoffice-general-setup` | `/headoffice/settings/general-setup` | `admin-general-setup` |
| Settings | Users | `admin-headoffice-users` | `/headoffice/settings/users` | `admin-users` |
| Settings | Roles | `admin-headoffice-roles` | `/headoffice/settings/roles` | `admin-roles` |
| Settings | Data import (without an ERP only) | `admin-headoffice-data-import` | `/headoffice/settings/data-import` | `admin-data-import` |
| ERP (with an ERP only, task 3.4) | ERP jobs | `admin-headoffice-erp-jobs` | `/headoffice/erp/jobs` | `admin-erp-jobs` |
| ERP (no menu link) | ERP job statistics, opened from ERP jobs; permission of ERP jobs | `admin-headoffice-erp-job-statistics` | `/headoffice/erp/jobs/statistics/:jobId?` | `erp-job-statistics` |
| ERP (with an ERP only) | ERP communications log | `admin-headoffice-erp-communications` | `/headoffice/erp/communications` | `admin-erp-communications` |
| ERP (with an ERP only) | ERP reference location | `admin-headoffice-erp-reference-location` | `/headoffice/erp/reference-location` | none (head office only) |

Each page is one route: details and edits are dialogs on the page. Every other store page is absent until its step adds it: print labels, sales prices and discounts, warranty, purchases, vendors, reports, ERP and franchise pages, and the selling pages hidden in task 1.1.

The home page is the store's `Home.vue`. On a head office its sales cards read `GET admin/headoffice/dashboard/today` (task 2.5, the copies of all stores, see "Consolidated sales API") and show Today's sales and Today's returns only, each half a row: open sessions and pending tickets are always 0 there. A store still reads `GET admin/dashboard/today` and shows its four cards. Its quick links come from the head office menu: Stores, Tickets history, Sessions, Items, Promotions, Customers, Loyalty members, Users.

The three Sales pages are described under "Consolidated sales API", "Head office pages".

**Menu** (`src/navigation/headoffice/index.js`): Home · Network · Sales · Catalogue · Customers & loyalty · ERP (only on a head office with an ERP, task 3.4) · Settings. The Sales links use the store menu's titles (Sales history, Sessions, Returns).
- Two levels only: links, and groups of links. A link names its head office route and takes the route's permission. A group has no permission of its own and shows when one of its links is allowed.
- An unknown route name throws when the module loads.
- Read on a head office only:

| Reader | Function |
|---|---|
| `VerticalNavMenu.vue`: the small-screen menu of the horizontal layout. The store filters stay for a store | `headOfficeMenu()` |
| `HorizontalNavMenu.vue` (top bar): a top-level group carries its title in `header`. The template's stub `src/navigation/horizontal/index.js` is gone | `headOfficeHorizontalMenu()` |
| `SearchBar.vue`: the menu links filtered with `$can`, instead of the store list and its legacy roles | `headOfficeSearchData()` |
| `Home.vue`: Stores, Items, Promotions, Customers, Loyalty members, Users, filtered with `$can` | `headOfficeQuickLinks()` |
| `headoffice/HeadOfficeRoles.vue` (release 2.2; the store page `RoleManagement.vue` still reads them as in 2.1.0) | `headOfficePermissionGroups()`, `headOfficePermissionTitle()` |

- Data import is left out with an ERP, the same rule as on a store.
- The store menu is still `src/navigation/vertical/index.js`; only the Network group moved out (it was hidden on a store).

**Layout.** `appConfig/fetchAppConfig` sets the layout from `nodeType` before the app is mounted: `horizontal` (menu on top) on a head office, `vertical` on a store, and also when `/config` fails.
- The horizontal wrapper `src/layouts/horizontal/LayoutHorizontal.vue` has the Navbar (language, search, user menu), the license warning banner and the API error popup.
- Arabic right to left and small screens (below 1200 px the menu is the slide-in vertical menu) work in the Vuexy template. This was checked in the browser during the inventory, with the layout switched in memory; the finished task is checked at L2 (table below).
- Shared code, used by the horizontal wrapper only for now:
  - `src/layouts/mixinApiErrorPopup.js`: listens for `show-sweetalert-error` (emitted by `jwtService`) and shows the error. It removes its listener when the layout is destroyed. Since 3.1.0 (test log I-01, I-02) it is used by both layouts (`LayoutVertical.vue`, the store, no longer has its own copy), `jwtService` emits only for an unexpected error (a 5xx or no answer; a 4xx is shown by its screen), and the message is one toast that does not block, titled `common.error`: the server's `message`, else the generic French "Une erreur est survenue. Veuillez réessayer." (`apiErrorText`), never raw JSON.
  - `src/layouts/components/LicenseWarningBanner.vue`: shown while the license status is `WARNING`.
- `LayoutVertical.vue` keeps its own copy of the license banner, unchanged, and can switch to the component at step 9.

**Navbar.** The search bar shows when the user can read the home page of the installation: `admin-headoffice-home` on a head office, `home` on a store.

**Roles page.** On a head office it lists only the head office permissions, grouped like the menu and named by the menu titles (translated), and the counters count only those. A role keeps its store permissions, which are unused there. On a store the list is as before, without any head office permission.

### Step 3 pages (frontend)
Task 3.0: `.eslintrc.js` has `no-console` off in every mode (decided 2026-10-03: the console calls of the old files stay). Proved with `npm run build` in a fresh git worktree with the ESLint cache moved aside: build complete, 186 files linted, no error.

**Promotions, on a head office** (`PromotionsManagement.vue`, shared; the head office part only when `nodeType` is `HEAD_OFFICE`):
- Form: a Stores section, component `src/views/admin/headoffice/PromotionStoresField.vue` (loaded only there): All stores (default) or Chosen stores. In the list a store whose `ownership.PROMOTIONS` is `LOCAL` shows "Owns its promotions" and cannot be checked (one already in the list can be unchecked); a store with unknown ownership shows "Ownership unknown (older version)" and can be chosen; an inactive store is marked. Chosen stores with none checked: Create / Save disabled, "Choose at least one store."
- Create: `POST /admin/headoffice/promotions` `{promotion, allStores, storeIds}`. Edit: `PUT /promotion/{id}`, then `PUT /admin/headoffice/promotions/{id}/targets` only when the stores changed.
- List: a Stores column before Status from `GET /admin/headoffice/promotions/targets`: "All stores", or "n stores" with the codes and names on hover. Stores from `GET /admin/headoffice/store-options`.

**Promotions, on a store**:
- `ownership.PROMOTIONS === 'HEAD_OFFICE'` (`/config`): consult only. No Add button; the actions column has only a view button; a click on a row opens the form read-only (title "Promotion", every field disabled through a disabled `fieldset`, only Close); a banner "Promotions are managed by the head office" above the list and in the form.
- Otherwise the page works as before, and a store without a head office renders exactly as before (no column, no listener on the rows, no badge).
- In both cases a "Head office" badge next to the code of a promotion whose `origin` is `HEAD_OFFICE`.

**Head office link page** (`HeadOfficeLinkStatus.vue`): label of the job `COPIES_DOWN` ("Copies from the head office"); the exchange log already shows `DOWN` ("From the head office"). New block "Received from the head office", only when `GET status` gives `received` (a store that pulls): Applied / Waiting / Error counts of the domain (a domain selector when there are several), the list of `GET received/{domain}` (code, name, status, reason, information, since) with a status filter, errors first; refreshed with the rest of the page.

**Stores page** (`StoresManagement.vue`): columns "Owned by the head office" (the domains whose owner is `HEAD_OFFICE`, or "Nothing") and "Sales go to" (ERP, Head office, or "Nowhere"); "Unknown (older version)" when the store reported nothing. A details button (eye) opens the table of the five domains (the store, Head office or ERP) and the sales upstreams.

**ERP pages** (task 3.4): routes with `meta.erpOnly`; the router guard sends them to the home page when `/config` gives `standalone: true`, and the menu hides the ERP group then (`ERP_ONLY` in `src/navigation/headoffice/index.js`). No store route carries `erpOnly`. The jobs, statistics and communications pages are the store pages (twins); the ERP reference location page (`src/views/admin/headoffice/ErpReferenceLocation.vue`) shows the setup order (import the locations, choose the location, enable the item imports, with links to the ERP jobs page) and the choice among the imported locations. `HEAD_OFFICE_PERMISSIONS` lists each permission once (the statistics route shares the ERP jobs permission): 23, equal to the backend list.

**Checks (2026-10-03)**: lint of the changed files in production mode and `npm run build`, both clean. Screens through Chrome, both dev backends with the step 3 code, nothing saved: head office Stores page (columns, details), promotions list and form (Stores column; Stores section; a store owning its promotions not choosable, unknown choosable, the empty list warning); store link page (a store with local promotions: no received block, no `COPIES_DOWN` job, as before); store promotions page as before; with `ownership.PROMOTIONS` set to `HEAD_OFFICE` in memory: banner, no Add, view buttons, a row opens the form read-only; the "Head office" badge; ERP route sent home in standalone mode; with ERP in memory the ERP menu group and the reference location page (its API answers 404 on `headoffice-dev`, which has no ERP). Not seen: the received block with data and the ERP pages against an ERP head office (closing prompt). After the restart with the 3.4 code a head office ADMIN must log out and in to get the three ERP permissions (abilities are built at login).

### Step 4 pages (frontend)
Frontend commits adace27 (store loyalty pages), 934e417 (link page), ece22dd (Stores page), on `feature/ho-step-4`.

**Store loyalty pages** (only when `/config` gives `ownership.LOYALTY = HEAD_OFFICE`; a store with local loyalty, or without a head office, renders as before). Shared helper `src/views/admin/holink/loyalty-network.js` (reads `GET /loyalty/network`).
- Members (`LoyaltyMembersManagement.vue`): a banner (members shared with the head office); edit and deactivate only with `canEditMembers`; adjust points hidden (step 4; step 5 brings it back with `canAdjustPoints`); the 403, 409 and 503 answers shown in the member card with a translated title. A 409 on enrol reloads the list (the network member was saved here).
- Program (`LoyaltyProgramManagement.vue`): read-only with a banner, no create, no actions.
- POS loyalty modal (`ItemSelection.vue`): a duplicate phone naming an active card offers that member (`GET /loyalty/member/by-card/{card}`); an inactive card is only named. From the step 5 backend the 409 also gives `existingCardNumber` and `existingCardActive`, so the card no longer needs to be read from the message.

**Head office link page**: the job `LOYALTY_PUSH` labelled "Loyalty to the head office"; a new block "Sent to the head office: loyalty" (`HeadOfficeLinkLoyalty.vue`), only when `GET /admin/holink/status` gives `loyalty`: the store's rights, the `PENDING` / `SENT` / `ERROR` counts of members and movements (a click picks the list), and `GET /admin/holink/loyalty/{members|movements}` with a status filter, errors first, 20 per page, refreshed with the rest of the page. The received block shows the counts of every domain received (promotions, loyalty); `LOYALTY` labelled.

**Stores page** (`StoresManagement.vue`): two switches "Can edit members" and "Can adjust points" in the store form (sent with `POST` and `PUT`) and in the details (saved at once with a `PUT` of that field; the switch goes back when the save fails). The code `HO` is refused in the form with a clear message; the backend's 400 stays the guard.

Labels in `en`, `fr`, `ar`. The step 5 pages (fresh balance at the till, spending setting, store adjustments, overspend report) come with the step 5 frontend session.

### Step 5 pages (frontend)
Frontend commits 25cd826 (till and members page), 581ce28 (link page), 0756bb0 (Stores page), 7b0c1e3 (overspend report), on `feature/ho-step-4`. Store parts only when `/config` gives `ownership.LOYALTY = HEAD_OFFICE`; a store with local loyalty, or without a head office, renders as before.

**Till** (`ItemSelection.vue`, `Payment.vue`, helper `loyalty-network.js`): when a member is selected, and when the Payment page opens with one, `GET /loyalty/member/{id}/fresh` is called without waiting: the member shows at once with the store's balance and is updated when the answer comes. `fresh` false: "Balance of the last sync" with the reason. `canRedeem` false: the points input and Apply are disabled with the reason, and points already applied are removed (also when the new balance is lower). A duplicate phone offers the card from `existingCardNumber` / `existingCardActive` (the message text only when the fields are absent).

**Members page** (`LoyaltyMembersManagement.vue`): Adjust points when `GET /loyalty/network` gives `pointsAdjustable`; its 400, 403, 409 and 503 answers shown in the member card.

**Head office link page** (`HeadOfficeLinkLoyalty.vue`): the loyalty block shows whether spending needs the head office online (`status.loyalty.redeemRequiresOnline`: Yes, No, or Unknown before the first heartbeat answer).

**Stores page** (`StoresManagement.vue`): a third switch "Spending points requires the head office online" (`redeemRequiresOnline`) in the form (`POST`, `PUT`) and in the details (saved at once), like the two loyalty rights.

**Overspend report** (head office, `src/views/admin/headoffice/LoyaltyOverspends.vue`): route `admin-headoffice-loyalty-overspends`, path `/headoffice/loyalty/overspends`, permission `read:admin-headoffice-loyalty-overspends` (24 head office permissions, as the backend), menu Customers & loyalty. `GET /admin/headoffice/loyalty/overspends` with search, store and date filters and paging; the count and points of the period from `overspends/count` above the table. Head office home: a tile with the count and points of every period, opening the page, shown with the page's permission only (the tiles go to 3 per row).

Labels in `en`, `fr`, `ar`.

**Enrol switch** (frontend 37c50a0, backend 21f1984):
- Stores page: a fourth switch "Enrolling a member requires the head office online" (`enrolRequiresOnline`) in the form (`POST`, `PUT`) and in the details (saved at once); the help text rewritten for the four switches.
- Link page, loyalty block: the setting (Yes, No, Unknown before the first heartbeat answer).
- Enrol at a store whose loyalty is owned by the head office: a 503 shows the backend text titled "Head office unreachable", in the POS loyalty modal (with "Continue without a card": the sale goes on) and in the create dialog of the members page. Local loyalty unchanged.
- Labels in `en`, `fr`, `ar`.

### Step 6 pages (frontend): head office
Frontend commits e35b381 (price lists), 5fb5c1b (Stores page), on `feature/ho-step-6`. Head office without an ERP only.

**Price lists** (`src/views/admin/headoffice/PriceLists.vue`): route `admin-headoffice-price-lists`, path `/headoffice/price-lists`, permission `read:admin-headoffice-price-lists` (25 head office permissions, as in the backend), menu Catalogue. The route carries `meta.standaloneOnly`, the inverse of `erpOnly`: the router guard sends it to the home page when `/config` gives `standalone: false`, and the menu hides it then (`STANDALONE_ONLY` in `src/navigation/headoffice/index.js`).
- Lists: `GET /admin/headoffice/price-lists`. Columns: code, name, status, line count, store count. Search and paging run in the browser. Create (code in upper case, name, active) with `POST`. Edit (name, active; the code is read-only and not sent) with `PUT /{id}`. Delete with `DELETE /{id}` after a confirmation. The 400 and 409 answers show the backend's `error` text.
- Lines, in a dialog: `GET /{id}/lines` with `search`, `page`, `size` (10). Columns: item code, item name, base price (excl. VAT), list price (excl. VAT).
  - The price is changed in place and saved on Enter or blur with `PUT /{id}/lines [{itemCode, price}]`. An invalid or refused price goes back to the saved value.
  - Add a line: the item picker of the promotions page (`GET /item/search`, active items). The price starts at the item's base price. A warning shows when the item is already on the list (its price is replaced).
  - Delete a line: `DELETE /{id}/lines/{lineId}` after a confirmation.
  - The list counts are reloaded when the dialog closes after a change.

**Stores page** (`StoresManagement.vue`): a block "Selling prices and purchases" in the form and in the details, after the loyalty switches, shown only when `/config` gives `standalone: true`.
- "Selling price list": a select of the active lists by code, plus "None (base price)".
- Switches "May change its selling prices" (`mayChangePrices`) and "Can purchase from its own suppliers" (`canPurchase`), with one help text for the three settings.
- Create: `sellingPriceListId`, `mayChangePrices` and `canPurchase` are sent with the `POST`.
- Edit: the two switches go with the `PUT`, then `PUT /admin/headoffice/stores/{id}/selling-price-list {priceListId}` only when the list changed.
- Details: each setting is saved at once (list with `selling-price-list`, switches with a `PUT` of that field). It goes back when the save fails, and the backend's text is shown.
- The own / franchise kind left the page: no column, no form field, and it is no longer sent. The backend uses `OWN` at creation and keeps the stored value on edit. The labels `kind`, `kindOwn` and `kindFranchise` were removed.

Labels in `en`, `fr`, `ar`.

**Checks**: lint of the changed files in production mode and `npm run build`, both clean before each commit. Not seen in the browser: the dev backends were down and the latest artifact predates step 6 (left for L2).

### Step 6 pages (frontend): store
Frontend commits 0928f9e, 68c027a, 32cd1be, on `feature/ho-step-6`.

**Rule.** The new behaviour exists only when `GET /config` gives `catalogueFromHeadOffice: true` (`appConfig/isCatalogueFromHeadOffice`). `ownership.CATALOGUE` is not read (since step 9 it gives the same answer: no franchise customer derives `HEAD_OFFICE` any more). Without the flag every page renders as before.

**Shared code** `src/views/admin/holink/catalogue-network.js`:
- A mixin with `catalogueFromHeadOffice`, `catalogueCanPurchase`, `catalogueMayChangePrices`, `catalogueCreateClosed` and `isHeadOfficeRecord(record)` (`origin === 'HEAD_OFFICE'`).
- `GET /catalogue/network` is read only with the flag. Until it answers, and when it fails, both rights count as off.
- `apiErrorText(error, fallback)` returns a plain-text body, else `{error}`, else `{message}`.

**Items** (`ItemManagement.vue`):
- A "Head office" badge on head office items. Such an item has View (the form read-only, with a consult-only note: no barcode, pack or image changes), the barcode list and Adjust stock. It has no Edit and no Delete.
- With `mayChangePrices`: "Change the price" (`PUT /item/{id}/own-price {unitPrice}`, not for packs) and, when the item has an own price, "Back to the head office price" (`DELETE`, after a confirmation). Without the right, neither action is shown.
- The pricing cell shows an "Own price" badge with the head office price beside it.
- Test log I-31, I-33 (2026-10-17): an item in clearance (ZEN) shows the public price struck, the price sold and the
  "Soldé" badge, the till's rule (front `clearanceShown`, `ClearancePrice.vue`). A store's own price on a clearance item
  is the price sold and keeps the struck price and the badge (the own price wins, the item stays in clearance), here
  and at the till.
- Test log I-24 (2026-10-17): the list shows "name — variant" (front `itemLabel`), as the head office lists: ticket and
  return details (`ConsolidatedSalesService`), Network stock (`HoNetworkStockService.page`) and delivery notes
  (`DeliveryDTO.Line.variantDescription`) give the head office item's `variantDescription` by code
  (`ItemVariantsByCode`, one query per page; absent when the item has none).
- The store's own items keep every action.

**Families, sub-families** (`ItemFamiliesManagement.vue`, `ItemSubFamiliesManagement.vue`):
- Badge, and an eye button that opens the form read-only (fieldset disabled, Close only).
- On a head office (`nodeType` `HEAD_OFFICE`), the code is read-only on edit. The item code already was everywhere.

**Barcodes** (`ItemBarcodes.vue`): badge. "Add product" (`/item/quick-product`) only with the purchase right. It is the only quick product creation; the POS has none.

**Without the purchase right:**
- No Add item, family, sub-family or product, with a note in the table toolbar.
- Purchases, purchase invoices and vendors stay readable, with a warning banner. Hidden: new purchase, set paid, create invoice from a purchase, new invoice, add and edit vendor.
- The new purchase page shows the banner and no Create button.

**With the purchase right:** the new purchase item picker offers only the store's own items. It reads `/item/search`, which gives `origin` for each item since backend 2c92282, and keeps the items whose origin is not `HEAD_OFFICE` (frontend e7f1556; own items hidden from the POS can be purchased again). An info banner says so.

**Data import** (`DataImport.vue`): Families, Sub-families, Items, Barcodes and Sales prices cannot be chosen, with a note. Vendors follow the purchase right.

**Head office link page** (`HeadOfficeLinkStatus.vue`):
- A block "Catalogue from the head office" when the status gives `catalogue`: the two rights (Yes, No), the number of items with an own price, and a warning when `salesPriceRowsOnHeadOfficeItems` is above 0.
- The received block labels the `CATALOGUE` domain.

**409 answers:** these APIs answer in plain text. The store layout's error popup and the page toasts show the backend text.

Labels in `en`, `fr`, `ar` (`admin.catalogueNetwork.*`, `admin.holink.catalogue.*`).

**Checks**: lint of the changed files in production mode and `npm run build`, clean before each commit. Not yet seen in the browser (L2).

### Step 7A pages (frontend): head office warehouse
Frontend commit 6208e7b, on `feature/ho-step-7a`. Head office without an ERP only.

**Supply pages.** A menu group Supply holds seven twins of the store pages: Vendors, Purchase history, New purchase, Vendor balance, Purchase invoices, Stock report, Stock movements (3.3.0: Vendor balance removed, its route and permission gone; six twins).
- Routes `admin-headoffice-vendors`, `-purchases`, `-purchase-new`, `-vendor-balance`, `-purchase-invoices`, `-stock`, `-stock-movements`, under `/headoffice/supply/...`. The permission of each is `read:<route name>`. There are 32 head office permissions, the same list as `ZZDataInitializer.HEAD_OFFICE_ADMIN_PERMISSIONS` (3.3.0: `-vendor-balance` and its permission removed with the page).
- Every route carries `meta.standaloneOnly`. The router guard sends them home when `/config` gives `standalone: false`, and the menu hides them then (`STANDALONE_ONLY`).
- The later guard steps read `twinOf`, so the store's "without an ERP only" rule for purchases and vendors applies to the twins as well.

**Links.** The pages link to each other by route name: purchase history ↔ new purchase (3.3.0: the vendors → vendor balance link went with the page). Both targets have a twin, so no link falls back to the head office home.

**Head office checks.** None of these pages needs a cashier session, a till or a location. The step 6 purchase-right check is off on a head office, so every write action is shown there.

**Stock movements.** The BL types `DELIVERY_OUT` and `DELIVERY_IN` have translated labels (`admin.reports.stockMovements.types`) in the type filter, the table, the chart and the Excel export. The other types still show their code, as before. This is the one change to a store page; the store routes and the store menu are unchanged.

Labels in `en`, `fr`, `ar` (`admin.headoffice.supplyMenu`, the two types).

**Checks:** lint of the changed files in production mode and `npm run build`, both clean. Not seen in the browser (L2).

**Not in this part:** the BL page, the network stock page and the store reception page. They wait for the backend API.

### Step 7A pages (frontend): BLs at the head office
Frontend commit 8ac5489, on `feature/ho-step-7a`. Head office without an ERP only.

**Page** `src/views/admin/headoffice/Deliveries.vue`:
- Route `admin-headoffice-deliveries`, path `/headoffice/supply/deliveries`, `meta.standaloneOnly`.
- First link of the Supply menu, permission `read:admin-headoffice-deliveries` (33 head office permissions, the same list as the backend).
- API `/admin/headoffice/deliveries`.

**List.** Number (or "Draft (no number yet)"), store, status badge (Draft, Sent, Received, Invoiced), document date, sent, received, quantities sent / received, and a "Difference" badge.
- Filters: search (number, note), store, status, date from and to (on the document date), "With a difference only".
- Paging by the API, 20 per page.

**New BL and draft edit**, in a dialog:
- Store: the active stores from `store-options`. A store that reported `ownership.SUPPLY` other than `HEAD_OFFICE` is listed but cannot be chosen.
- Date (today by default) and note.
- Lines from the item search (`/item/search`: active items, products and packs only, never the tax stamp). The head office stock is read when an item is added (`GET /item/{id}`), and from `headOfficeStock` when a draft is opened.
- A quantity above the stock is highlighted and named in a warning, without blocking the save. The same item twice is refused in the page.
- `POST` creates, `PUT /{id}` replaces the draft.

**Draft actions.** Edit, delete (after a confirmation), and validate.
- Validate asks for a confirmation: the BL gets its number, the goods leave the head office stock and the store will see it.
- A stock shortage (409) is shown as the list of short items, cut from the backend text. Any other 400 or 409 shows the backend text.

**Sent, Received, Invoiced: consult-only.**
- The detail (`GET /{id}`) shows store, status, date, sent at and by, received at and by (store clock), when the confirmation reached the head office, the note and the store's note.
- Per line: quantity sent, quantity received and the difference (received − sent, coloured).

**Print** (non-draft, from the list or the detail):
- `DeliveryNoteTemplate.vue`, written with the purchase invoice print styles and document builder (`getPurchaseInvoicePrintDocumentHtml`).
- Content: company header, number, date, store, lines with quantities sent and received (received blank until confirmed), total sent, the note, and two signature areas (sent by, received by).

Labels in `en`, `fr`, `ar` (`admin.headoffice.deliveries.*`).

**Checks**: lint of the changed files in production mode and `npm run build`, both clean. Not seen in the browser (L2).

### Step 7A pages (frontend): reception at the store
Frontend commit ef799b0, on `feature/ho-step-7a`.

**Rule.** The page exists only when `GET /config` gives `supplyFromHeadOffice: true` (`appConfig/isSupplyFromHeadOffice`). `navigation/head-office.js` lists it in `SUPPLY_ROUTES` and `SUPPLY_PERMISSIONS`:
- The router guard sends the route home without the flag. On a head office it has no twin and goes to the head office home.
- `VerticalNavMenu` removes its link without the flag.
- The Roles page lists `read:admin-holink-deliveries` ("Réception des BL", group "Paramètres & Outils") only with the flag.

Without the flag every store page renders as before.

**Page** `src/views/admin/holink/DeliveryReception.vue`, route `admin-holink-deliveries`, path `/admin/holink/deliveries`. Its menu link sits right after "Head office link". API `/admin/deliveries`.
- **List.** The BLs to receive first (all of them, up to 200), then the received ones (paged). Columns: number, document date, quantities sent / received, a "Difference" badge, and badges for items not here yet or lines whose stock waits. Received BLs also show the confirmation to the head office: Waiting to be sent, Sent, or Refused (the reason on hover).
- **Receive**, in a dialog (`GET /{id}`, then `POST /{id}/receive {note, lines: [{lineNo, quantityReceived}]}`):
  - One quantity per line, a whole number of 0 or more, defaulting to the quantity sent.
  - A line whose item is not in the store yet is flagged: its stock goes in once the item arrives.
  - A note (500 characters).
  - A quantity above the quantity sent asks for a confirmation that names the items.
  - Afterwards: the stock went up, and the confirmation goes to the head office now or as soon as it can be reached, plus how many lines still wait for their item.
  - 400 and 409 (already received) show the backend text.
- **A received BL is consult-only.** The detail shows the head office note, sent at, received at and by, the store's note, the confirmation status and its error. Per line: sent, received, difference, and "stock waits for the item".
- **Print** uses `DeliveryNoteTemplate.vue` from the head office page. Its "Deliver to" block shows only when the BL has store fields, so the store prints its own company header.

**Head office link page** (`HeadOfficeLinkStatus.vue`):
- A block "Delivery notes from the head office" when the status gives `supply`. It shows counts to receive and received, the confirmations Waiting to be sent / Sent / Refused, and a warning when `stockWaiting` is above 0. A button opens the reception page when the user has its permission.
- The job `SUPPLY_PUSH` and the received domain `SUPPLY` are labelled.

Labels in `en`, `fr`, `ar` (`admin.holink.deliveries.*`, `admin.holink.supply.*`).

**Checks:** lint of the changed files in production mode and `npm run build`, both clean. Not seen in the browser (L2).

### Step 7A pages (frontend): network stock
Frontend commit 5d7743b, on `feature/ho-step-7a`. Head office without an ERP only.

**Page** `src/views/admin/headoffice/NetworkStock.vue`:
- Route `admin-headoffice-network-stock`, path `/headoffice/supply/network-stock`, `meta.standaloneOnly`.
- Supply menu, after Stock movements. Permission `read:admin-headoffice-network-stock` (34 head office permissions, the same list as the backend).

**Tab "Head office items"** (`GET /admin/headoffice/stock`):
- One row per head office item: code, name, head office stock, then one column per store from `stores`.
- Each store header shows its code, its name, and the time of its last stock report (`lastStockAt`, head office clock), or "No report yet".
- A store that never reported the item shows "-". Below zero is red, zero is grey.
- The item code and name columns stay fixed (`stickyColumn`) while the store columns scroll sideways.

**Tab "Stores' own items"** (`GET /admin/headoffice/stock/own`): store, item code, item name, stock, read at the store (`storeTime`), received (`receivedAt`).

**Filters:**
- Search (code, name) and store (`storeId`, from `store-options`), with paging by the API, 20 rows by default.
- "Below zero only": since step 7B the page sends `belowZero=true` to the API (see "Network stock: "below zero only" through the API" below).

Labels in `en`, `fr`, `ar` (`admin.headoffice.networkStock.*`).

**Checks:** lint of the changed files in production mode and `npm run build`, both clean. Not seen in the browser (L2).

### Step 7B pages (frontend): supply prices and invoicing settings
Frontend commits b398fea (Stores page), 273aba9 (price lists), 0c513a4 (supply prices), on `feature/ho-step-7b`. Head office without an ERP only. Backend: step 7B part 1 (435ab69), "Supply prices and invoicing settings (step 7B, part 1)".

**Stores page** (`StoresManagement.vue`): a block "Invoicing of the deliveries" in the store form and in the details, after the selling prices block, shown only when `/config` gives `standalone: true` (like the selling price list). The fields are a shared component, `src/views/admin/headoffice/StoreInvoicingFields.vue`.
- Switch "Deliveries invoiced" (`deliveriesInvoiced`). The other fields show only when it is on.
- Billing legal name (200), tax number (50), billing address (500).
- Supply price: "Price list" (`supplyPriceMode` `PRICE_LIST`, the default) or "Percentage off the selling price" (`PERCENT_OFF`).
  - Price list: a select of the active lists of kind `SUPPLY`, plus "None (base supply price)".
  - Percentage: a number from 0 to 100; out of range blocks the save.
- Invoices: "One per delivery note" (`invoiceRhythm` `PER_BL`, the default) or "Grouped (made by hand)" (`GROUPED`).
- Saving. The fields go with the store's `POST` / `PUT`. With the switch off, only `deliveriesInvoiced: false` is sent and the other settings stay as they are. Blank billing fields are sent empty, which clears them.
- The supply price list goes with the `POST` at creation; afterwards `PUT /admin/headoffice/stores/{id}/supply-price-list {priceListId}`, only for an invoiced store in price list mode, when it changed.
- In the details the block is saved with its own button ("Save the invoicing"), enabled when something changed. A refusal (400) shows the backend text and reloads the stores.
- The selling price list select now offers selling lists only (a list without a kind is a selling list).

**Price lists page** (`PriceLists.vue`):
- Kind "Selling" or "Supply" chosen at creation (`POST` with `kind`), read-only on edit ("The kind cannot change once the list is created").
- A Kind column (badge) and a kind filter (All kinds, Selling, Supply), applied to the lists already loaded.
- Lines of a supply list: the help text speaks of supply prices before VAT. Since backend cee300c (frontend 4a0504c, part 2) the reference column is "Base supply price" (`basePrice` is the base supply price on a supply list, null when none), and a new line starts at the item's base supply price, read from `GET /admin/headoffice/supply-prices` by its exact code (empty when none). A selling list is unchanged: base selling price, a new line starts at it.

**Supply prices page** (`src/views/admin/headoffice/SupplyPrices.vue`):
- Route `admin-headoffice-supply-prices`, path `/headoffice/supply/supply-prices`, `meta.standaloneOnly`. Supply menu, right after Delivery notes. Permission `read:admin-headoffice-supply-prices` (35 head office permissions, the same list as the backend).
- `GET /admin/headoffice/supply-prices` with search (code, name) and paging, 20 rows by default. Columns: item code, item name, base selling price, base supply price (before VAT).
- The supply price is edited in the row; a changed row is highlighted, and a wrong value (not a number, below 0) blocks the save.
- Changes are kept across pages and searches. "Save (n)" sends them together with one `PUT` `[{itemCode, supplyPrice}]`; an empty price is sent as `null`, which deletes the base supply price. "Discard" drops them.
- All or none: on a refusal (400) nothing is saved, the backend text is shown, and the edits stay so they can be corrected.

Labels in `en`, `fr`, `ar` (`admin.headoffice.stores.invoicing.*`, `admin.headoffice.priceLists.kind*`, `admin.headoffice.supplyPrices.*`).

**Checks:** lint of the changed files in production mode and `npm run build`, both clean. Not seen in the browser (L2).

**Not in this part:** the invoices pages (step 7B parts 2 and 3). They wait for the backend API.

### Step 7B pages (frontend): supply invoices
Frontend commits 067dbf6 (invoices), d765b1d (to invoice), 51d8582 (what the stores owe), af18201 (BL page), 7bbef7f (store side), 4a0504c (supply list base price), 16fb967 (preview lines without a supply price), on `feature/ho-step-7b`. Backend 055757b and the fix cee300c. Head office pages without an ERP only (`meta.standaloneOnly`); 37 head office permissions, the same list as the backend.

**Supply invoices page** (`src/views/admin/headoffice/SupplyInvoices.vue`):
- Route `admin-headoffice-supply-invoices`, path `/headoffice/supply/supply-invoices`. Supply menu, after Supply prices. Permission `read:admin-headoffice-supply-invoices`. API `/admin/headoffice/supply-invoices`.
- Tab "Invoices": number (with its BL numbers), store and buyer, date, total before VAT, total with VAT, Paid / Unpaid badge (with the paid date).
  - Filters: store (`store-options`), payment (paid and unpaid, unpaid, paid), date from and to.
  - Paging by the API, 20 rows by default.
  - The query `storeId`, `paid` (`true` / `false`) and `invoiceId` (opens that invoice) set the page when it opens.
- Detail (`GET /{id}`): seller and buyer as the invoice recorded them, date, BLs, note, lines (`SupplyInvoiceLines.vue`: BL, code, name, quantity, unit price before VAT, VAT %, totals before and with VAT), totals (`SupplyInvoiceTotals.vue`).
- Paid: a switch with the paid date (today by default) and a note, saved with `PATCH /{id}/paid {paid, paidDate, note}`; unpaid sends `{paid: false}`.
- Print (list and detail): `SupplyInvoiceTemplate.vue`, mounted the way of the BL print with the purchase invoice print styles. It shows the seller snapshot (and the head office logo), the number, date, buyer with tax number and store code, lines by BL, totals, BL numbers and the note.
- Tab "To invoice":
  - Store: the active stores whose deliveries are invoiced (`GET /admin/headoffice/stores`, `deliveriesInvoiced`), with their invoice rhythm.
  - Its received BLs not invoiced (`GET /to-invoice?storeId=`): number, date, received, quantity received. `invoiceNote` (why the automatic invoice failed) is shown in orange. BLs are ticked one by one or all at once.
  - Date (today by default) and note.
  - "Preview" (`POST /preview {storeId, deliveryIds, invoiceDate}`) shows the lines and totals. The items without a supply price (`missingPrices`) are listed in a red alert. Since backend 01f51ca (frontend 16fb967) each BL line of such an item also comes as a preview line in its place (`missingPrice: true`: BL, item code, name, quantity, no line number and no price; outside the totals): the table shows it in red with "No supply price".
  - "Create the invoice" (`POST /` with the note) is enabled only after a preview of the current choice and date with no price missing; changing the BLs or the date drops the preview. The new invoice then opens.
  - Every 400 and 409 shows the backend text: the BLs, the store setting, a percentage missing, nothing received, a date in the future or before the last invoice.

**What the stores owe** (`src/views/admin/headoffice/StoreBalances.vue`):
- Route `admin-headoffice-store-balances`, path `/headoffice/supply/store-balances`, Supply menu after Supply invoices, permission `read:admin-headoffice-store-balances`.
- `GET /admin/headoffice/supply-invoices/balances`: one row per store with an invoice: invoices, total, paid, unpaid (with the number of unpaid invoices), amounts with VAT, and the unpaid total above the table.
- A click on a row opens the supply invoices page filtered on that store, unpaid.

**BL page** (`Deliveries.vue`): the `INVOICED` status is labelled (Invoiced, Facturé, مفوتر). The invoice number (`invoiceNumber`) is shown under the status in the list and in the detail, as a link to the supply invoices page opened on that invoice (`invoiceId`). Without an invoice, `invoiceNote` is shown as "Not invoiced automatically" (on hover in the list, in full in the detail).

**Store side**, only when `/config` gives `supplyFromHeadOffice: true` (without it the pages render as before):
- Purchase invoices (`PurchaseInvoiceManagement.vue`): a "Head office" badge on the invoices whose vendor code is `HEAD_OFFICE`, in the list and the detail. The page has no edit or delete on an invoice, so they stay consult-only; their notes give the BL numbers.
- Vendors (`VendorManagement.vue`): the `HEAD_OFFICE` vendor is marked "Head office" and has no edit button (the API answers 409).
- BL reception (`DeliveryReception.vue`, a page that exists only with the flag): "Invoiced by the head office: <number>" under each received BL and in its detail.

Labels in `en`, `fr`, `ar` (`admin.headoffice.supplyInvoices.*`, `admin.headoffice.storeBalances.*`, `admin.headoffice.deliveries.notInvoiced`, `admin.holink.deliveries.invoice`).

**Checks:** lint of the changed files in production mode and `npm run build`, both clean before each commit. Not seen in the browser (L2).

### Network stock: "below zero only" through the API
Frontend commit d7a60a5, on `feature/ho-step-7b`. Backend a8dc85b.

The network stock page (`NetworkStock.vue`, step 7A) sends `belowZero=true` to `GET /admin/headoffice/stock` and `GET /admin/headoffice/stock/own` when "Below zero only" is on, together with the search, the store and the paging.
- Head office items: an item whose stock is below zero at the head office, or in the store chosen, or in any active store when no store is chosen.
- Stores' own items: an item whose stock is below zero.

The page no longer reads up to 25 pages of 200 rows to filter them itself, and the note "Below zero among the first 5,000 items only" and its label are gone. The help text under the tabs stays.

**Checks:** lint of the changed file in production mode and `npm run build`, both clean. Not seen in the browser (L2).

### Add a page to the head office
1. **Shared page** (the same data as on the store): add a route to `src/router/headoffice-routes.js` with path `/headoffice/<...>`, name and `meta.resource` `admin-headoffice-<page>`, `meta.action: 'read'`, `meta.headOffice: true`, `meta.requiresAuth: true`, the store page's component, and `meta.twinOf` set to the store route name. Do not modify the store page, its store route or the store menu.
   **Head office only page** (different data): put the component under `src/views/admin/headoffice/` and add the route the same way, without `twinOf`.
2. Add one link to `src/navigation/headoffice/index.js`, in the right group. The link names the route and gives the title key and the icon; the permission comes from the route. The Roles page takes its group and label from this link.
3. Add the permission `read:admin-headoffice-<page>` to `ZZDataInitializer.HEAD_OFFICE_ADMIN_PERMISSIONS` and to the expected list in `ZZDataInitializerRolesTest`. At the next start a head office's ADMIN role receives it; nothing is ticked by hand.
4. Add any new title key to `en`, `fr` and `ar`.
5. If the store page navigates by route name to another store page, that page needs a twin too; otherwise the link goes to the head office home. A hard-coded path is listed in the task's inventory (only `to="/"` today, which reaches the home twin).
6. Update the table above.

### Seed on a new database
- `ZZDataInitializer.initUsers` (runs only when the user table is empty): on a head office only the `admin` account is created; the default responsible and cashier accounts are not. The three roles are still created. On a store the seed is unchanged. Existing users are never deleted.
- Everything else is seeded as on a store without an ERP (payment methods, General Setup keys, passenger customer, tax stamp item, company info, `APP_VERSION`).
- Roles (`ensureDefaultRoles`): on a head office the ADMIN role is created with today's permissions plus `HEAD_OFFICE_ADMIN_PERMISSIONS`, one `read:admin-headoffice-<page>` per head office route (task 1.6; the same list as `src/router/headoffice-routes.js`).
- At every start a head office gives its existing ADMIN role any head office permission it lacks (`addMissingHeadOfficePermissions`). Nothing is removed, and the role is saved only when one was missing. RESPONSIBLE and POS_USER are never changed.
- On a store the three roles are created exactly as before, and an existing role is never changed.
- `read:admin-headoffice` (the Network menu permission of tasks 1.2 to 1.5) is no longer seeded or listed. It stays in older databases, unused.

### Stores list (task 1.2)
The head office keeps one record per store; a store's API key (task 1.3) identifies it on `/ho/**`.

**Data**: entity `headoffice/model/Store`, table `ho_store` (prefix `ho_`: head office tables are recognisable in a store database, where they exist through `ddl-auto` and stay empty). No `update.sql`: Hibernate creates the table and its unique index.

| Field | Rule |
|---|---|
| `code` | Required, unique. The store's `DEFAULT_LOCATION` value, saved trimmed and uppercase, compared without regard to case. Cannot be changed after creation |
| `name` | Required, trimmed |
| `kind` | `OWN` (default) or `FRANCHISE` (enum `StoreKind`) |
| `active` | From `_BaseEntity`, default true. An inactive store's key is refused |
| `canEditMembers`, `canAdjustPoints` | Step 4, loyalty rights of the store (`can_edit_members`, `can_adjust_points`). False on create unless sent; `PUT` applies each when sent and leaves it otherwise (no default in the entity, so a `PUT` without them never resets them); null in a row made before step 4, read as false. Sent to the store with each heartbeat answer and enforced by the head office (see "Shared loyalty (step 4)") |
| `redeemRequiresOnline` | Step 5 (`redeem_requires_online`), same rules as the two rights (false on create unless sent, kept by a `PUT` without it, null read as false). True: the store spends points only with a balance refreshed from the head office in the last 2 minutes. Sent with each heartbeat answer |
| `enrolRequiresOnline` | Enrol switch (decided 2026-10-04, `enrol_requires_online`), same rules (false on create unless sent, kept by a `PUT` without it, null read as false). True: the store enrols a member only when the head office answers the phone check of that enrol (503 otherwise). Sent with each heartbeat answer |
| `conventionRequiresOnline` | 3.6.0, conventions step 6, S1 (`convention_requires_online`, db/3.6.0), same rules (false on create unless sent, kept by a `PUT` without it, null read as false). True: at the store, a convention with at least one limit gives its price only with a current answer of the head office on the card; otherwise public prices (limit code `HEAD_OFFICE_UNREACHABLE`), the sale goes through. Sent last in each heartbeat answer; the store saves it in `hol_link_right` (`docs/modules/conventions.md`, "The 'online only' switch") |
| `foreignReturns` | 3.7.0, exchange step 2, part 2a (`foreign_returns`, db/3.7.0 section `ho-foreign-returns`), same rules (false on create unless sent, kept by a `PUT` without it, null read as false). "Participe aux échanges inter-magasins": the store accepts for exchange the tickets of the other stores taking part and protects its own (parts 2c and 2d; part 2a carries the switch only). Sent last in each heartbeat answer; the store saves it in `hol_link_right` (code `FOREIGN_RETURNS`, `ForeignReturns`, every linked store) and `GET /config` answers it as `foreignReturnsEnabled`. The Stores page warns when the store's version is older than 3.7.0 or unknown (it ignores the switch) (`docs/roadmap/exchange.md`) |
| `foreignVouchers` | 3.7.0, exchange step 3, part 3a (`foreign_vouchers`, db/3.7.0 section `ho-foreign-vouchers`), same rules (false on create unless sent, kept by a `PUT` without it, null read as false). "Accepte les bons des autres magasins": the store's new vouchers are numbered with its store code (part 3b, `VOU-<store code>-<yyyyMM>-<NNNNNN>`); from parts 3c to 3f it accepts the vouchers of the other stores taking part, the head office checking and holding each use. Independent of `foreignReturns`. Sent with each heartbeat answer (`foreignVouchers`), saved at the store in `hol_link_right` (`FOREIGN_VOUCHERS`) |
| `sellingPriceListId` | Step 6, task 6.4 (`selling_price_list_id`): the store's selling price list (`ho_price_list.id`), null = the base price. Accepted by `POST` (an unknown or inactive list: 400); the generic `PUT` ignores it: it is changed with `PUT /{id}/selling-price-list` (below), which sends the items of the old and the new list to this store again. Never sent to the store (it receives one price per item). Only on a head office without an ERP (elsewhere a list is refused with 400) |
| `mayChangePrices` | Step 6, task 6.5 (`may_change_prices`), same rules as the loyalty switches (false on create unless sent, kept by a `PUT` without it, null read as false). True: the store may put its own selling price on a head office item and keeps it across the pulls. Sent with each heartbeat answer |
| `canPurchase` | Step 6, task 6.6 (`can_purchase`), same rules. True: a store whose catalogue is the head office's may purchase from its own suppliers and create its own items. Sent with each heartbeat answer |
| `managesTicketTemplates` | 3.5.0, ticket templates step 5 (`manages_ticket_templates`, db/3.5.0), same rules (false on create unless sent, kept by a `PUT` without it, null read as false). "Le headoffice gère les modèles de tickets": the store takes the head office's ticket templates (copies down `TICKET_TEMPLATES`, below) and cannot change them. Not an `ownership.<x>` line: a switch per store, some on and others off under one head office. Sent with each heartbeat answer (`ticketTemplatesManaged`) |
| `lastContact`, `appVersion` | Null until the first heartbeat. Written only by `POST /ho/heartbeat` (task 1.4): head office clock; version trimmed, blank gives null, cut to 255 characters (`Store.APP_VERSION_LENGTH`). `/ho/ping` does not write them. Read-only in JSON, never taken from the admin API |
| `webAddress` | 3.10.0 (`web_address`, db/3.10.0 section `ho-store-address`): "Adresse du magasin", optional; see "Open a store" below |
| `apiKeyHash` | SHA-256 (hex) of the API key. Never serialized (`@JsonIgnore`), never in `toString`, never logged |

**API**: `StoreAPI`, `/admin/headoffice/stores` (JWT, like the other admin APIs; outside `/ho/**`). The service and the API carry `@ConditionalOnInstallation(HEAD_OFFICE)`: on a store these URLs answer 404.

| Request | Answer |
|---|---|
| `GET /`, `GET /{id}` | The store's JSON as before (no hash) plus `status` and `secondsSinceContact` (task 1.5, see "Status" below); `GET /{id}` 404 when unknown |
| `POST /` `{code, name, kind, active, canEditMembers, canAdjustPoints}` | 201 `{store, apiKey}`. 400 when code or name is missing, and (step 4) for the code `HO`, kept for the head office's own loyalty cards `LYL-HO-...`: `The code HO is kept for the head office's own loyalty cards (LYL-HO-...): choose another code.`; 409 when the code exists. `lastContact`, `appVersion` and any hash sent are ignored |
| `PUT /{id}` with `canEditMembers`, `canAdjustPoints` (step 4) | Each applied when sent, kept when absent |
| `PUT /{id}` | Applies `name`, `kind`, `active` (each when sent). 400 when the code differs from the stored one |
| `PUT /{id}` with `mayChangePrices`, `canPurchase` (step 6) | Each applied when sent, kept when absent; `sellingPriceListId` is ignored here |
| `PUT /{id}/selling-price-list` (step 6) | Body `{"priceListId": 3}`, or `{"priceListId": null}` for none. 200 the store; 400 for an unknown or inactive list, a value that is not a number, or on a head office with an ERP; 404 unknown store. The items of the old and the new list are recorded for this store only, in the same transaction |
| `POST /{id}/regenerate-key` | 200 `{store, apiKey}`; the old key stops working at once |
| `DELETE /{id}` | 204 before the first contact; 409 "This store has already contacted the head office: deactivate it instead." afterwards |

**Open a store** (3.10.0, ZEN: the head office's IT team manages 34 stores from one place):
- "Adresse du magasin" (`webAddress`) is typed in the store's form. Trimmed; a `PUT` without it keeps it, a blank clears it; at most 255 characters. Refused with a 400 when it is not `http://` or `https://` followed by a server's name or IP address (a space or a login in the address is refused too). The page checks the same rule before the save (`store-address.js`).
- **The address must be reachable from the PCs of the head office's users**: the browser opens it, not the head office's server. `http://localhost` or `http://127.0.0.1` only opens a store on the user's own PC.
- With an address, "Ouvrir le magasin" on the store's row and in its details opens it in a new tab; without one there is no button (a franchise store that cannot be reached).
- Only a link: the user signs in on the store as usual. The store neither sends nor receives the address, and the head office never calls it.
- No right of its own: who has the Stores page (`read:admin-headoffice-stores`) edits the address and uses the button.
- No event: the head office has no event log (`eventlog.enabled=true` stops its start). The store's own Journal records the sign-in (who, when, from which address) where `eventlog.enabled=true`.

**API key**: generated by the server with `SecureRandom`, 32 bytes, URL-safe Base64 without padding (43 characters). Returned only by the creation and by regenerate-key, stored only as its SHA-256 hash. The page shows it once, with a copy button; it goes in the store's settings (`headoffice.api-key`, see "Connect a store"). A lost key is replaced with regenerate-key.

**Key check**: `StoreService.check(code, key)` returns a `KeyCheck`: the outcome `ACCEPTED`, `UNKNOWN_STORE`, `WRONG_KEY` or `INACTIVE_STORE`, and the store when accepted. The code is trimmed and compared without regard to case; the key's hash is compared with `MessageDigest.isEqual` (constant time). An unknown code is compared against a fixed hash too, so the answer time does not tell which codes exist. An inactive store is reported as such only when its key is right (otherwise `WRONG_KEY`). `authenticate(code, key)` keeps its contract (the accepted store, or empty) and uses `check`.

**Status** (task 1.5): computed by `StoreService.statusOf` on each read, with the head office clock; never stored (no column).

| `status` | When |
|---|---|
| `INACTIVE` | `active` is false, whatever the last contact |
| `NEVER` | active, no `lastContact` |
| `ONLINE` | active, `lastContact` no older than `headoffice.offline-after-seconds` (exactly at the threshold is still ONLINE) |
| `OFFLINE` | active, `lastContact` older than the threshold |

- `headoffice.offline-after-seconds`: head office setting, default `540` since 2.2.2 (three missed heartbeats at the store's default 3 min; `180` before, with 60 s). Below 1 or not a whole number: the head office does not start.
- `headoffice.voucher-issuer-offline-after-seconds`: head office setting, default `360` (3.7.0, exchange part 3c: two missed heartbeats at the store's default 3 min): beyond it without a heartbeat, a store's vouchers are refused in the other stores (`FOREIGN_VOUCHER_STORE_OFFLINE`); never its own.
- `headoffice.voucher-hold-unconfirmed-after-hours`: head office setting, default `24` (3.7.0, exchange part 3f): a voucher hold still `HOLD` after it is listed by `GET /admin/headoffice/voucher-holds/unconfirmed`; nothing is released automatically.
- `secondsSinceContact`: whole seconds since `lastContact`, same clock, never negative; null before the first contact. The page shows "x min ago" from it, so a browser with a wrong clock does not contradict the badge.
- The list item is `StoreListItemDTO`: the `Store` with `@JsonUnwrapped` (same fields as before, the hash still out), then the two values. `StoreAPI` overrides `getAll` and `getById`; create, update, regenerate-key answer as before.

**Frontend**: page `src/views/admin/headoffice/StoresManagement.vue`, route `admin-headoffice-stores` (`/headoffice/stores` since task 1.6, `meta.resource` checked by CASL), menu group **Network** → **Stores** of the head office menu.
- Columns: code, name, kind, status, last contact, version. Status is the computed badge (ONLINE green, OFFLINE red, NEVER light grey, INACTIVE dark; `store-status.js`); last contact shows the date and time and "x min ago" under it (task 1.5). The list refreshes silently every 30 s while the page is open (no spinner, no toast; a load in progress is not doubled), stopped when the page is left. Actions: create, edit (code read-only), deactivate / activate, regenerate key (with confirmation), delete (shown only while `lastContact` is empty).
- After create or regenerate, a dialog shows the key once, with a copy button (Clipboard API on HTTPS or localhost, otherwise copy from the selected field: plain HTTP on the LAN has no Clipboard API) and the warning that it cannot be shown again.
- 3.14.0, the card "Filtres" (`store-filters.js`, done in the page): the search (code, name), the status, the version the stores reported (one, or "older than
  the headoffice"), and "À vérifier": a list sent and not received or refused, a setting or company information the store waits for or refused, or its
  catalogue stopped; a setting received then changed by the store is not. The orders of the ERP jobs are not in it (`store-jobs.md`, their own page).
  The card says how many stores are shown out of all.
- On a store: the route is redirected to `home` like every head office route, the store menu has no Network group, and the Roles page lists no head office permission (task 1.6, "Head office pages and menu").
- Permissions: ADMIN only, by default. Since task 1.6 a head office tops up its ADMIN role at startup (see "Seed on a new database"), also for a database created before; log out and in afterwards (abilities are built at login).

### Store API `/ho/**` (task 1.3)
Store-to-head-office calls, server to server: no user, no JWT, no CORS. The store sends its code and key on every call.

**Headers**: `X-Store-Code` (the store's code; trimmed, any case) and `X-Store-Key` (the key shown once on the Stores page).

**Security chain**: `headoffice/security/HeadOfficeApiSecurityConfig`, a Spring Security chain of its own for `/ho/**`, `@Order(0)`, before the main `SecurityConfig` (order 1), which is unchanged for every other path (login, `/franchise/**` and the rest answer as before).
- Stateless, CSRF off (`POST /ho/heartbeat`).
- No JWT filter in it: a user token never opens `/ho/**`. The main chain ignores the two store headers: a store key opens nothing outside `/ho/**`.
- Every request needs the authority `HO_STORE`, which only the filter gives: `/ho/**` fails closed.
- The chain exists on both installation types (no condition). On a store the filter does not exist, so `/ho/**` answers 401 to everyone.

**Filter**: `headoffice/security/StoreApiKeyFilter`, head office only (`@ConditionalOnInstallation(HEAD_OFFICE)`). It runs in that chain only: its servlet registration is disabled (`FilterRegistrationBean`, head office only), and it skips any path not starting with `/ho/`. It calls `StoreService.check`.
- Accepted: a fresh security context with the `Store` as principal (`PreAuthenticatedAuthenticationToken`, authority `HO_STORE`). A user token sent on the same request is dropped. Controllers read the store with `@AuthenticationPrincipal Store store`.
- **Controllers answer DTOs only, never the `Store` principal** (it carries the key hash). The principal is detached: changes go through the repository by id, never by saving the principal.
- After the key check comes the license filter (402 below), then the endpoint.

| Case | Answer |
|---|---|
| Header missing or blank, unknown store, wrong key, inactive store | 401 `{"code":401,"msg":"Invalid store credentials."}`, `application/json;charset=UTF-8`, the same for all four |
| Valid key, head office license missing, expired or refused | 402 `{"licenseError":true,"status":"MISSING"}` (or another status of `licensing.md`), from `LicenseFilter`. The store shows it as `REFUSED`, "the head office has no valid license": the head office is reachable and the key is good, but the head office license is not valid |
| Valid key and license | the endpoint's answer |
| Any `/ho/**` on a store installation | 401, same body, with or without a user token |

**Log** (head office, WARN, one line per refusal): `Head office: /ho request refused (<reason>) for store '<code>' from <remote address> on <path>`, reason `missing header`, `unknown store`, `wrong key` or `inactive store`. Code and path come from the caller: control characters removed, cut to 100 characters. The key is never logged. Accepted calls are not logged.

**`GET /ho/ping`** (`HeadOfficePingAPI`, head office only): `{"storeCode":"RS01","serverTime":"2026-10-02T23:15:04.123+01:00"}` (`HeadOfficePingDTO`; ISO-8601 with milliseconds and offset, `Z` at UTC). Writes nothing: `lastContact` and `appVersion` are the heartbeat's job (task 1.4).

**`POST /ho/heartbeat`** (`HeadOfficeHeartbeatAPI`, head office only, task 1.4): body `{"appVersion":"1.12.0"}` (`HeadOfficeHeartbeatDTO`; a missing body counts as no version). Sets `lastContact` (head office clock) and `appVersion` on the calling store through `StoreService.recordContact`, by id with a two-column update (`StoreRepository.updateContact`): the principal is never saved, and `apiKeyHash`, `code`, `name`, `kind`, `active` and `updatedAt` are not touched. Answers like `/ho/ping`: `{"storeCode":"RS01","serverTime":"..."}`, the same instant as `lastContact`. Step 4: the answer (`HeadOfficeHeartbeatAnswerDTO`, a `HeadOfficePingDTO` with two more fields) also carries the store's loyalty rights, `{"storeCode":"RS01","serverTime":"...","canEditMembers":false,"canAdjustPoints":false,"redeemRequiresOnline":false,"enrolRequiresOnline":false}` (null in the row: false; step 5 added `redeemRequiresOnline`, the enrol switch `enrolRequiresOnline`; step 6 `mayChangePrices` and `canPurchase`; 3.5.0 `ticketTemplatesManaged`, last); a store of an older version reads the first two fields only. `GET /ho/ping` keeps its two fields. The store side is described under "Head office link".

**What each store owns** (task 3.6): with each heartbeat the store also sends `ownership` (every `DataDomain` to its `DataOwner`, as `GET /config` gives it) and `salesUpstreams` (empty list = nowhere), e.g. `{"appVersion":"2.1.0","ownership":{"CATALOGUE":"ERP","CUSTOMERS":"ERP","PROMOTIONS":"HEAD_OFFICE","LOYALTY":"LOCAL","SUPPLY":"ERP"},"salesUpstreams":["ERP","HEAD_OFFICE"]}` (`HeadOfficeClient.heartbeatBody`, from `ApplicationModeService`). The head office saves them in the same two-column update, now eight columns (`StoreRepository.updateContact`): `ho_store.owner_catalogue`, `owner_customers`, `owner_promotions`, `owner_loyalty`, `owner_supply` (`VARCHAR(20)`) and `sales_upstreams` (`VARCHAR(50)`, names comma-separated in enum order, `""` = nowhere). Lenient: keys and values trimmed, any case; an owner its domain does not allow, or a value it cannot read, is saved as null; unknown upstream names are dropped; the heartbeat is never refused for them. A heartbeat without these fields (a store of an older version, or no body) saves null everywhere: **unknown**, also after an earlier report. Never read from the admin API. **3.10.0**: the heartbeat also sends `loyaltyEnabled` (the store's `LOYALTY_ENABLED`; left out when it cannot be read), saved in `ho_store.loyalty_enabled` (`bit`, null: never said); a heartbeat without it keeps the last value. Version, loyalty owner and this switch decide whether the store receives the promotions for loyalty members (`docs/modules/promotion.md`, "The copy to the stores (B5)").

JSON (`Store`, so the stores list and `GET /admin/headoffice/stores/{id}`): `ownership` `{"CATALOGUE":"ERP",...,"SUPPLY":null}` in `DataDomain` order, null when unknown; `salesUpstreams` `["ERP","HEAD_OFFICE"]`, `[]` for nowhere, null when unknown. The columns themselves are not in the JSON; both fields are ignored when a client sends them back. Also in `GET /admin/headoffice/store-options` (`ownership`) and in the `stores` of `GET /admin/headoffice/promotions/{id}/targets`. A store whose `PROMOTIONS` owner is `LOCAL` owns its promotions and never pulls them: the targets API still accepts it (the report can be late), the page marks it. 3.11.0 `promotionExtraIgnored` (computed, in the stores list, `GET /admin/headoffice/stores/{id}` and `store-options`): true when its `PROMOTIONS` owner is `HEAD_OFFICE` and its version is before 3.11.0: it receives its promotions without their "Remise supplémentaire".

**L2 checks** (pair on this PC, license valid on both, a store `RS01` created on the head office's Stores page):

| Request | Head office (888) | Store (444) |
|---|---|---|
| `GET /ho/ping`, no header | 401 | 401 |
| `GET /ho/ping`, `RS01` + its key | 200 `{storeCode, serverTime}` | 401 |
| `GET /ho/ping`, wrong key / unknown code / `RS01` deactivated | 401, WARN line with the reason | — |
| `GET /ho/ping`, admin JWT only | 401 | 401 |
| `GET /admin/headoffice/stores`, `RS01` + its key, no JWT | 403 (main chain, as before) | 403 |
| `POST /login` as admin | 200 with token, as before | 200 with token, as before |

### Head office link: the store side (task 1.4)
A store with `headoffice.url` set sends a heartbeat to its head office. Store-side code: package `com.digithink.zsretail.holink` (`client`, `dto`, `enumeration`, `service`, `scheduler`); the head office side stays in `headoffice`.

**Settings** (the store's properties file):

| Key | Rule |
|---|---|
| `headoffice.url` | Head office base URL including the context path, e.g. `http://localhost:888/zsretail/api`; trailing slashes are tolerated. Absent or blank: no link. None of the link beans exists (`@ConditionalOnInstallation(LINKED_TO_HEAD_OFFICE)`, `core/config/Installation.LINKED_TO_HEAD_OFFICE`, which reads the key like the startup: `NodeOwnership.isHeadOfficeLinkSet`) and the store behaves as before |
| `headoffice.api-key` | The key shown once on the head office Stores page; trimmed; sent in `X-Store-Key`; never written in a log line |
| `headoffice.heartbeat-interval-seconds` | Default `60` |
| `headoffice.copies-down.read-timeout-seconds` | 3.1.0: the read timeout of the pull of copies down (`COPIES_DOWN`), in seconds, default `60` (0 or less: 60). Connect stays 5 s; the heartbeat and the pushes keep their 10 s read timeout |

**Startup checks** (the store does not start), only when `headoffice.url` is set, in `NodeOwnership.resolve` next to the head office checks:

| Store with | Message starts with |
|---|---|
| `node.type=HEAD_OFFICE` | `Invalid combination: node.type=HEAD_OFFICE with headoffice.url set` |
| `headoffice.api-key` missing or blank | `Missing value for property headoffice.api-key: required when headoffice.url is set` |
| `headoffice.heartbeat-interval-seconds` below 1 or not a whole number | `Invalid value '<value>' for property headoffice.heartbeat-interval-seconds` |
| `headoffice.sales-push.from-date` not a `yyyy-MM-dd` date (task 2.1) | `Invalid value '<value>' for property headoffice.sales-push.from-date` |
| `headoffice.sales-push.batch-size` outside 1..1000 or not a whole number (task 2.4) | `Invalid value '<value>' for property headoffice.sales-push.batch-size` |
| `headoffice.sales-push.interval-seconds` below 1 or not a whole number (task 2.4) | `Invalid value '<value>' for property headoffice.sales-push.interval-seconds` |
| `headoffice.log-retention-days` below 1 or not a whole number (task 2.6) | `Invalid value '<value>' for property headoffice.log-retention-days` |
| `headoffice.pull.interval-seconds` below 1 or not a whole number (task 3.1) | `Invalid value '<value>' for property headoffice.pull.interval-seconds` |
| `headoffice.loyalty-push.interval-seconds` below 1 or not a whole number (step 4) | `Invalid value '<value>' for property headoffice.loyalty-push.interval-seconds` |
| `headoffice.supply-push.interval-seconds` below 1 or not a whole number (step 7A) | `Invalid value '<value>' for property headoffice.supply-push.interval-seconds` |

And whether the URL is set or not (task 2.4, decision 4): a store whose explicit `sales.upstream` includes `HEAD_OFFICE` without `headoffice.url` does not start (`Missing value for property headoffice.url: required when sales.upstream includes HEAD_OFFICE ('<value>')`). Only an explicit value is checked: the franchise customer profile derives `HEAD_OFFICE` for its legacy push and has no `headoffice.url`, and it starts as before. A head office with a non-empty `sales.upstream` keeps its own message (step 1).

Without the URL these keys are not checked. The URL scheme is not checked: HTTP is accepted inside the tunnel (decision D1).

**Heartbeat**: `HeadOfficeClient.heartbeat()` sends `POST <url>/ho/heartbeat` with `{"appVersion": "<app.version>"}` (the pom version, same source as `AppVersionGuard`) and two headers: `X-Store-Code` = `DEFAULT_LOCATION` from the general setup (read at each call and trimmed, so a change needs no restart) and `X-Store-Key`. It uses its own `RestTemplate` on Apache HttpClient, not the shared bean: connect 5 s, read 10 s. Since 3.14.0 the body also has the memory of the store's Tomcat and, for a head office that asks for them, its ERP jobs (`store-jobs.md`). The client never throws:

| State (`HeadOfficeLinkState`) | When | Message |
|---|---|---|
| `PENDING` | No heartbeat yet since the start | `no heartbeat yet` |
| `ONLINE` | 200 with a readable body | none; the head office `serverTime` is kept |
| `REFUSED` | 401 | `store code or key refused by the head office` |
| `REFUSED` | 402 | `the head office has no valid license` |
| `REFUSED` | 3.1.1, the heartbeat only: 409 with an `{"error"}` text (a head office that supplies no store, for a store with `ownership.supply=HEAD_OFFICE`) | the head office's text, e.g. `This head office supplies no store (headoffice.supply.source=NONE), ...` |
| `ERROR` | Any other status, other 2xx and 3xx included | `unexpected answer from the head office: HTTP <code>` |
| `ERROR` | 200 whose body cannot be read (HTML, broken JSON, empty) | `unreadable answer from the head office (...)` |
| `ERROR` | `DEFAULT_LOCATION` cannot be read (database) | `DEFAULT_LOCATION could not be read (...)`; no call |
| `OFFLINE` | Connection error, unknown host, timeout | `head office unreachable (<cause>)` |
| `TIMEOUT` | 3.1.0, the pull of copies down only: connected, no answer within `headoffice.copies-down.read-timeout-seconds` (a read timeout; a connect timeout stays `OFFLINE`). The heartbeat never gives it | `head office answered too slowly (read timeout 60 s)` |
| `NOT_CONFIGURED` | `DEFAULT_LOCATION` empty | no call is made |

**Status**: `HeadOfficeLinkStatus`, in memory only (no table; `PENDING` again after a restart): state, last attempt and last success (store clock), last message, head office `serverTime` of the last success. A failure keeps the last success. Shown on the store's "Head office link" page (task 1.5, below).

**Thread**: since task 2.6 the heartbeat is the job `HEARTBEAT` (`store/holink/scheduler/HeartbeatJob`), run by `LinkJobScheduler` (see "Head office link: jobs and exchange log"): first heartbeat 15 s after the start, then every frequency (saved from the page, or `headoffice.heartbeat-interval-seconds`), counted from the end of the previous call. It runs on its own thread `ho-link-1`, not with `@Scheduled`: Spring Boot's default scheduler has one thread (`scheduling-1`) shared by `ErpSyncScheduler` and `FranchiseSalesPushScheduler`, so a call blocked up to 15 s would delay them, and a long ERP job would hold the heartbeat back. The thread pool is deliberately not a bean: a `TaskScheduler` bean would replace Spring Boot's default one and move the existing jobs onto it. Only this thread calls the head office; no request, sale or session waits for it. Exception since step 4, with loyalty owned by the head office: the live questions of enrolling (phone check) and of a member change are made from the user's request thread, on their own `RestTemplate` with short timeouts (connect 2 s, read 3 s); a sale never waits for the head office. Every job of the link (the sales push since task 2.4) runs on the same thread, so they never run at the same time.

**Log** (store): one INFO line at start for all the jobs (`Head office link: jobs on ho-link-1: HEARTBEAT every 60 s, SALES_PUSH every 60 s`), one INFO line per state change (e.g. `Head office link: ONLINE -> OFFLINE (head office unreachable (ConnectException: Connection refused))`), DEBUG while the state stays the same. The key is never written in a log line.

### Head office link page: the store side (task 1.5)
**API**: `HeadOfficeLinkAPI`, `/admin/holink` (JWT, like the other admin APIs), `@ConditionalOnInstallation(LINKED_TO_HEAD_OFFICE)`: without `headoffice.url` (and on a head office) these URLs answer 404. Nothing in the selling path calls them.

| Request | Answer (`HeadOfficeLinkStatusDTO`) |
|---|---|
| `GET /status` | `{state, message, lastAttempt, lastSuccess, serverTime, headOfficeUrl, storeCode, intervalSeconds, pendingCount, sentCount, errorCount}`: the in-memory status, the URL without trailing slashes, `DEFAULT_LOCATION` read now (null when empty or unreadable), the interval. Never the key. Task 2.4: the three counts of `hol_sales_copy` by status (0 for a status without rows); null when the store does not copy its sales to the head office (no push job), or when the count cannot be read (the status is still answered) |
| `POST /check` | Runs one heartbeat now and answers the status after it: the "Run now" of the `HEARTBEAT` job (`LinkJobScheduler.runNow`), on `ho-link-1`, queued behind a run in progress, waited for up to 30 s; when the wait ends first, or before the thread is started, the current status is answered and no call is made from the request thread |
| `GET /jobs`, `PUT /jobs/{code}/interval`, `POST /jobs/{code}/run`, `GET /log` | Task 2.6, see "Head office link: jobs and exchange log". `intervalSeconds` in `GET /status` is the heartbeat frequency in force (saved or default) |
| `GET /status`, field `received` (task 3.5, last field) | Per domain pulled, the received records by status: `{"PROMOTIONS": {"APPLIED": 12, "WAITING": 1, "ERROR": 0}}` (every status present); null when the store pulls nothing, or when the counts cannot be read (the status is still answered) |
| `GET /status`, field `loyalty` (step 4, last field) | When loyalty is owned by the head office: `{"members": {"PENDING": 0, "SENT": 3, "ERROR": 0}, "movements": {"PENDING": 2, "SENT": 40, "ERROR": 0}, "canEditMembers": true, "canAdjustPoints": false, "redeemRequiresOnline": false, "enrolRequiresOnline": false}` (every status present; rights and settings from the last heartbeat answer, null before it); null otherwise, or when the counts cannot be read |
| `GET /status`, field `catalogue` (step 6) | When the catalogue is the head office's: `{"fromHeadOffice": true, "linkState": "ONLINE", "mayChangePrices": false, "canPurchase": true, "ownPriceCount": 0, "salesPriceRowsOnHeadOfficeItems": 0}` (the rights as saved, null when never received); null otherwise, or when it cannot be read. Same map as `GET /catalogue/network` |
| `GET /status`, field `supply` (step 7A, last field) | When the store's goods come from the head office: `{"toReceive": 1, "received": 4, "confirmations": {"PENDING": 0, "SENT": 4, "ERROR": 0}, "stockWaiting": 0}` (BLs by status, confirmations up by status, confirmed lines whose stock waits for their item; task 7A.5 adds `stockToSend` and `stockSentAt`); null otherwise, or when the counts cannot be read |
| `GET /loyalty/{kind}?status=&page=&size=` (step 4) | `kind` `members` or `movements` (any case). `{kind, counts, records, totalElements, page, size}`, `ERROR` first, then `PENDING`, then `SENT`, newest first in each; `size` default 20, at most 200. Members: `{cardNumber, name, phone, status, attempts, lastError, lastPushDate, outcome, survivingCardNumber}`; movements: `{key, cardNumber, type, points, delta, date, status, attempts, lastError, lastPushDate}`. 404 `{"error":"Loyalty is not owned by the head office on this store"}`; 400 for another kind or a bad status |
| `GET /received/{domain}?status=&page=&size=` (task 3.5; paged 2026-10-08) | The records to check, paged by the database: `{domain, counts: {APPLIED, WAITING, ERROR}, records: [{code, name, status, reason, info, receivedAt, statusSince}], totalElements, page, size}` (the shape of `GET /loyalty/{kind}`). Only `WAITING` and `ERROR` are listed, `ERROR` first, then `WAITING`, each by code; `APPLIED` rows are never listed (a first catalogue pull applies about 10,000), the counts still give them. One query (`DownRecordRepository.findToCheck`) that never reads the `payload` column, sorted and paged in SQL. `domain` any case (`promotions`); `status` `WAITING` or `ERROR` (any case), blank or `all` = both; `page` from 0, `size` 1 to 200 (default 20). 404 `{"error":"No copies down of '<domain>' on this store"}` when the store does not pull the domain; 400 `{"error"}` for another status (`APPLIED` included) |

**`GET /config`** gets `headOfficeLinked` (task 1.5): true when `headoffice.url` is set (`ApplicationModeService.isHeadOfficeLinked()`, same check as the condition). The frontend store keeps it as `appConfig/isHeadOfficeLinked` (default false, also when `/config` fails). Step 6 adds `catalogueFromHeadOffice` (see "Catalogue owned by the head office"), step 7A `supplyFromHeadOffice`, last field (see "BLs at the store").

**Frontend** (task 1.5; the page was merged into Jobs on 2026-10-08, see "Head office link pages (store)"): page `HeadOfficeLinkStatus.vue`, route `admin-holink-status` (`/admin/holink/status`, `meta.resource` checked by CASL).
- Shows the state as a badge with a translated label for each of the six states (PENDING grey, ONLINE green, OFFLINE and REFUSED red, ERROR and NOT_CONFIGURED orange), the backend message as a detail line (English, as sent), last success, last attempt, the head office URL, the store code (or "not set" when `DEFAULT_LOCATION` is empty), and a **Check now** button (disabled while the check runs). A failed `DEFAULT_LOCATION` read is `ERROR` with its own message, not a separate state.
- Exists only when `headOfficeLinked` is true: otherwise the route is redirected to `home`, the menu entry is hidden and the Roles page does not list the permission (`HEAD_OFFICE_LINK_ROUTES`, `HEAD_OFFICE_LINK_PERMISSIONS` in `src/navigation/head-office.js`). A head office is never linked.
- Task 2.6: the page has three parts, see "Head office link: jobs and exchange log", "Page".

**Permission** `read:admin-holink-status` ("Lien headoffice", Roles page group "Paramètres & Outils"), ADMIN only by default. Seeded (`ZZDataInitializer.HEAD_OFFICE_LINK_ADMIN_PERMISSIONS`) when the ADMIN role is created on a store that has `headoffice.url`; the 4 profiles without the URL seed exactly the roles of before. **A store database whose ADMIN role already exists** (every existing install, and a store linked after its first start) does not get it: on that store, once `headoffice.url` is set, open the Roles page, tick "Lien headoffice" for ADMIN, save, then log out and in (abilities are built at login). No startup top-up.

### Head office link pages (store, 2026-10-08)
The store's menu group **Head office** had four entries, in this order (`src/navigation/vertical/index.js`). 3.2.0: the group is gone, Réceptions is in **Achats** and Jobs ("Tâches headoffice"), Communications and Data exchanged are in **Synchronisation** ("Communications headoffice", "Données échangées headoffice") (`docs/admin-pages.md`, "Store menu (3.2.0)"):

| Entry | Page | Route | Permission |
|---|---|---|---|
| Delivery notes reception | `DeliveryReception.vue` (unchanged) | `admin-holink-deliveries` | `read:admin-holink-deliveries` |
| Jobs | `HeadOfficeLinkJobs.vue` | `admin-holink-jobs` | `read:admin-holink-status` |
| Communications | `HeadOfficeLinkLog.vue` | `admin-holink-log` | `read:admin-holink-status` |
| Data exchanged | `HeadOfficeLinkData.vue` | `admin-holink-data` | `read:admin-holink-status` |

- **Jobs**, laid out like the ERP jobs page (`AdminListPage`): in the header **Check now** (`POST /check`); above the
  table the link (state, message, last success, last attempt, URL, store code: `GET /status`) and "What the head office
  manages for this store" (catalogue rights, loyalty rights and settings); then the jobs (`GET /jobs`) with the frequency
  dialog and **Run now** as before.
- **Communications** (was "Exchange log"), laid out like the ERP communications page: the filters card (job, result,
  from, to), the exchanges paged by the server (`GET /log`), rows per page, a row opens its detail dialog.
- **Data exchanged**, a light page: Received, the counts per domain and the records to check (`GET
  /received/{domain}`, 20 per page by the server, domain selector, filter Waiting and error / Waiting / Error; an empty
  list says that everything received was applied) and the BL counts; Sent, the sales copies counts, the loyalty block
  and the BL confirmations as before.
- The Link status page is gone (`HeadOfficeLinkStatus.vue` removed): `/admin/holink/status` redirects to Jobs. The
  permission `read:admin-holink-status` is kept for the three pages (no role, seed or database change).
- Every page refreshes silently every 30 s. Labels in `admin.holink.*` (en, fr, ar).

### Sales copies: the store side (step 2)
Every finished ticket, return and session closing of a store reaches the head office as a copy (design 2.3 and 4.1, "documents up"). Nothing changes in how the store sells: the documents are found by a query, not by a hook in the selling services, and no column of theirs is added or written. A store that also exports to NAV keeps its ERP export as it is: the two upstreams are independent, each with its own tracking. `SalesHeader.synchronizationStatus` belongs to the ERP export and is neither read nor written here.

**When it runs** (decision 4): only on a store with `headoffice.url` set whose sales upstreams include the head office (`ApplicationModeService.salesUpstreams()`, key `sales.upstream`). Its beans carry `@ConditionalOnInstallation(SALES_TO_HEAD_OFFICE)` (`core/config/Installation.SALES_TO_HEAD_OFFICE`, which calls `NodeOwnership.isHeadOfficeSalesPushSet`: the same reading as the startup, mode flags read from the environment). A linked store without that upstream keeps the heartbeat only.

**Finished documents.** Only a finished document is sent the first time; a document that was never finished is never sent. **Once a document has a tracking row, any later change is sent whatever its new status, and the head office copy takes the new status** (a ticket cancelled after it was sent is sent again as `CANCELLED`, and the head office row becomes `CANCELLED`: still one row, not counted as a sale).

| Type | Entity | Finished | Not finished |
|---|---|---|---|
| `TICKET` | `SalesHeader` | `COMPLETED`; `REFUNDED` (never written by the code today, but a refunded ticket was completed first) | `PENDING` (parked), `CANCELLED` (a parked ticket cancelled, or emptied by a split bill) |
| `RETURN` | `ReturnHeader` | `COMPLETED`, the only status a return gets (validated when it is created) | — |
| `SESSION` | `CashierSession` | `CLOSED` (counted by the cashier), `TERMINATED` (verified by the responsible) | `OPENED` |

The ERP export takes `COMPLETED` tickets and returns and `TERMINATED` sessions. The head office also gets a session when it is `CLOSED`, then again when it is `TERMINATED`.

**Can a finished document leave its status?** (checked in step 2, item 1)
- Through the selling services, no. `CANCELLED` is written only from `PENDING` (`cancelPending`, guarded; a split bill that empties the parked ticket). `REFUNDED` is never written (a return does not change the ticket). A completed ticket's later changes are a payment method change and an invoice prepared. A return is created `COMPLETED` and never changed. `OPENED` is written only when a session is opened; a session only goes `CLOSED` → `TERMINATED` (no reopen).
- Through the generic CRUD, no more since 3.12.0 (`sign-in.md`); before, `PUT /sales-header/{id}` and `PUT /return-header/{id}` could write any status. The rule above covers it: the change moves `updated_at`, the search finds the tracked document, the push sends it with its new status.
- The search reads documents of every status and dates sessions by their opening date (never empty), so a tracked document is found again whatever happens to it, a reopened session included. Before item 1 sessions were dated by their closing date, which a reopen could clear.
- Not covered: a document deleted at the store after it was sent (generic `DELETE /{id}`) stays at the head office as it was; its tracking row becomes `ERROR` "the document no longer exists in the store".

**Change detection relies on `updated_at`.** Every change to a document once it is finished goes through a save of its header, which moves `updated_at` (`_BaseService.save`, `@PreUpdate`): payment method changed (the ticket is saved), invoice prepared, session closed then verified (the cash count lines are saved in the same transaction as the session), real cash recomputed. Lines and payments of a completed ticket are not edited in any other way; return lines and the voucher amount are written once. What changes without its header (a voucher's status and used amount, an item or customer renamed) is not in the copy, or travels with the next copy.

**Tracking table** `hol_sales_copy` (entity `store/holink/model/SalesCopy`), one row per document. Prefix `hol_`: store tables of the head office link (`ho_` is kept for head office tables). Like `ho_store`, the `hol_` tables exist in every database through `ddl-auto` and stay empty where nothing writes to them. No `update.sql` (decided for the plan: one `db/2.1.0/update.sql` at the end).

| Column | Meaning |
|---|---|
| `document_type` | `TICKET`, `RETURN`, `SESSION`. Unique with `local_id` (`uk_hol_sales_copy_document`) |
| `local_id` | Id of the document in `sales_header`, `return_header` or `cashier_session` |
| `document_number` | Sales number, return number, session number |
| `document_date` | Sales date, return date, session opening date: pending copies are sent oldest first |
| `status` | `PENDING` (to send), `SENT` (accepted by the head office as it is now), `ERROR` (rejected, or the store could not build it; retried) |
| `attempts` | Pushes of this version of the document that got an answer for it, or that the store could not build. An unreachable head office is not counted. Back to 0 when the document changes |
| `last_error` | Reason of the last rejection or build failure (1000 characters); null after an accepted push or a change |
| `last_push_date` | Store clock of the last push that got an answer for this document |
| `content_hash` | SHA-256 of the copy last accepted by the head office: a document marked as changed whose copy is unchanged (e.g. the ERP export wrote its own fields) is marked `SENT` again without being sent |

Index `ix_hol_sales_copy_queue` (`document_type`, `status`, `attempts`, `document_date`): the push's queue query (task 2.4). Plus `_BaseEntity` columns (`created_at`, `updated_at`...).

**Cursor table** `hol_sales_cursor` (`SalesCopyCursor`), one row per type: change time and id of the last document read.

**The search** (task 2.1): `SalesCopyFinder.discover`, over `SalesDocumentSource` (JPQL in `store/holink/repository/JpaSalesDocumentSource`, read only, through the shared entity manager; no existing repository is changed). Per type, in its own transaction:
1. Read the documents of any status whose change time (`updated_at`, or the document date when it is empty) comes after the cursor, in (change time, id) order, dated from `headoffice.sales-push.from-date` (sales date, return date, session opening date; never empty, so a tracked document is always read again after a change).
2. A finished document without a row gets a `PENDING` row. A tracked document that is `SENT` or `ERROR` becomes `PENDING` again, attempts back to 0 and error cleared; the accepted hash is kept. A tracked `PENDING` document is left as it is. An unfinished document without a row is skipped: when it is finished later, its `updated_at` moves and it is read again.
3. The cursor moves to the last document read.

| Bound | Value | Why |
|---|---|---|
| Page | 500 documents per type per search | A long history is read over several cycles |
| Settle delay | Documents changed less than 30 s ago wait for a later search | `updated_at` is written before the transaction commits: read too early, an uncommitted change could be passed by the cursor |
| Timeout | 15 s per type (transaction timeout, applied to each statement) | The store database reads with locks (`READ_COMMITTED_SNAPSHOT` is off in `pos_db_prod`): a row held by a long ERP export transaction makes the read wait. On timeout that type is reported and searched again at the next cycle, from the same cursor; the other types go on |

A cycle with nothing new runs three queries that start after the cursor and return nothing; no tracking row is read or written. There is no index on `updated_at` in the existing tables (no change to them): the database scans the table, which is the price of not touching them.

Known limit: the cursor follows the store clock. If the clock goes back, a document changed while it is behind the cursor is missed until its next change. Tunisia has no daylight saving time.

**The copies** (task 2.2): DTOs in `headoffice/dto` (the contract the head office owns, like the heartbeat DTO), built by `store/holink/service/SalesCopyMapper` (pure mapping; the caller loads the header and its lines). References travel as business codes plus a readable name, never a database id: the head office does not have the store's items, customers, users or sessions. No store code in the body: the head office takes the authenticated store. Every DTO ignores unknown fields (`@JsonIgnoreProperties(ignoreUnknown = true)`). Dates are ISO strings (`2026-10-03T10:15:30`). Lines, payments and count lines keep the store's order (by id) and are numbered from 1 (`lineNo`). ERP fields (`synchronizationStatus`, `erpNo`, `synched`) are not copied.

| Copy | Fields |
|---|---|
| `TicketCopyDTO` | `salesNumber`, `salesDate`, `completedDate`, `status`; `subtotal`, `taxAmount`, `discountAmount`, `discountPercentage`, `totalAmount`, `paidAmount`, `changeAmount`; `discountSource`, `promotionCode`, `promotionName` (header discount); `customerCode`, `customerName`; `cashierLogin` (username), `cashierName`; `sessionNumber`; `loyaltyCardNumber`, `loyaltyMemberName`, `loyaltyPointsEarned`, `loyaltyPointsRedeemed`, `loyaltyDeductionAmount`; `invoiced`, `invoiceNumber`, `tableNumber`, `notes`; `lines`, `payments` |
| `TicketLineCopyDTO` | `lineNo`, `itemCode`, `itemName`, `quantity`, `unitPrice`, `unitPriceIncludingVat`, `vatPercent`, `vatAmount`, `discountPercentage`, `discountAmount`, `discountSource`, `promotionCode`, `promotionName` (3.13.0, absent from an older store), `lineTotal`, `lineTotalIncludingVat` |
| `PaymentCopyDTO` | `paymentMethodCode`, `paymentMethodName`, `amount`, `paymentDate`, `titleNumber`, `dueDate`; 3.7.0, exchange part 3f: `voucherNumber` and `voucherStoreCode`, written only when set (a voucher payment checked at the head office: both; switch on and not checked: the number alone), so every other copy is unchanged |
| `ReturnCopyDTO` | `returnNumber`, `returnDate`, `status`, `returnType`, `originalSalesNumber`, `totalReturnAmount`, `discountPercentage`, `cashierLogin`, `cashierName`, `sessionNumber`, `voucherNumber`, `voucherAmount`, `voucherExpiryDate` (as written at the return; the voucher's later use is not copied), `notes`, `lines` |
| `ReturnLineCopyDTO` | `lineNo`, `itemCode`, `itemName`, `quantity`, `unitPrice`, `unitPriceIncludingVat`, `lineTotal`, `lineTotalIncludingVat`, `notes` |
| `SessionCopyDTO` | `sessionNumber`, `status`, `cashierLogin`, `cashierName`, `openedAt`, `closedAt`, `openingCash`, `realCash`, `posUserClosureCash`, `responsibleClosureCash`, `verifiedByLogin`, `verifiedByName`, `verifiedAt`, `verificationNotes`, `counts` |
| `SessionCountCopyDTO` | `lineNo`, `counterType` (`POS_USER`, `RESPONSIBLE`), `paymentMethodCode`, `paymentMethodName` (null for cash), `denominationValue`, `quantity`, `lineTotal`, `referenceNumber` |

The item, customer, member and payment method names are the store's names when the copy is built: a rename travels with the next copy of that document.

3.6.0 (conventions step 6, U1): a ticket with a convention card adds `conventionCode`, `conventionCardNumber`, `conventionUse`, `conventionAmount` (the lines' sum, unrounded), each counted line `conventionAmount`; a return of such a ticket adds `conventionCode`, `conventionCardNumber`, `originalCompletedDate`, `conventionAmount`, each line `conventionAmount`. In the JSON only when set: a document without a card is the copy of before. Kept on `ho_ticket`, `ho_ticket_line`, `ho_return`, `ho_return_line` (`docs/modules/conventions.md`, "The copies up (part U1)").

3.11.0 (ZEN, "Remise supplémentaire"): a ticket line sold with a promotion's extra percentage adds `promotionExtraPercentage` and `promotionExtraAmount`, in the JSON only when set, kept on `ho_ticket_line` (`docs/modules/promotion.md`, "Remise supplémentaire").

### Sales copies: the head office side (task 2.3)
**Tables** (head office only, package `headoffice`, prefix `ho_`; like `ho_store` they also exist empty in a store database). The store tables are not reused: a ticket there points to a session, a user and a customer that do not exist at the head office. No `update.sql`: Hibernate creates the tables and constraints.

| Table (entity) | Content | Key |
|---|---|---|
| `ho_ticket` (`HoTicket`) | The fields of `TicketCopyDTO`, `store_id` (FK to `ho_store`) | Unique `uk_ho_ticket_store_number` (`store_id`, `sales_number`) |
| `ho_ticket_line` (`HoTicketLine`) | The fields of `TicketLineCopyDTO`, `ticket_id` | — |
| `ho_ticket_payment` (`HoTicketPayment`) | The fields of `PaymentCopyDTO`, `line_no` in the order received, `ticket_id` | — |
| `ho_return` (`HoReturn`) / `ho_return_line` (`HoReturnLine`) | The fields of `ReturnCopyDTO` / `ReturnLineCopyDTO`, `return_id`; 3.7.0 (exchange 2b) `ho_return.original_store_code` (the selling store, only on the return of another store's ticket) and `ho_return_line.original_line_no` (the returned line's place in its ticket's copy, sent by a store taking part); a copy without them keeps those received | Unique `uk_ho_return_store_number` (`store_id`, `return_number`); 3.7.0 `ix_ho_return_original_sales_number` (the returns of a ticket), `ix_ho_ticket_sales_number` on `ho_ticket` (a ticket by its number alone) |
| `ho_session` (`HoSession`) / `ho_session_count` (`HoSessionCount`) | The fields of `SessionCopyDTO` / `SessionCountCopyDTO`, `session_id` | Unique `uk_ho_session_store_number` (`store_id`, `session_number`) |
| `ho_voucher` (`HoVoucher`) | 3.7.0, exchange step 3, part 3c: the registry of the stores' return vouchers, one row per (issuing store, number): `voucher_number`, `return_number`, `voucher_date` (store clock), `amount`, `used_amount` (null: unknown), `forfeited_amount`, `expiry_date`, `status` `OPEN` / `CLOSED`, `source` `RETURN_COPY` / `SNAPSHOT` / `LOADED`. Filled by `HoVoucherRegistry`: each return copy with a voucher (in the copy's transaction, `SalesCopyReceiver.saveReturn`; `voucherUsedAmount` when the copy carries it), a store's snapshot (`POST /ho/vouchers/snapshot`), and once the vouchers of the return copies already here (db/3.7.0 section `ho-vouchers`). Cancelled, nothing left, or its rest given up: `CLOSED`; a copy without the used amount never reopens a row. From parts 3d + 3e the store's `voucherUsedAmount` and snapshot `usedAmount` are only its uses not held here (used − `checked_used_amount`): rest = amount − given up − that − every store's `HOLD` and `CONFIRMED` uses (docs/roadmap/exchange.md, decision 1) | Unique `uk_ho_voucher_store_number` (`store_id`, `voucher_number`); `ix_ho_voucher_number` (a voucher by its number alone) |
| `ho_voucher_use` (`HoVoucherUse`) | 3.7.0, part 3c: a use of a voucher through the head office, keyed (voucher, using store, `sales_number`): `amount`, `status` `HOLD` / `CONFIRMED` / `RELEASED`, `held_at`, `confirmed_at`, `released_at`. `HOLD` and `CONFIRMED` count against the voucher's rest; held by the stores' sales from parts 3d + 3e (the issuing store's own vouchers included), confirmed by the sales push from part 3f (`HoVoucherUseConfirmer`); part 3f: `released_by` (varchar(100), db/3.7.0 section `voucher-uses`), who released a hold that was not the using store's own release: a user's login by hand, `SALES_COPY` when the sale's copy showed the answer was lost | Unique `uk_ho_voucher_use_key` (`voucher_id`, `store_id`, `sales_number`); `ix_ho_voucher_use_status` |

A header owns its lines (`cascade = ALL`, `orphanRemoval`, ordered by `line_no`). `created_at` is the first reception, `updated_at` the last one. Sales numbers are already unique across stores (location code + date + sequence); the key includes the store anyway, so two stores with the same number never collide.

**Endpoints** (`HeadOfficeSalesAPI`, head office only, under the `/ho/**` chain: store key, then license, see "Store API"):

| Request | Body | Answer |
|---|---|---|
| `POST /ho/sales/tickets` | JSON array of `TicketCopyDTO` | 200 `{"results":[{"documentNumber":"...","accepted":true,"message":null}, ...]}` (`SalesCopyAnswerDTO`), one result per document in batch order |
| `POST /ho/sales/returns` | JSON array of `ReturnCopyDTO` | same |
| `POST /ho/sales/sessions` | JSON array of `SessionCopyDTO` | same |
| `GET /ho/conventions/usage?convention=&card=&day=` | — (3.6.0, conventions step 6, N1) | 200 `ConventionUsageAnswerDTO`: a card's uses today and this month and amount this month in the other stores whose promotions are the head office's, read from these copies on the asking store's day, and the card's and convention's status; `found: false` with `notFound` for an unknown convention or card; 400 `{error}` for a missing parameter or a bad day (`docs/modules/conventions.md`, "The network's usage question"); asked by a store's card window only (N2: `HeadOfficeClient.conventionUsage`, connect 1 s, read 2 s, not again for 30 s per card; "The network's counts at the store") |
| `GET /ho/tickets/{number}` | — (3.7.0, exchange step 2, part 2b) | 200 `ForeignTicketDTO`: the ticket copy with this number whatever its store (the selling store's code and name, its figures, `withConventionCard`, `withLoyaltyCard`), each line with `returnedQuantity` (every store's COMPLETED returns of it) and `remainingQuantity`. Refusals `{error, code, params}`: 403 `FOREIGN_RETURNS_OFF` (the asking store does not take part, `ho_store.foreign_returns`), 404 `FOREIGN_TICKET_UNKNOWN` (no copy: unknown or not pushed yet), 409 `FOREIGN_TICKET_AMBIGUOUS` (several stores, `params.stores`; none picked), 403 `FOREIGN_TICKET_STORE_OFF` (the selling store does not take part) (`docs/roadmap/exchange.md`, "Part 2b") |
| `POST /ho/returns/live` | one `ReturnCopyDTO` (3.7.0, exchange step 2, part 2b) | 200 `{documentNumber, accepted: true}`: the ticket's row locked (`HoTicketRepository.lockById`), its quantities counted again, then saved by the push's upsert (`SalesCopyReceiver.saveReturn`, by store + return number: a repeat or the later push only updates it). Refusals `{error, code, params}`: 403 `FOREIGN_RETURNS_OFF` / `FOREIGN_TICKET_STORE_OFF`, 404 `FOREIGN_TICKET_UNKNOWN` (another store's ticket not at the head office; the store's own ticket not there yet is saved unchecked), 409 `FOREIGN_RETURN_OVER` (`params`: `lineNo`, `itemCode`, `requested`, `remaining`), 409 `FOREIGN_RETURN_LINE_UNKNOWN`, 400 `FOREIGN_RETURN_INVALID` |
| `GET /ho/vouchers/{number}` | — (3.7.0, exchange step 3, part 3c; no store calls it before part 3d) | 200 `ForeignVoucherDTO`: the voucher with this number whatever its store (`storeCode`, `storeName`, `amount`, `usedAmount`, `forfeitedAmount`, `heldAmount` (holds and confirmed uses of every store), `rest`, `expiryDate`, `status`). Refusals `{error, code, params}`: 403 `FOREIGN_VOUCHERS_OFF` (the asking store does not take part, `ho_store.foreign_vouchers`), 404 `FOREIGN_VOUCHER_UNKNOWN`, 404 `FOREIGN_VOUCHER_NOT_ARRIVED` (a number `VOU-<store code>-…` of a store of this head office, its copy not here yet; `params.storeCode`), 409 `FOREIGN_VOUCHER_AMBIGUOUS` (open in several stores, `params.stores`; none picked, even for one of them), 403 `FOREIGN_VOUCHER_STORE_OFF` (the issuing store does not take part), 409 `FOREIGN_VOUCHER_STORE_OFFLINE` (no heartbeat from the issuing store for `headoffice.voucher-issuer-offline-after-seconds`, `params.lastContact`; never for the asking store's own voucher), 409 `FOREIGN_VOUCHER_EXPIRED`, 409 `FOREIGN_VOUCHER_USED_UP` (`docs/roadmap/exchange.md`, "Part 3c") |
| `POST /ho/vouchers/{number}/hold` | `{salesNumber, amount}` (3.7.0, part 3c) | 200 `ForeignVoucherDTO` with `salesNumber`, `useAmount`, `useStatus` `HOLD` and the `rest` after it: the voucher's row locked (`HoVoucherRepository.lockById`), the rest counted again under the lock, never more than it. The same key (using store, sale, voucher) sent again with the same amount: the same hold, unchanged; with another amount: the hold replaced (its own amount counted back). The same refusals as `GET`, and 409 `FOREIGN_VOUCHER_OVER` (`params.requested`, `params.rest`), 409 `FOREIGN_VOUCHER_USE_CONFIRMED` (changing a confirmed use), 400 `FOREIGN_VOUCHER_INVALID` (no sale number, an amount not above 0) |
| `POST /ho/vouchers/{number}/release` | `{salesNumber}` (3.7.0, part 3c) | 200: the sale's hold `RELEASED` (its rollback); repeated, no change; nothing held for this sale: `useStatus` `NONE`. 409 `FOREIGN_VOUCHER_USE_CONFIRMED` for a confirmed use, 400 `FOREIGN_VOUCHER_INVALID` without the sale number. Does not ask whether the store still takes part (a hold is always given back) |
| `POST /ho/vouchers/snapshot` | `VoucherSnapshotDTO` `{takenAt, vouchers: [VoucherCopyDTO]}` (3.7.0, part 3c) | 200 `{received, closed}`: the store's open vouchers when its vouchers switch turned on (`VoucherSnapshot`, store), each upserted with its figures (source `SNAPSHOT` when new); the list is complete, so the store's `OPEN` rows made before `takenAt` and not in it are closed, except one another store holds or has a confirmed use of (3d + 3e, decision 2). Safe to send again. 400 without `takenAt` |

**Rules** (`headoffice/service/SalesCopyReceiver`):
- The store is the authenticated principal from `StoreApiKeyFilter`; a store code in the body is ignored. The principal is never saved: new rows reference it by id (`StoreRepository.getOne`).
- Each document is saved in its own transaction and gets its own result: a bad document is rejected and the next ones are saved.
- Saved by store + document number. A document received again replaces its row's content, lines and payments included (cleared and added again): a repeated push leaves one row, a changed document is not duplicated.
- Rejected (`accepted: false`, the reason in `message`, at most 500 characters): an empty document (`empty document`); a missing number, date or status (`salesNumber is required`, `returnDate is required`...); a line without item code or quantity (`line 2: itemCode is required`); a payment without method code or amount (`payment 1: paymentMethodCode is required`); a session without `openedAt`; anything the database refuses (most specific cause, e.g. `SQLException: String or binary data would be truncated.`).
- Log (head office): one INFO line per batch, `Head office: 50 tickets received from store 'RS01' (49 accepted, 1 rejected)`, and one WARN line per rejected document with its number and reason.

**Settings** (the store's properties file; checked at startup only when `headoffice.url` is set, in `NodeOwnership.resolve`):

| Key | Rule |
|---|---|
| `sales.upstream` | Where sales copies go (step 0 key): `HEAD_OFFICE` on a store without ERP, `ERP,HEAD_OFFICE` on an ERP store (the ERP export does not read this key today; ERP stays in the list so the value tells the truth). Without `headoffice.url` an explicit `HEAD_OFFICE` stops the startup (task 2.4) |
| `headoffice.sales-push.from-date` | Optional. `yyyy-MM-dd`, trimmed; documents dated before that day are ignored (a session by its opening date). Absent or blank: the whole history. Any other value stops the startup: `Invalid value '<value>' for property headoffice.sales-push.from-date: a date as yyyy-MM-dd` |
| `headoffice.sales-push.batch-size` | Documents per request, default `50`, from 1 to 1000 (task 2.4) |
| `headoffice.sales-push.interval-seconds` | Seconds between two push cycles, default `60`, at least 1 (task 2.4). Since task 2.6 this is the default of the `SALES_PUSH` job: a frequency saved from the Head office link page wins (`SalesPushSettings.getDefaultIntervalSeconds()`, `LinkJobService`) |

### Sales copies: the push (task 2.4)
`store/holink/service/SalesPushService`, run as the job `SALES_PUSH` (`store/holink/scheduler/SalesPushJob`, task 2.6) by `LinkJobScheduler`; all `@ConditionalOnInstallation(SALES_TO_HEAD_OFFICE)`.

**When**: on the `ho-link-1` thread, after the heartbeat. First cycle 20 s after the start (the first heartbeat is at 15 s), then the job's frequency (saved from the page, or `headoffice.sales-push.interval-seconds`) after the end of the previous cycle. While a long history is caught up (a search page full, a full batch with documents never tried, or the cycle time bound reached) the next cycle comes 5 s later; the heartbeat, due in between, runs first. A cycle never throws: a failure is logged and the next cycle comes at the usual interval. Nothing in the selling path or the ERP export calls it, and it writes no selling table (copies are built in read-only transactions).

**One cycle**:
1. The search (task 2.1).
2. Up to 2 batches per document type, types in turn (tickets, returns, sessions, tickets...), each of `batch-size` documents: never tried first (fewest attempts), then oldest document first. The first round also takes `ERROR` documents (retried); the second takes `PENDING` only, so a document is sent at most once per cycle.
3. Per batch: each copy is built in its own read-only transaction (15 s timeout). A copy whose hash equals the hash of the copy the head office accepted last is marked `SENT` without being sent. The others go in one request (`HeadOfficeClient.push`, `POST /ho/sales/<type>`, same headers and timeouts as the heartbeat; the body is written by the client's own mapper, dates as ISO strings).
4. No new batch is started once the cycle has run 20 s: catching up a long history does not hold the heartbeat back.

| Outcome | Tracking row |
|---|---|
| Accepted | `SENT`, `content_hash` of the copy sent, attempts + 1, `last_error` null, `last_push_date` now |
| Rejected (one result with `accepted: false`) | `ERROR`, the reason in `last_error`, attempts + 1, `last_push_date` now; retried at later cycles, after the documents never tried |
| Missing from a delivered answer | `ERROR`, `no result from the head office for this document`, attempts + 1 |
| The store cannot build it (deleted: `the document no longer exists in the store`; read failure: `the store could not build the copy (...)`) | `ERROR`, attempts + 1; the rest of the batch is sent |
| Not delivered: head office unreachable, key refused (401), no license (402), any other status, unreadable answer, `DEFAULT_LOCATION` empty or unreadable | **No change** (no attempt, no error stored); the cycle stops and the documents wait for the next one |
| Copy unchanged since accepted | `SENT` again, not sent, no attempt |

One rejected document never stops the others: each follows its own result.

**Log** (store): the jobs' start line (`Head office link: jobs on ho-link-1: ...`); one INFO line per cycle that found or sent something (`Head office sales push: 50 sent, 0 rejected, 0 not built, 0 unchanged; 120 new, 0 changed; now 70 pending, 905 sent, 0 in error`); one INFO line when delivery fails (`not delivered, documents stay pending (OFFLINE: head office unreachable (...))`), DEBUG while it keeps failing, INFO `delivered again`; one WARN line the first time a document is not accepted, DEBUG on its next tries; WARN when a search or a cycle fails. Nothing at INFO on an idle cycle.

**Counts**: `GET admin/holink/status` gives `pendingCount`, `sentCount`, `errorCount` (see "Head office link page").

### Head office link: jobs and exchange log (task 2.6, store side)
Backend of the jobs and exchange log of the store's Head office link page (model: the ERP jobs page and the ERP communications log; nothing in `erp/` is used or changed). Package `store/holink`, beans `@ConditionalOnInstallation(LINKED_TO_HEAD_OFFICE)`. The page stays under the permission `read:admin-holink-status`.

**Jobs.** A job is a bean implementing `store/holink/scheduler/LinkJob`: a code, a default frequency (its properties value), a first delay and `run()`. `LinkJobScheduler` runs every job bean on `ho-link-1`: first run after the job's first delay, then the frequency in force after the end of the previous run, or 5 s later while the job has more to do. Which jobs exist is decided by the settings (the bean conditions), never by the user. 3.6.0 (conventions step 6, U2): `LinkJobScheduler.runSoon(job, delay)` plans one run of a job soon without waiting for its frequency, never blocking the caller: at most one pending and one a minute per job (`EARLY_RUN_SPACING`, `EarlyRunPlan`), an ordinary recorded run on `ho-link-1`, the job's next run from its end; asked today only by `ConventionEarlyPush` after a sale counting toward a limited convention (`docs/modules/conventions.md`, "The early push (part U2)").

| Code | Class | Exists when | Order | First run | Default frequency |
|---|---|---|---|---|---|
| `HEARTBEAT` | `HeartbeatJob` | `headoffice.url` set | 1 | 15 s after the start | `headoffice.heartbeat-interval-seconds` (180 since 2.2.2, 60 before) |
| `SALES_PUSH` | `SalesPushJob` | and the sales upstreams include the head office (decision 4) | 2 | 20 s | `headoffice.sales-push.interval-seconds` (1800 since 2.2.2, 60 before) |
| `COPIES_DOWN` | `CopiesDownJob` (task 3.1) | and at least one domain is owned by the head office | 3 | 25 s | `headoffice.pull.interval-seconds` (1800 since 2.2.2, 60 before) |
| `LOYALTY_PUSH` | `LoyaltyPushJob` (step 4) | and loyalty is owned by the head office | 4 | 30 s | `headoffice.loyalty-push.interval-seconds` (600 since 2.2.2, 60 before) |
| `SUPPLY_PUSH` | `SupplyPushJob` (step 7A) | and the goods come from the head office (`NodeOwnership.isSupplyFromHeadOffice`) | 5 | 35 s | `headoffice.supply-push.interval-seconds` (300 since 2.2.2, 60 before) |

2.2.2 default frequencies (when none is saved from the Jobs page; a saved frequency always wins, `LinkJobService.intervalSeconds`): heartbeat 3 min, sales push 30 min, copies from the head office 30 min, loyalty to the head office 10 min, delivery confirmations 5 min (constants `DEFAULT_INTERVAL_SECONDS` of each job, `LinkJobDefaultsTest`). The first-run delays (15 to 35 s) and the 5 s catch-up while pages wait are unchanged. A store that never saved a frequency takes the new defaults at its next start (its `hol_job` rows hold no interval); one that saved some keeps them. The head office's OFFLINE threshold moves from 180 s to 540 s with it (a 3 min heartbeat against 180 s would show every store OFFLINE once per cycle).

**Retry after a timeout or an I/O error** (3.1.0): a run the job marks retryable (`LinkJobRun.retryable`; today `COPIES_DOWN` when a domain's pull ended `TIMEOUT` or `OFFLINE`, and since 3.7.0 (loyalty members step 2c) when it was answered with an HTTP status of 500 or more, `HeadOfficeClient.isServerError`: the head office failed on its side, e.g. its 15 s transaction timed out; a 4xx or a refusal is not retried) runs again 10 s later (`RETRY_DELAY`), at most 3 times in a row (`MAX_RETRIES`); its last message says so, e.g. `CATALOGUE: not delivered, the store keeps its last copy (TIMEOUT: head office answered too slowly (read timeout 60 s)), retry in 10 s (1/3)`. The 4th failure in a row goes back to the frequency, with one WARN line (`... failed 4 times in a row, retries stopped; next run at its frequency (1800 s)`) and the message `..., 3 retries failed, next run at the frequency (1800 s)`; the next failure starts a new chain. Any other run (a success, an HTTP error below 500, a job that throws) resets the count and keeps its rule (5 s while more to do, else the frequency); a frequency change too. A "Run now" follows the same rule. A failed pull is logged at WARN when it starts (INFO before 3.1.0), at DEBUG while the same failure repeats. Tests: `LinkJobSchedulerTest` (retry), `HeadOfficeClientTest` (`pullReadTimeout`, `downReadTimeoutFromTheProperty`), `CopiesDownPullerTest.readTimeoutRetried`.

**Add a job** (later steps): one bean implementing `LinkJob` with the condition that decides whether it exists, an `@Order` for its place in the list and a new code; it writes its own exchange log rows through `LinkExchangeLog`. Nothing else changes: the scheduler, the jobs list, the frequency, run now and the log pick it up.

**Frequency**: saved from the page in `hol_job.interval_seconds`; while nothing is saved, the properties value is the default. From 10 s to 86,400 s (24 h). Kept in memory (`LinkJobService`) and read at each run: a change applies without a restart, and the API reschedules the job so its next run comes one new frequency from now. The table is read once (retried while it cannot be read; the defaults apply meanwhile).

**Each run** is recorded: `lastRunAt` (start, store clock), `lastResult` (`SUCCESS`, `WARNING`, `ERROR`), `lastMessage`, `lastDurationMs`, in memory and in `hol_job` (a failed write is logged and the memory copy kept). A job that throws is recorded as `ERROR` `job failed (...)` and the next run comes at its usual time.

| Job | `SUCCESS` | `WARNING` | `ERROR` |
|---|---|---|---|
| `HEARTBEAT` | `ONLINE` | — | `<state>: <message>` (e.g. `OFFLINE: head office unreachable (...)`) |
| `SALES_PUSH` | `<n> sent, 0 rejected, 0 not built, <n> unchanged`, or `nothing to send` | some documents rejected or not built | `not delivered, documents stay pending (...)`, `search failed (...)`, `cycle failed (...)` |

**Run now**: on `ho-link-1` like the scheduled runs, queued behind a run in progress, waited for up to 30 s; never from the request thread. After it (on `ho-link-1`, also when the 30 s wait ended first) the job's schedule is replaced: its next run comes from the end of that run, 5 s later when it has more to do (`isRunAgainSoon`), else its frequency, as after a scheduled run (3.1.0 fix: it stayed at the time computed before, e.g. 30 min for the copies down). 3.3.0: a run asked this way calls the job's `runNow()` (by default its `run()`); the communication push (`COMMUNICATION_PUSH`, `docs/modules/communication.md`, step 6) lifts its 1 h pause there.

**Table** `hol_job` (`store/holink/model/LinkJobState`): `code` (unique), `interval_seconds` (null = default), `last_run_at`, `last_result`, `last_message` (1000), `last_duration_ms`, plus `_BaseEntity` columns. A row is created at the job's first run or first change; a row whose job no longer exists is not listed.

**Exchange log** `hol_exchange_log` (`store/holink/model/LinkExchange`, `LinkExchangeLog`): `exchange_date` (start, store clock; index `ix_hol_exchange_log_date`), `job`, `direction` (`UP`, `DOWN`), `record_count`, `result` (`SUCCESS`, `WARNING`, `ERROR`), `error` (first problem, 1000 characters), `duration_ms`, plus `_BaseEntity` columns.
- One row per exchange that sent something or failed. `SALES_PUSH`: one row per batch request (records = documents sent plus those the store could not build; `SUCCESS` all accepted, `WARNING` some rejected or not built, `ERROR` not delivered or nothing accepted; error = `<number>: <reason>` of the first problem, or `<state>: <message>` when not delivered), plus one `ERROR` row with 0 records for a failed search. A cycle with nothing to send, and copies marked unchanged, write no row. `HEARTBEAT`: a row only when its state changes (0 records; `SUCCESS` when it becomes `ONLINE`, otherwise `ERROR` with `<state>: <message>`).
- **A failure that repeats is written once** (step 5, every link job): `SALES_PUSH` not delivered or search failed, `COPIES_DOWN` not delivered, page not applied, cursor not saved or local records not set inactive, `LOYALTY_PUSH` not delivered or search failed go through `LinkExchangeLog.recordFailure`. While the job keeps failing, a failure already written in this episode (same text) writes nothing more (DEBUG line); a different reason writes its row. The episode ends at the job's next exchange that goes through (its batch or page row shows it), or at its next run that is not an `ERROR` (`LinkJobScheduler` calls `afterRun`), which then writes one `SUCCESS` row with 0 records. A failure after that starts a new episode and is written again. Episodes are in memory: a restart writes the first failure again. The Jobs table keeps the current state of every run (last result and message) as before; batch rows are unchanged; the heartbeat already wrote only its state changes.
- Writing never makes an exchange fail: each row is saved in its own transaction (`REQUIRES_NEW`), after the push saved its tracking rows; a failure is logged at WARN and swallowed.
- Purge: rows older than `headoffice.log-retention-days` (default 30) are deleted at the first run after the start, then at most once a day (`LinkExchangeLog.purgeIfDue`, called after each job run).

**API** (`HeadOfficeLinkAPI`, `/admin/holink`, JWT; 404 without `headoffice.url`):

| Request | Answer |
|---|---|
| `GET /jobs` | `[{code, intervalSeconds, defaultIntervalSeconds, customInterval, minimumIntervalSeconds, maximumIntervalSeconds, lastRunAt, lastResult, lastMessage, lastDurationMs, nextRunAt}]` (`LinkJobDTO`), in job order. `intervalSeconds` is the frequency in force; `customInterval` true when one is saved; `nextRunAt` null before the jobs start. The page shows a translated label per `code` |
| `PUT /jobs/{code}/interval` | Body `{"intervalSeconds": n}` (`null` or no body: back to the default). 200 with the job; 400 `{"error":"intervalSeconds must be from 10 to 86400 seconds"}` or `{"error":"intervalSeconds must be a whole number of seconds"}`; 404 `{"error":"No job '<code>' on this store"}`; 500 `{"error":"frequency not saved (...)"}` when the database refuses. The code is matched without regard to case |
| `POST /jobs/{code}/run` | Runs the job now (see "Run now"); 200 with the job after the run (or as it is when the 30 s wait ended first); 404 unknown job |
| `GET /log` | Parameters `job` (a code; blank = every job), `result` (`SUCCESS`, `WARNING`, `ERROR`, any case; blank or `all` = every result), `dateFrom`, `dateTo` (`yyyy-MM-dd`: whole day, or `yyyy-MM-ddTHH:mm[:ss]`), `page` (from 0), `size` (default 20, 1 to 200). Newest first. Answer `{content: [{id, exchangeDate, job, direction, recordCount, result, error, durationMs}], totalElements, totalPages, number, size}`; 400 `{"error": ...}` on a value that cannot be read |

**Page** (task 2.6 frontend; the store pages are since 2026-10-08 those of "Head office link pages (store)"), modelled on the ERP jobs page and the ERP communications log:
1. **Status**: as in task 1.5, plus the sales copies counts (waiting to be sent, sent, in error) from `GET /status`; hidden when the three counts are null (no push job).
2. **Jobs**: one row per job of `GET /jobs`, never more: translated name and code, frequency ("every 1 min", with a default or custom badge), last run and its duration, next run, last result, last message, and two buttons. The pencil opens a dialog: a whole number of seconds within `minimumIntervalSeconds` and `maximumIntervalSeconds` (Save is disabled outside them), or **Back to default** (body `null`, enabled only when `customInterval`). **Run now** is disabled for that job while its call runs (up to 30 s), then the row shows the answer.
3. **Exchange log**: `GET /log` with the filters job (the jobs of `GET /jobs`), result and from / to (`yyyy-MM-ddTHH:mm`), 20 rows per page by default, newest first; a row opens a dialog with the full error.

The page had no automatic refresh before task 2.6; the three parts now refresh silently every 30 s (no spinner, no toast, skipped while a load or a check runs). Labels in `admin.holink.*` (en, fr, ar).

**Settings**: `headoffice.log-retention-days`, default `30`, a whole number of days at least 1; checked at startup only when `headoffice.url` is set (`Invalid value '<value>' for property headoffice.log-retention-days: a whole number of days, at least 1`).

### Copies down (step 3)
Data the head office owns reaches its stores as copies down (design 2.3): the store pulls what changed since its cursor and saves it by business code. Generic: one class per domain on each side, so a later step (loyalty, catalogue, shipments) adds two classes and its domain in `NodeOwnership.COPIES_DOWN_DOMAINS`. Step 3 serves `PROMOTIONS`.

**When it runs** (store): only with `headoffice.url` set and the domain owned by the head office (`ownership.<domain>=HEAD_OFFICE`). The job and the puller carry `@ConditionalOnInstallation(COPIES_FROM_HEAD_OFFICE)` (URL set and at least one domain owned by the head office, `NodeOwnership.isHeadOfficePullSet`; 3.5.0: `LINKED_TO_HEAD_OFFICE`, every linked store, for the ticket templates, below); a domain's handler carries `@ConditionalOnInstallation(<DOMAIN>_FROM_HEAD_OFFICE)` (`NodeOwnership.isOwnedByHeadOffice`). A store without `headoffice.url`, or with every domain local, has none of these beans. An explicit `ownership.promotions=HEAD_OFFICE` without `headoffice.url` stops the startup: `Missing value for property headoffice.url: required when ownership.promotions is HEAD_OFFICE ('<value>')`. Step 4: the same for `ownership.loyalty=HEAD_OFFICE`; step 6 for `ownership.catalogue=HEAD_OFFICE`; step 7A for `ownership.supply=HEAD_OFFICE` (`NodeOwnership.COPIES_DOWN_DOMAINS` is `CATALOGUE`, `PROMOTIONS`, `LOYALTY`, `SUPPLY`). A head office keeps its own message for an owner `HEAD_OFFICE`. Known case: a franchise customer (catalogue and supply derived `HEAD_OFFICE`) that also sets `headoffice.url` gets the job without a handler: the catalogue handler needs `NodeOwnership.isCatalogueFromHeadOffice` (an explicit value, no ERP), so it never pulls the catalogue (step 6, "Catalogue owned by the head office").

**Head office side** (package `headoffice`, `@ConditionalOnInstallation(HEAD_OFFICE)`):

| Table (entity) | Content |
|---|---|
| `ho_down_sequence` (`HoDownSequence`) | One row per domain: `last_version`, the domain's last change number. 3.1.1: read and incremented by native queries, the domain cast to varchar (`HoDownSequenceRepository`), so SQL Server seeks the domain's own row: a pull of one domain never waits behind a writer of another (with the driver's nvarchar it scanned the table, and a store's LOYALTY, PROMOTIONS and SUPPLY pulls timed out, HTTP 500, while a catalogue writer held the CATALOGUE row) |
| `ho_down_change` (`HoDownChange`) | One row per (`domain`, `record_code`, `store_id`), `store_id` null = every store (also stores created later); `change_version` = the number of the record's last change for that store. Unique `uk_ho_down_change`, index `ix_ho_down_change_pull` (`domain`, `change_version`, `store_id`, `record_code`; 3.1.0, it replaces `ix_ho_down_change_version`): a pull reads the changes after its cursor in the index alone, the domain cast to `varchar` in `findChanged` (a native query) so SQL Server seeks it. 3.7.0 (loyalty members step 2c): the rows themselves ordered as the index (`change_version, store_id, record_code`), no `group by`: SQL Server stops after the page (a page of 100: 26 reads, 4 ms, whatever is left after the cursor; the grouped query read and sorted all of it, 158,988 rows and 205 ms with 198k members). A code with an every-store row and a store row may come at each of its numbers: once per page (the feed dedupes), possibly again in a later page (the same copy, applied unchanged). A number belongs to one code, so a page ending between two rows of one number has already given that code |

- `CopiesDownFeed.recordChange(domain, code, stores)`, called inside the writer's transaction (`Propagation.MANDATORY`): increments the domain's number (`update ... set last_version = last_version + 1`, the row stays locked until the commit, so one domain's numbers are given in commit order), then moves the rows of the stores concerned to it. A change of targets passes the old and the new stores together (`StoreTargets.union`): a store taken off gets the code as removed.
- "Changed" covers created, edited, activated or deactivated, deleted, and targets changed: each is one `recordChange`.
- **Cursor**: the change number, made from the head office data only; never a clock. A pull reads the domain's committed number first (the horizon), then the codes changed for the store (its rows and the every-store rows) after the cursor and up to the horizon, oldest first. A change committed during the pull has a higher number and comes with the next pull. A cursor above the horizon (head office database restored) starts again from 0.
- Startup (`ApplicationReadyEvent`): each served domain gets its sequence row, and each existing record without a change row gets one with its targets (backfill: promotions created before step 3 reach every store). Step 6 (a catalogue holds thousands of records): the records without a row are written in chunks of 500 (`CopiesDownFeed.BACKFILL_CHUNK`), each chunk in its own transaction with one update of the sequence (`HoDownSequenceRepository.incrementBy`); each record still gets its own number in the order of `currentTargets`, so the rows are exactly those of one `recordChange` per record (`CopiesDownFeedTest.backfillGivesTheSameRowsAsBefore`, promotions and loyalty). A start stopped in the middle goes on at the next start. On a head office whose catalogue comes from the ERP, the catalogue's targets of an ERP item and its barcodes are the stores of its points (none: no row; "Stock points", stock point copies step 4). Before the backfill, the upgrades of the rows run (`CopiesDownUpgrade`, stock point copies step 5).
- One `DownDomainProvider` per domain: `load(store, codes)` answers the copy of each code that exists and is addressed to the store; any other code is answered as removed.

**Ticket templates** (3.5.0, ticket templates step 5; `docs/modules/ticket-templates.md`, "The head office"): the domain `TICKET_TEMPLATES` is a domain of the copies down only: `DataDomain` gives it no property key (no `ownership.ticket_templates` line), and the ownership code (the lines read, the startup summary, `GET /config`, the heartbeat's report, `isHeadOfficePullSet`) loops over `DataDomain.ownershipDomains()`, the five of before; `ownerOf(TICKET_TEMPLATES)` is `LOCAL`. Whether a store takes them is the switch `managesTicketTemplates` of its row, sent with the heartbeat.
- Head office: `TicketTemplateDownProvider` (`HEAD_OFFICE`): a record per document that has a template saved at the head office, its code the document type (`SALE`, `SESSION_REPORT`...), for every store (`StoreTargets.all()`); the copy is the template as saved (`TicketTemplateService.copyForStores`: a thank-you or footer text left null is sent as the built-in one, a null meaning at a store its own Company Information's; no identity is sent). A save or a reset at the head office is a change in its transaction (`TicketTemplateChanges`); a reset's code is answered as removed. The startup backfill gives a row to each saved template.
- Store: the puller, its job and `DownRecordLog` are on every linked store since 3.5.0 (`@ConditionalOnInstallation(LINKED_TO_HEAD_OFFICE)`: the templates may come to any of them); a handler has `active()` (default true), and the puller skips an inactive one (no request, no cursor). `TicketTemplateDownHandler` (`LINKED_TO_HEAD_OFFICE`) is active while the switch is on: a record saved as the document's `ticket_template` row, `origin = HEAD_OFFICE`, read leniently (a later version's blocks or options dropped; a document this version does not know is waiting); a removed code deletes the row received (the built-in default prints). A store without `headoffice.url` has none of these beans.
- The switch at the store: `TicketTemplatesManaged` (`LINKED_TO_HEAD_OFFICE`) saves it in `hol_link_right` (code `TICKET_TEMPLATES_MANAGED`), so it holds after a restart and while the head office is unreachable (never received: off; an answer without it, an older head office, keeps the saved value). Off → on: the cursor of `TICKET_TEMPLATES` deleted (everything pulled again) and the replacement marked waiting (`hol_link_right` code `TICKET_TEMPLATES_REPLACE`); the same heartbeat pulls the domain. Only when a page of the head office is in hand (`TicketTemplateDownHandler.apply`, an empty page too, before its records: `TicketTemplatesManaged.replaceIfWaiting`), in one transaction: each template of the store's own copied, dated, to `ticket_template_saved` (db/3.5.0; written, never read: a recovery by hand), deleted, the marker cleared, event `TICKET_TEMPLATES_MANAGED_ON` (Alert). Not delivered (head office unreachable): the store's own keep printing until the first pull delivered; turned off meanwhile: the marker dropped, nothing touched. While managed, `HeartbeatJob` pulls `TICKET_TEMPLATES` after each ONLINE answer (`CopiesDownPuller.runDomain`, same ho-link thread; nothing new: no exchange row), so a save or reset at the head office arrives within the heartbeat's rhythm; the other domains keep the copies down's. On → off: the templates received kept (no ticket changes), `origin` back to `LOCAL`, editable; event `TICKET_TEMPLATES_MANAGED_OFF`.
- Versions: a store older than 3.5.0 never pulls the domain and ignores the heartbeat field; a 3.5.0 store pulls it only while its switch is on, which an older head office never sends.

**Voucher uses** (3.7.0, exchange step 3, part 3f; `docs/roadmap/exchange.md`, "Part 3f"): the domain `VOUCHER_USES` is a domain of the copies down only (no ownership line), placed after `TICKET_TEMPLATES`.
- Head office: a ticket copy's voucher payments confirm the sale's holds in the copy's transaction (`HoVoucherUseConfirmer`, after `SalesCopyReceiver.saveTicket`): a checked payment confirms the use keyed (using store, sale number, voucher) with the copy's amount (already confirmed: nothing; no live hold: recorded `CONFIRMED`, WARN); a voucher payment without its store releases a `HOLD` of the same key (`released_by` `SALES_COPY`: the store went on leniently and reports the use itself). A use confirmed by another store than the issuing one is recorded for the issuing store alone, code `USE:<id>` (`HoVoucherUsesDownProvider`, `HEAD_OFFICE`; the backfill targets each confirmed use's issuer).
- Heartbeat answer: `voucherUsesVersion`, the last `VOUCHER_USES` change addressed to the store (`CopiesDownFeed.lastVersionForStore`), absent when none. After the step 3 screen test: an ONLINE answer whose version is above the store's cursor pulls `VOUCHER_USES` at once (`HeartbeatJob.pullVoucherUses`, `CopiesDownPuller.runDomain`), so the store's balance of its own vouchers (the one its offline leniency uses) follows within the heartbeat, not the copies down's 30 minutes; no version or the cursor there: nothing; a failure never changes the heartbeat's result.
- Store: `VoucherUsesDownHandler` (`LINKED_TO_HEAD_OFFICE`) is active while the vouchers switch is on, or while its cursor is below the announced number (a switch turned off still receives what waits; a store that never took part makes no call). Each new (voucher, store, sale) raises the voucher's `used_amount` and `checked_used_amount` together (never reported back in its copies), under the voucher's lock, and is kept in `return_voucher_use` (store code and name, sale number, amount, used and confirmed dates; unique (voucher, store, sale)); sent again: unchanged; a voucher not at the store: an error of the record. A use taking the voucher above its amount (it was also used at the store without the head office's check) is applied as it is, with a WARN and the Alert `VOUCHER_OVER_USED` (after the step 3 screen test). The store's return detail gives `returnVoucher.overUsedAmount` and marks `notChecked` on its own tickets paid without the check when the voucher was used elsewhere; its Retours list (`GET /return-header/history`) gives `usedElsewhereCount` / `usedElsewhereAmount` per voucher used in other stores (the list's page read in one query by `ReturnHistoryRows`, F8).
- "Bons du réseau" (3.7.0, part 3g; `HoNetworkVouchersAPI`, `HoNetworkVouchers`, page `NetworkVouchers.vue` under Ventes): `GET /admin/headoffice/vouchers` (storeId, status OPEN / USED_UP / OVER_USED / CLOSED on `displayStatus`, number: a part, any case; page, size 20, max 100) → `{content, totalElements, page, size, summary}`: each voucher with its store, return number, voucher and expiry dates, amount, used and given up (the issuing store's reports), held and confirmed (the uses through the head office), rest (the registry's rest less every HOLD and CONFIRMED use, as the stores are answered; below 0 when over-used, not capped since the step 3 screen test), `overUsedAmount`, status (stored, read by the stores' check), `displayStatus` (OVER_USED below 0, USED_UP at 0, else the stored OPEN or CLOSED; `HoVoucherRepository.VIEW` filters on the same rules), source and its uses (store, sale number, amount, status, held / confirmed / released at, released by); `summary`: open vouchers (something left on them), over-used vouchers, uses held, uses confirmed, holds not confirmed after `afterHours`. `HoVoucherRegistry` writes one WARN line when a return copy or a snapshot raises the issuing store's used amount and takes the voucher below 0 (no event: the event log stays the stores'). Right `read:admin-headoffice-vouchers` (given to ADMIN; 403 `VOUCHER_HOLDS_FORBIDDEN`, `params.permission`).
- Holds never confirmed (`HoVoucherHoldsAPI`, head office users): `GET /admin/headoffice/voucher-holds/unconfirmed` → `{afterHours, holds}` (store, voucher and its store, amount, sale number, held at, age in hours; right `read:admin-headoffice-vouchers` since 3g, was `read:admin-headoffice-stores`); `POST /admin/headoffice/voucher-holds/{id}/release` releases one by hand (right `write:admin-headoffice-voucher-holds`, given to ADMIN; `released_by` the login; event `VOUCHER_HOLD_RELEASED` where the event log is on). Refusals: 403 `VOUCHER_HOLDS_FORBIDDEN` (`params.permission`), 404 `VOUCHER_HOLD_UNKNOWN`, 409 `FOREIGN_VOUCHER_USE_CONFIRMED`.
- A store taking part whose reported sales upstreams are known and without `HEAD_OFFICE` is refused another store's voucher on `GET /ho/vouchers/{number}` and any hold: 409 `FOREIGN_VOUCHER_NO_SALES_PUSH` (`params.storeCode`); `GET /admin/headoffice/stores` rows carry `foreignVouchersWithoutSalesPush` (read only).

**Conventions** (3.6.0, conventions step 6, part D1; `docs/modules/conventions.md`, "Step 6: the head office"): the
domain `CONVENTIONS` is a domain of the copies down only too (no ownership line: the conventions follow
`ownership.promotions`), placed before `PROMOTIONS` so a store pulls a convention before the promotions reserved to it.
`HoConventionService` serves it on every head office, the module on or off: `CONV:<code>` and `CARD:<number>`, every
store; the cards of a generation, an import or a block recorded in one `recordChanges`. The store's
`ConventionDownHandler` (part D2) exists where `ownership.promotions=HEAD_OFFICE`, the module on or off; it asks 500
codes per page (`DownHandler.pageSize`; the other domains 100) and applies a page in one transaction.

**The discounts per item in the stores** (3.12.0, ZEN; what a discount is: `docs/modules/pricing.md`, "A discount per item"):
the domain `ITEM_DISCOUNTS` is a domain of the copies down only too (no ownership line: the discounts follow
`ownership.promotions`), last of the list.
- A record is one code, an ERP item number or an item code, with all its rows in force and planned:
  `{"code":"70061","discounts":[{"percentage":20.00000000,"startDate":"2026-12-23","endDate":"2027-01-31"},{"percentage":30.00000000,"startDate":"2027-02-01"}]}`
  (no `endDate`: permanent). A code without such a row is answered as removed. Every store receives everything.
- Head office: `ItemDiscountChanges`, the only writer (import, one item, removal), records the codes really changed in the
  transaction of the change (one `recordChanges`, in batches). `ItemDiscountDownProvider` serves them. The discounts written
  before this step get their change rows at the start (the backfill above).
- **Heartbeat answer**: `itemDiscountsVersion`, the last change number of the domain (`CopiesDownFeed.lastVersion`), absent while
  there never was a discount. The store asks for the domain only when it was told a number, and at a heartbeat only when its cursor
  is not that number: a customer without discounts, or a head office older than 3.12.0, gets no request and no error. So a change is
  in the stores at their next heartbeat (3 minutes), not at the copies down's 30; "Run now" on `COPIES_DOWN` brings it at once.
- **What each store has**: once it was told there are discounts, the store's heartbeat says `itemDiscountsVersion`, the last change it
  has (its cursor, 0: none yet). After a pull that worked its next heartbeat comes 5 s later, so the head office knows at once. Kept in
  `ho_store.item_discounts_version` and `item_discounts_received_at` (the head office's clock, only when the number changes; section
  `item-discount-stores` of `db/3.12.0/update.sql`); a heartbeat that says nothing (a store that just started) changes neither.
  `GET /admin/headoffice/item-discounts/stores` (right `read:admin-headoffice-stores`), one call for the Stores page, two queries for all
  the stores: `[{"storeId":4,"code":"STORE-C","state":"RECEIVED","receivedAt":"2026-12-24T10:05:11"}]`; `RECEIVED` (it has the last change),
  `WAITING`, `TOO_OLD` (before 3.12.0), `NOT_FOLLOWING` (it decides its promotions), `UNKNOWN` (never connected); `[]` while there never was
  a discount. The page says it only with `itemdiscount.enabled` and a store that takes them: the state and the date
  in the details (eye button), and under the status the orange badge "Remises non reçues" for `WAITING`, or `TOO_OLD` when the store's
  promotions are the head office's.
- Store: `ItemDiscountDownHandler` (`PROMOTIONS_FROM_HEAD_OFFICE`), pages of 500 codes, 10 pages per run. While more is waiting the
  heartbeat comes back after 5 s. A page is one transaction: it reads the codes' rows, writes only what differs (origin
  `HEAD_OFFICE`), then `ItemDiscounts.written()`. A failure, or a record that cannot be read, refuses the whole page: one `ERROR` row,
  the cursor stays, pulled again at the next cycle. The same page again writes nothing. A code no item has yet is kept: the prices
  look for the item's code and ERP number at each sale, so it works when the item arrives.
- The table is locked while a page is written (about 50 ms, 270 ms at most measured): a price waits for it, never fails on it.
- No tracking row per record: a page is one line of the exchange log. The domain is not in the counts of "Données échangées"
  (`DownHandler.tracked`), where it could only show zeros.
- The store has no screen and no endpoint that writes a discount.
- `ownership.promotions` back to `LOCAL`: as the promotions received, the rows stay and go on applying. A promotion can then be
  changed at the store, a discount per item cannot: before the switch, remove them at the head office (or give them an end date) and
  let the store receive it.
- **The head office's database restored from a backup**: at their next heartbeat the stores take back the percentages of the backup, and
  they keep the discounts given after it. The stores are closed before the restored head office starts: the steps are in
  `deploy-note.md`, "A head office database restored from a backup".
- **Versions**: a store older than 3.12.0 never asks for the domain; updated, it receives everything at its first heartbeat.
  `GET /admin/headoffice/item-discounts/stores-without` gives the active stores that will not receive them (`pricing.md`).

Measured on SQL Server (temporary tables, 20,000 item codes of ZEN's catalogue, no network time): recording the changes adds 1.4 to
3.1 s to the confirmation (3.4 to 3.7 s before, 5.0 to 7.5 s after); 40 pages, read in 22 to 44 ms and applied in 41 to 77 ms each,
2.6 to 4.9 s of work in all, about 20 s with the 5 s pauses, from the first heartbeat. Prices of five items asked all the time meanwhile:
median about 1 ms as without pages, 43 to 61 ms or more for the slowest 1 %, 137 ms at most, none refused.

Tests: `ItemDiscountsRoundTripTest` (network-tests: import, feed, heartbeat, pages, price), `HeadOfficeClientTest`,
`HoVoucherConfirmTest` (the heartbeat answer).

**`GET /ho/down/{domain}?cursor=&limit=`** (`HeadOfficeDownAPI`, `/ho/**` chain: store key, then license). `domain` any case (`promotions`). `cursor` blank for the first pull. `limit` codes per page, default 100, at most 500 (0 or less: 100).

| Case | Answer |
|---|---|
| OK | 200 `{"domain":"PROMOTIONS","records":[...],"removed":["P7"],"cursor":"42","more":false}` (`CopiesDownAnswerDTO`); records by business codes, never a database id |
| `more` true | another page waits; `cursor` is the number of the page's last code |
| Cursor not a whole number ≥ 0 | 400 `{"error":"Invalid cursor '<value>': send back the cursor of the last answer"}` |
| Domain unknown or without copies down | 404 `{"error":"No copies down for domain '<value>'"}` |

**Store side** (package `store/holink`):
- `HeadOfficeClient.pull(domain, cursor, limit)`: `GET` with the two store headers, the cursor encoded strictly. Same failure states as the heartbeat; a page without a cursor, with a cursor over 200 characters or of another domain is `ERROR` "unreadable answer".
- `hol_down_cursor` (`DownCursor`): one row per `domain`, `cursor_value` (200) saved exactly as received and sent back unchanged.
- `CopiesDownPuller`, run by the job `COPIES_DOWN` (`CopiesDownJob`, order 3, after the sales push, first run 25 s after the start, default frequency `headoffice.pull.interval-seconds`, 1800: a change of the head office, e.g. a new promotion, may take up to 30 minutes to arrive; the "Run now" button ("Exécuter") of this job on the store's page `/admin/holink/jobs` brings it at once; the frequency is editable there like the other jobs'). Per domain, in `DataDomain` order:
  0. `prepare()` (step 6, nothing by default): the catalogue gives the head office price back to the own prices when the right is off. Runs also when the head office is unreachable; a failure is one `ERROR` row.
  1. `deactivateLocal()`: the handler sets inactive the active local records of the domain (they are kept); when there were some, one exchange log row (`WARNING`, records = how many, `<DOMAIN>: <n> local records set inactive: the domain is owned by the head office`).
  2. Pages of 100 codes: pull, `apply(records, removed)` by the domain's `DownHandler`, then save the page's cursor. Up to 10 pages per cycle and no new page after 20 s; while `more` stays true the next cycle comes 5 s later.
  3. `retry()`: the handler applies again what it could not apply earlier (task 3.5), at every cycle, also when the head office is unreachable.

| Outcome of a pull | Store |
|---|---|
| Delivered | Records saved, removed codes handled, then the cursor saved. Exchange row only when the page had records or removed codes: `SUCCESS`, or `WARNING` with the first problem (`<DOMAIN>: <code>: <reason>`) |
| Nothing new | No change, no exchange row |
| Unreachable, 401, 402, other status, unreadable answer | Nothing changes: no record, no cursor; the store keeps its last copy. One `ERROR` row, 0 records, `<DOMAIN>: <state>: <message>` |
| The handler cannot apply the page (database) | Cursor not moved; one `ERROR` row; the page comes again |
| Cursor not saved | One `ERROR` row; the page comes again and applying it again changes nothing |

- Job run: `SUCCESS`, `WARNING` (records waiting or in error) or `ERROR` (not delivered, not applied); message per domain, e.g. `PROMOTIONS: 3 applied, 1 unchanged, 1 removed, 0 waiting, 0 in error`, `PROMOTIONS: nothing new` (3.6.0: `CONVENTIONS: nothing new (conventions also arrive with each heartbeat)`, as the heartbeat pulls them after each ONLINE answer and this job usually finds them already received), `PROMOTIONS: not delivered, the store keeps its last copy (OFFLINE: ...)`.
- Log (store): INFO when a pull brought something, when local records were set inactive and when delivery fails or comes back; DEBUG otherwise.

**Settings** (store): `headoffice.pull.interval-seconds`, default `1800` (30 minutes), a whole number of seconds at least 1, checked only when `headoffice.url` is set.

### Promotions owned by the head office (step 3)
A promotion created at the head office reaches the chosen stores and applies at their tills; the promotion engine is not changed (it reads the store's `promotion` table). Store side: `ownership.promotions=HEAD_OFFICE` with `headoffice.url`. Write guards and the `origin` column: `docs/modules/promotion.md`.

**Head office: target stores** (task 3.3, head office only data, no column on `promotion`):
- Table `ho_promotion_store` (`HoPromotionStore`): `promotion_id`, `store_id` (plain ids), unique `uk_ho_promotion_store`. No row: every store (the default, including stores created later). Rows: only those stores. An empty list is refused. A change of list keeps the rows of the stores that stay and only deletes or inserts the others (L2 fix: Hibernate flushes inserts before deletes, so deleting and inserting the same key in one transaction broke the unique key).
- `HoPromotionService` (`@ConditionalOnInstallation(HEAD_OFFICE)`) is the `PROMOTIONS` provider of the feed and implements `PromotionHeadOfficeHooks`, which `PromotionService` calls on a head office only (`ObjectProvider`, no bean on a store):
  - `PromotionService.save` (create, edit, activate, deactivate through `POST`/`PUT /promotion`): a change for the promotion's stores; a code changed (unused promotion) also records the old code, so its stores remove it.
  - `PromotionService.deleteById`: a change for its stores (they get a removal), its target rows deleted.
  - Target change: a change for the old and the new stores together.
  - `getUsageCount` adds `networkUsageCount(code)`: the consolidated tickets (`ho_ticket.promotion_code`) and lines (`ho_ticket_line.promotion_code`) of every store with that code. A head office never sells (its own count is 0), so the edit lock of a used promotion and the delete refusal work for the whole network. Known limit: a store's local promotion that has the same code counts too (stricter lock, never looser).

**Admin API** (`HoPromotionTargetAPI`, `/admin/headoffice/promotions`, JWT, head office only):

| Request | Answer |
|---|---|
| `GET /targets` | `[{promotionId, code, allStores, storeIds, stores: null}]`, one per promotion (the list column) |
| `GET /{id}/targets` | `{promotionId, code, allStores, storeIds, stores: [{id, code, name, active}]}` (stores sorted by code), 3.11.0 `storesWithoutExtra: [{id, code, name, appVersion}]` for a promotion with a "Remise supplémentaire": its active stores too old to give it; 404 `{"error":"Not found"}` |
| `PUT /{id}/targets` | Body `{"allStores": true}` or `{"allStores": false, "storeIds": [1, 2]}`. 200 with the view above; 400 `{"error":"Choose every store, or at least one store."}` (empty list, or no body) or `{"error":"Unknown store id(s): [9]"}`; 404. Unchanged targets record nothing |
| `POST /` | Body `{"promotion": {...as POST /promotion...}, "allStores": false, "storeIds": [1]}`; targets absent: every store. Creates the promotion and its targets in one transaction, so no store outside the list ever hears of it. 201 `{promotion, targets}`; 400 `{"error"}` for invalid targets or promotion (e.g. an empty ITEM_GROUP); 500 `{"error"}` otherwise |

The head office page creates a promotion for a list with `POST /admin/headoffice/promotions`. Created with `POST /promotion` and then given a list, the other stores would get a removal of a code they never applied (harmless, but noise in their exchange log). Editing a promotion stays `PUT /promotion/{id}`; deleting `DELETE /promotion/{id}`.

**Payload** (`PromotionCopyDTO`, `core/link/dto`, by codes only, never a database id): `code`, `name`, `description`, `promotionType`, `scope`, `itemCode`, `itemFamilyCode`, `itemSubFamilyCode`, `itemCategoryCode`, `itemSectionCode` (3.1.0, scopes CATEGORY / SECTION, resolved in the store's copied catégories / sections, missing = WAITING as a family; `docs/modules/promotion.md`), `groupItemCodes` (sorted), `getItemCode` (benefit item), `navItemNo`, `getNavItemNo`, `groupNavItemNos` (sorted; 3.1.0, targets on every variant of an ERP item number, copied as they are, never WAITING; `docs/modules/promotion.md`), `minimumQuantity`, `minimumAmount`, `benefitType`, `discountPercentage`, `discountAmount`, `freeQuantity`, `startDate`, `endDate` (`yyyy-MM-dd`), `requiresCode`, `dayOfWeek`, `timeStart`, `timeEnd` (`HH:mm:ss`), `priority`, `active`; 3.6.0 (conventions step 6, D4) `conventionCode`, only for a promotion reserved to a convention (absent from a public one's JSON), sent only to a store reporting 3.6.0 or later (`docs/modules/promotion.md`, "Promotions reserved to a convention at a head office"); 3.11.0 `extraDiscountPercentage`, `extraStartDate`, `extraEndDate`, only for a promotion with a "Remise supplémentaire": a store older than 3.11.0 gets the promotion without them, never its removal, and the promotion again when its heartbeat reaches 3.11.0 (`docs/modules/promotion.md`, "From a head office to its stores"). Unknown fields are ignored. `PromotionCopyDTO.of(promotion)` builds it on both sides: two promotions with equal copies are the same promotion.

Known limit: the copy names its item, family, sub-family and benefit item by code at the moment of the pull. A code renamed at the head office (an item or family code changed after the promotion was sent) does not send the promotion again: it travels with the promotion's next change (edit, target change). A store whose item kept the old code keeps applying the promotion as received; one whose item has the new code only gets it at that next change.

**Store: received promotions** (`PromotionDownHandler`, `@ConditionalOnInstallation(PROMOTIONS_FROM_HEAD_OFFICE)`), each record in its own transaction:

| Case | Store |
|---|---|
| New code | Saved with `origin=HEAD_OFFICE`, codes resolved to the store's item, family, sub-family, group items and benefit item (`PromotionService.saveReceived`: the normalisation of `save`, audit user `HEAD_OFFICE`) |
| Code of a `HEAD_OFFICE` promotion | Updated on the same row; the "used promotion" lock does not apply (the head office decides) |
| Same copy as the promotion the store has (compared by `PromotionCopyDTO`, after the normalisation) | Nothing written (`unchanged`) |
| Code of a local promotion | Not saved, `ERROR` `code already used by a local promotion of this store`; the local promotion is not touched. The head office admin changes its code. Retried at every cycle (applies if the local one is gone) |
| Item, family, sub-family or benefit item not in the store; ITEM_GROUP with none of its items (task 3.5) | Not applied: `WAITING`, reason `not in this store: item I9` (also `family F9`, `sub-family SF9`, `benefit item I7`, `group items I8, I9`). A promotion the store already has becomes inactive (the rest unchanged). Retried at every cycle from the copy kept in `hol_down_record`, without a new change from the head office: it applies by itself once the record exists |
| ITEM_GROUP with some items missing | Saved with the items the store has, `APPLIED` with the information `group items not in this store: I9` |
| Unreadable record, no code | Error; the next records go on |
| Removed: a `HEAD_OFFICE` promotion never used in a sale here | Deleted |
| Removed: used here | `active=false`, kept (an inactive one stays as it is); targeted again later: updated again (and active as sent) |
| Removed: a local promotion with that code, or no promotion | Nothing |

**Tracking** (task 3.5): table `hol_down_record` (`DownRecord`, `DownRecordLog`), one row per (`domain`, `record_code`), unique `uk_hol_down_record`: `record_name`, `status` (`APPLIED`, `WAITING`, `ERROR`), `reason` (1000), `info` (1000), `payload` (the copy last received, `NVARCHAR(MAX)`), `received_at` (store clock of the copy; a copy received again unchanged does not move it), `status_since`, plus `_BaseEntity` columns. A row is written only when something changed, so the same answer applied twice writes nothing. A removal deletes the row. Generic: later domains use the same table. The catalogue reads the rows of a page in one query (`DownRecordLog.rowsOf`, 3.1.0 speed fix) and tracks each record with them (`track(..., known)`): one read per page, not one per record (each read of one row scanned the table, the code being sent as `nvarchar`); a record that fails is read again before its `ERROR` row.
- Every cycle, after the pulls, `retry()` applies again the `WAITING` and `ERROR` rows (by code) from their copy; the codes the pulls of this cycle just applied are skipped. The retries run also when the head office is unreachable (they need only the store's data). A record still waiting keeps the job result `WARNING`; it writes no exchange log row (a retry is not a pull).
- Job counts: `applied`, `unchanged`, `removed`, `waiting`, `in error` cover the pulls and the retries of the cycle.

**Local promotions** (Zein's correction, 2026-10-03): at every cycle, before the pull, the active promotions whose origin is null or `LOCAL` are set inactive (kept, origin unchanged; `PromotionRepository.findActiveNotFrom`), with one exchange log row giving how many. While promotions are owned by the head office no write through the API can activate them again.

### Shared loyalty (step 4)
**Customer link of a member (known limit, 2026-10-07):** the head office resolves a member's customer code against its own customer table, which is empty in practice (customers stay each store's own; the head office Customers page is hidden), so the link does not travel; a copy without a link, or with a code unknown at the store, never erases the store's own link (`LoyaltyCopyWriter`). To be redesigned with shared customers: carry the code as text.

One member register for the network (design 2.3, 4.3; decisions of the step 4 prompt). A member enrolled in any store is known in every store, and the points earned anywhere are known everywhere. Nothing at the till depends on the head office being reachable: finding a member and earning work from the store's own copy; only enrolling (phone check), changing a member and, from step 5, spending, ask the head office.

**When it is active**: on a store with `ownership.loyalty=HEAD_OFFICE` and `headoffice.url` set (without the URL the store does not start, see "Copies down"). With loyalty `LOCAL` nothing changes: no new bean, `LoyaltyService` runs exactly as before (the four loyalty tests are unchanged). Every head office holds a register (owned there) and serves the `LOYALTY` domain; a store that keeps its loyalty local never pulls it.

**Shared code** (`service` package, used by both sides):
- `LoyaltyNetworkHooks`: what shared loyalty adds to `LoyaltyService`, implemented by one bean at most: `HoLoyaltyService` on a head office, `StoreLoyaltyHooks` on a store whose loyalty is owned by the head office (part 2). `LoyaltyService` calls it only when present (`@Autowired(required = false)`, null in the tests that build the service by hand): the card number of a new member, which members count for the phone uniqueness, before and after a member is saved (created, edited, toggled, linked to a customer, adjusted), after a program is saved and before it is deleted. In the sale only `redeemPoints` calls it (step 5, `beforeRedeem`, before anything is written: a store may need a fresh balance); `earnPoints` and `applyReturn` do not.
- `LoyaltyCardNumbers`: `LYL-HO-000001` at the head office, `LYL-<store code>-000001` at a store (code trimmed, uppercase), each the highest number of its prefix plus one (a LIKE with `!` escaping `%`, `_`, `[`; 3.7.0: one SQL `MAX`, `LoyaltyMemberRepository.findMaxCardSequence(pattern, prefixLength)`, for these prefixes and for loyalty `LOCAL`'s `LYL-000001`; before, every card of the prefix was loaded: `docs/modules/loyalty.md`, "Members: indexes, names, search, numbering (3.7.0)"). A store whose code is `HO` would take the head office's numbers: the Stores API refuses that code.
- `LoyaltyLedger`: how a movement changes a balance and the totals, the rules of `LoyaltyService`: `EARNED` adds, `REDEEMED` and `REVERSED` remove, `ADJUSTED` adds or removes (sign from the row's balance before and after); never below zero, what could not be removed is the overspend; `REVERSED` lowers the earned total, `REDEEMED` raises the redeemed total by what was removed, an `ADJUSTED` addition linked to a sale (points given back after a return) lowers the redeemed total, a manual one raises the earned total.
- `MemberFunctionCodes`: the member function travels by code; the receiving side uses its own function of that code and creates it (code and name as received) when missing.
- `origin` (`RecordOrigin`, `VARCHAR(20)`, null = `LOCAL`) on `loyalty_member` and `loyalty_program` (`ddl-auto`; never read from JSON on the program): `HEAD_OFFICE` marks the network register at a store (part 2).

**Head office side** (package `headoffice`, `@ConditionalOnInstallation(HEAD_OFFICE)`):
- The program, the members and the ledger are the existing loyalty tables and pages (loyalty is owned there). `HoLoyaltyService` is the `LOYALTY` provider of the copies down feed and the hooks of `LoyaltyService`: every change made through the pages (member created, edited, toggled, linked, points adjusted; program created, edited, closed, deactivated, deleted) is recorded for every store. Cards created there are `LYL-HO-000001`; every member counts for the phone uniqueness (the register is the network's).
- **Copies down**, domain `LOYALTY`, every store (`StoreTargets.all()`): record code `PROGRAM:<program code>` for the program (`LoyaltyProgramCopyDTO`: `kind` `PROGRAM`, the fields of the program, `earningTiers` sorted, `active`; only an active program is answered, a closed or deleted one is answered as removed) and `MEMBER:<card>` for each member (`LoyaltyMemberCopyDTO`: `kind` `MEMBER`, `cardNumber`, names, `phone`, `email`, `birthDate`, `memberFunctionCode` and name, `customerCode`, `loyaltyPoints`, `totalPointsEarned`, `totalPointsRedeemed` as the head office holds them, `active`, `enrolledAt`). By codes only, never an id. Startup backfill: the active programs and every member existing before step 4 reach every store.
- Tables (head office only data, prefix `ho_`, `ddl-auto`):

| Table (entity) | Content | Key |
|---|---|---|
| `ho_loyalty_alias` (`HoLoyaltyAlias`) | A card a store enrolled for a phone that already had a card: not a member, an inactive alias of `member_id`; `store_id` that enrolled it | Unique `uk_ho_loyalty_alias_card` (`card_number`) |
| `ho_loyalty_movement` (`HoLoyaltyMovement`) | A movement received from a store, applied once: card as sent, `member_id` applied to, `type`, `points`, `delta`, `overspend_points`, `sales_number`, `return_number`, `program_code`, `store_date`, `transaction_id` (the ledger row) | Unique `uk_ho_loyalty_movement_store_key` (`store_id`, `store_key`); index on `member_id` |

**Endpoints** (`HeadOfficeLoyaltyAPI`, `HoLoyaltyReceiver`, under the `/ho/**` chain: store key, then license; the store is the principal). Each record in its own transaction, one at a time (phone checks and balances are read then written), so a bad record is rejected with its reason and the next ones go on; every change is recorded for every store.

| Request | Body | Answer |
|---|---|---|
| `POST /ho/loyalty/members` | JSON array of `LoyaltyMemberCopyDTO` (members the store enrolled, balance 0) | `{"results":[{cardNumber, accepted, message, outcome, survivingCardNumber, member}]}` (`LoyaltyMemberResultDTO`), batch order |
| `POST /ho/loyalty/movements` | JSON array of `LoyaltyMovementCopyDTO`: `key` (the store's `loyalty_transaction` id), `cardNumber`, `type`, `points`, `delta` (signed), `salesNumber`, `returnNumber`, `programCode`, `date`, `expiryDate`, `description`, `createdBy` | `{"results":[{documentNumber: key, accepted, message}]}` (`SalesCopyAnswerDTO`) |
| `GET /ho/loyalty/members/by-phone?phone=` | — | `{"found": true, "member": {...}}` (the card holding the normalized phone, the active one first, as the duplicate message names it), or `{"found": false, "member": null}` (also for a blank number) |
| `PUT /ho/loyalty/members/{cardNumber}` | `LoyaltyMemberEditDTO`: `firstName`, `lastName`, `phone`, `email`, `birthDate`, `memberFunctionCode`, `memberFunctionName`, `customerCode`, `active` (null: unchanged) | 200 the member (`LoyaltyMemberCopyDTO`). 403 `{"error":"This store may not change loyalty members: the head office gives the right on its Stores page."}` without `canEditMembers`; 404 unknown card (an alias edits its surviving member); 400 names or function missing, phone missing or not 8 digits; 409 phone of another card (`Ce numéro est déjà utilisé par la carte ...`, the text of `LoyaltyService`) |

Members up (outcome):

| Case | Head office |
|---|---|
| New phone | `CREATED`: the member with the store's card number, balance 0 (its points arrive as movements), `created_by` `STORE:<code>`, `created_at` = the store's `enrolledAt`, function by code (created when missing), customer by code (or none) |
| Card already a member (sent again) | `EXISTS`, nothing written |
| Phone already on another card (the active one first; deactivated cards count, as in today's rule) | `MERGED`: the card becomes an alias of that member (`ho_loyalty_alias`), `survivingCardNumber` names it, `member` is that member; sent again, the same answer and no second alias |
| No card number, no first or last name | Rejected with the reason |

Movements up:
- Applied once: a key already received from that store is answered `accepted` with `already applied` and changes nothing (the member is recorded again, so the store gets it at its next pull). The same key from another store is another movement.
- To the member of the card, or of the member an alias card was merged into. Unknown card: rejected `unknown card <card>: the member has not reached the head office yet` (the store retries).
- `LoyaltyLedger.apply` with the store's `delta` (computed from the type when absent); never below zero, the overspend is kept in `ho_loyalty_movement.overspend_points`, in the ledger row's description and in a WARN line (the report comes in step 5).
- One `loyalty_transaction` row per movement at the head office (the ledger the pages show): the type and points sent, the head office balance before and after, the program by code, `created_by` `STORE:<code>`, description `Store RS01, sale #<n>, return #<n>, card <alias>, (overspend: n points could not be removed): <the store's description>`, cut to 500.
- A manual adjustment (`ADJUSTED` without a sale number) needs `canAdjustPoints`: rejected otherwise (`this store may not adjust points (right off on the head office Stores page)`). Points given back after a return (`ADJUSTED` with a sale) do not.
- Log (head office): one INFO line per batch (`Head office: 3 loyalty movements received from store 'RS01' (3 accepted, 0 rejected)`), a WARN line per rejected record and per overspend, an INFO line per merge.

Step 5, two more store calls (same chain, `HoLoyaltyReceiver`):

| Request | Answer |
|---|---|
| `GET /ho/loyalty/members/{cardNumber}` | 200 the member as the head office holds it now (`LoyaltyMemberCopyDTO`, the fresh balance a till asks for when a member is selected); an alias card answers its surviving member; 404 `{"error":"Unknown card ... at the head office"}` |
| `POST /ho/loyalty/members/{cardNumber}/adjust` | Body `{"delta": 50, "reason": "...", "adjustedBy": "cashier1"}` (`LoyaltyPointsAdjustDTO`). Needs `canAdjustPoints`: 403 `{"error":"This store may not adjust points: the head office gives the right on its Stores page."}`. Applied with the head office's own `LoyaltyService.adjustPoints` (an `ADJUSTED` row, never below zero) by `STORE:<code> (<user>)`, so it is the same as an adjustment made on the head office page, and every store gets the new balance. 200 the member; 400 delta 0 or no reason; 404 unknown card. Nothing is written at the store except the answer: no store movement, so nothing is sent twice |

**Overspend report** (step 5, `HoLoyaltyReportService`, `HoLoyaltyReportAPI`, JWT, head office only). A store spends against its own balance, never blocked by default; a removal that reaches the head office when the balance is already lower stops at zero, and the points missing are kept on its `ho_loyalty_movement` row (`overspend_points`). A movement sent again is not applied again, so it is listed once.

| Request | Answer |
|---|---|
| `GET /admin/headoffice/loyalty/overspends?page=&size=&storeId=&dateFrom=&dateTo=&search=` | `{content, totalElements, totalPages, number, size}`, newest first (head office reception time). Filters and their rules as the consolidated sales lists (`ConsolidatedSalesService.HistoryQuery`: size 10 by default, 1 to 200; dates `yyyy-MM-dd` or `yyyy-MM-ddTHH:mm`, 400 otherwise); `search` contains, any case, on the card sent, the member's card and name, the sale and the return number. Row: `id`, `receivedAt`, `storeDate`, `storeId`, `storeCode`, `storeName`, `cardNumber` (as sent, may be an alias), `memberCardNumber`, `memberName`, `type`, `salesNumber`, `returnNumber`, `points` (asked), `overspendPoints` (missing), `transactionId` (the ledger row) |
| `GET /admin/headoffice/loyalty/overspends/count?dateFrom=&dateTo=` | `{"count": 2, "points": 45}` in the period, every period when absent (home page) |

Page permission `read:admin-headoffice-loyalty-overspends` (seeded on a head office ADMIN, 24 head office permissions; suggested route `admin-headoffice-loyalty-overspends`, path `/headoffice/loyalty/overspends`, menu Customers & loyalty).

Member edit from a store: a blank `memberFunctionCode` keeps the member's own function (a deactivation or a customer link sends the member as it is); a member with no function at all needs one (400).

**Store side** (package `store/holink`, all `@ConditionalOnInstallation(LOYALTY_FROM_HEAD_OFFICE)`: the URL set and `ownership.loyalty=HEAD_OFFICE`; none of these beans exists otherwise):

| Class | Role |
|---|---|
| `StoreLoyaltyHooks` | The `LoyaltyService` hooks: card `LYL-<store code>-000001` (`DEFAULT_LOCATION`, uppercase; empty: 409 `DEFAULT_LOCATION is empty in the general setup: the card number of a network member carries the store code.`); origin `HEAD_OFFICE`; a `hol_loyalty_member_copy` row `PENDING` in the transaction that creates the member; the phone unique among the members of the register held here (origin `HEAD_OFFICE`): the local cards switched off do not block a number |
| `StoreLoyaltyNetwork` | Enrol, and the member changes through the head office (below); `GET /loyalty/network` |
| `LoyaltyCopyWriter` | Writes what the head office sends: members by card, the program by code, merges, the local records switched off |
| `LoyaltyDownHandler` | The `LOYALTY` handler of the copies down (`PROGRAM:` and `MEMBER:` records, tracked in `hol_down_record`, errors retried every cycle) |
| `LoyaltyPushService`, `LoyaltyPushJob` | The job `LOYALTY_PUSH`: members, then movements, up |
| `LoyaltyNetworkAPI` | `GET /loyalty/network` |

**Enrol** (`POST /loyalty/member`, till and admin page; `LoyaltyAPI` calls `StoreLoyaltyNetwork.enrol`):
1. When the phone has 8 digits, `GET /ho/loyalty/members/by-phone` with the live timeouts (connect 2 s, read 3 s, `HeadOfficeClient.findLoyaltyMemberByPhone`, its own `RestTemplate`; the request thread waits for it).
2. Found: that member is saved here (origin `HEAD_OFFICE`, so the cashier finds it at once) and the answer is today's 409 `Ce numéro est déjà utilisé par la carte LYL-HO-000001 (SAMI BEN)` (with `, carte désactivée` for an inactive card). No card is created. The 409 body also names the card: `{"error": "...", "existingCardNumber": "LYL-HO-000001", "existingCardActive": true}` (`StoreLoyaltyNetwork.PhoneTakenException`); the same body when the phone belongs to a member of the register held here (checked before `LoyaltyService`). With loyalty `LOCAL` the 409 body stays `{"error": "..."}`.
   **Enrol switch** (decided 2026-10-04): with `enrolRequiresOnline` set for the store at the head office (last heartbeat answer), a phone check without an answer (unreachable, refused, timeout, 5xx) ends the enrol with 503 `{"error":"The head office cannot be reached: this store enrols a member only after the head office has checked the phone number. Try again later; the sale can go on without the card."}` (`StoreLoyaltyNetwork.ENROL_NEEDS_HEAD_OFFICE`); nothing is created. A phone that is not 8 digits is not checked and gets today's 400 first. Sales, earning, spending and finding a member are not concerned. Off (default, and while unknown before the first heartbeat answer): step 3 below, as tested at L2.
3. Not found, or no answer (unreachable, refused, timeout; an INFO line `Loyalty: phone not checked at the head office, checked here only (...)`): `LoyaltyService.createMember` as today, with the hooks above. Enrolling never fails because of the head office.
4. The `LOYALTY_PUSH` job sends the member up. A merge answer (the phone had another card in the network, enrolled elsewhere while this store was offline or before its pull) deactivates the card here and saves the surviving member; this card's movements go to it at the head office.

**Member changes** (`StoreLoyaltyNetwork`, called by `LoyaltyAPI` instead of `LoyaltyService`): `PUT /loyalty/member/{id}` (the form: function by id, sent as its code; customer by id, sent as its code), `PUT /loyalty/member/{id}/toggle-active` (the member as it is, function blank; `link-customer`, which no page called, closed in 3.12.0) go to `PUT /ho/loyalty/members/{card}` with the live timeouts; the head office answer is saved here and returned as today's `LoyaltyMemberDTO`.

| Case | Answer at the store (`{"error": ...}`) |
|---|---|
| Head office unreachable, refused (401, 402), 5xx, unreadable | 503 `The head office cannot be reached: changing a loyalty member needs it. Try again later.` |
| Store without `canEditMembers` | 403 with the head office text |
| Card not known there yet (enrolled here, not sent yet) | 409 `The head office does not know this card yet: it is sent within a minute. Try again later.` |
| Phone of another card of the network / bad data | 409 / 400 with the head office text |
| A local card switched off at the switch | 409 `This card is not in the network register (a local card switched off when loyalty moved to the head office).` |
| Unknown id, function or customer | 400 |

**Refused at the store** (`LoyaltyAPI`, before `LoyaltyService`): `POST`, `PUT`, `DELETE /loyalty/programs...` and `POST /loyalty/programs/{id}/deactivate` answer 409 `The loyalty program is managed by the head office.` Reads, search, the transactions pages and the POS are unchanged.

**Point adjustment from the store** (step 5; step 4 refused it): `POST /loyalty/member/{id}/adjust` (same body `{delta, reason}`, checked as before: 400 delta 0 or no reason) goes to `POST /ho/loyalty/members/{card}/adjust` with the live timeouts, the user's login as `adjustedBy` (`StoreLoyaltyNetwork.adjust`). Applied there only; the answer is saved here (head office balance + this store's movements not applied there yet) and the card is fresh. No movement is written here, so nothing goes up twice. 403 with the head office text without `canAdjustPoints`; 503 `The head office cannot be reached: adjusting points needs it. Try again later.`; 409 for a card not sent yet or a local card.

**Fresh balance at the till** (step 5, `GET /loyalty/member/{id}/fresh`, `StoreLoyaltyNetwork.refresh`; the POS calls it when a member is selected): asks `GET /ho/loyalty/members/{card}` with the live timeouts (connect 2 s, read 3 s), saves the answer with the balance rule of the pull, records the card as fresh (`LoyaltyFreshness`, in memory, by card; a restart forgets it and the till asks again). Never fails the till:

| Case | Answer `{member, fresh, refreshedAt, message, redeemRequiresOnline, canRedeem}` |
|---|---|
| Head office answers | `fresh: true`, `refreshedAt` (store clock), `message: null`, `member` with the new balance (an alias card answers its surviving member) |
| Unreachable, refused, timeout | `fresh: false`, this store's copy, `message` `The head office does not answer: the balance shown is this store's.` |
| Card not sent yet (404 there) | `fresh: false`, `The head office does not know this card yet: the balance shown is this store's.` |
| A local card switched off | `fresh: false`, the not-in-register text |
| Unknown id | 400 `{"error"}` |

`redeemRequiresOnline`: this store's setting (false when unknown); `canRedeem`: false only when the setting is on and the card is not fresh (the POS disables spending then).

**Spending** (step 5): in the sale exactly as today, against the store's balance, and the movement goes up; nothing is blocked by default. With `redeemRequiresOnline` set for the store at the head office (last heartbeat answer), `LoyaltyService.redeemPoints` calls the hook `beforeRedeem` (`StoreLoyaltyHooks`), which refuses (409, `IllegalStateException`) `Points cannot be spent: this store spends points only with a balance checked with the head office in the last 2 minutes, and it could not be checked. Select the card again when the head office answers, or complete the sale without spending points.` unless the card was refreshed within the last 2 minutes (exactly 2 minutes still counts). The sale fails with that reason as for any loyalty refusal (the selling services are not changed); the same sale without points, and earning, go through. Unknown setting (before the first heartbeat answer after a start) or false: never refused. With loyalty `LOCAL` the hook does not exist.

**The two switches at the store** (3.6.0, conventions step 6, part L1): `redeemRequiresOnline` and `enrolRequiresOnline` are saved at the store in `hol_link_right` (codes `REDEEM_REQUIRES_ONLINE`, `ENROL_REQUIRES_ONLINE`; `LoyaltySwitches`, every linked store) at each heartbeat answer, so they hold after a restart and while the head office is unreachable (before L1 they were in memory only, unset after a restart until the first answer: a strict store spent and enrolled offline after a restart during an outage). Each answer overwrites them in both directions (written only when they change, one INFO line); a value not sent keeps the saved one; never received: not required, as before. Every reader asks `HeadOfficeLinkStatus.redeemRequiresOnline()` / `enrolRequiresOnline()` (the saved value, else the last answer in memory): `StoreLoyaltyHooks.beforeRedeem`, `StoreLoyaltyNetwork` (the enrol, the fresh answer's `canRedeem`, `GET /loyalty/network`), `HeadOfficeLinkAPI` (`GET /status` `loyalty`). The head office (`ho_store` columns, the Stores page, the heartbeat answer) is unchanged; `canEditMembers` and `canAdjustPoints` stay in memory (the head office enforces them on each call). A store unlinked: no bean, its rows stay unread; linked to another head office: its first answer overwrites them (the last values apply until then, the stricter side), as S1's convention switch.

**`GET /loyalty/network`** (JWT; 404 when loyalty is not owned by the head office): `{"ownedByHeadOffice": true, "linkState": "ONLINE", "canEditMembers": true, "canAdjustPoints": false, "programEditable": false, "pointsAdjustable": false, "redeemRequiresOnline": false, "freshWindowSeconds": 120, "enrolRequiresOnline": false}` (rights null before the first heartbeat answer; `HeadOfficeLinkStatus` keeps those of the last answer that carried them, through failures; `pointsAdjustable` is `canAdjustPoints` since step 5).

**Copies down at the store** (`LoyaltyDownHandler`, `LoyaltyCopyWriter`), each record in its own transaction:

| Record | Store |
|---|---|
| `PROGRAM:<code>` | Saved by code, origin `HEAD_OFFICE`, tiers replaced; when active, every other active program here is set inactive: the store applies one program, the head office's. Earning (`LoyaltyService.getActiveProgram`) uses it as before |
| `PROGRAM:<code>` removed (closed or deleted there) | Set inactive, kept (its transactions point to it) |
| `MEMBER:<card>` | Saved by card, origin `HEAD_OFFICE` (function by code, created when missing; customer by code or none), balance as below. Unchanged: nothing written |
| A code of a local record (made before the switch) | Not saved, `ERROR` `card number already used by a local member of this store` (`program code already used by a local program of this store`), retried every cycle |
| Before each pull | The active members and programs with origin null or `LOCAL` are set inactive, kept; one exchange row `WARNING` `LOYALTY: <n> local records set inactive: the domain is owned by the head office`. Their movements are never sent |

**The balance shown at the store never goes backwards because of the order of sync.** A member's balance here = the head office balance of the last copy received + this store's movements the head office has not applied yet: its `loyalty_transaction` rows (and those of a card of this store merged into it) without a `SENT` row in `hol_loyalty_movement_copy`, replayed in order with `LoyaltyLedger` (never below zero). The totals the same way. Why it holds:
- The sale writes the balance as today; the push never touches it. Only a copy (pull, live answer, merge answer) rewrites it, with the formula above.
- The push and the pull run one after the other on `ho-link-1`, and a movement is `SENT` only after the head office applied it: a copy received later already contains it, so each movement is counted once, there or here.
- Pulled before the push: head office balance (without ours) + ours = what the sale showed, plus what other stores added. Pushed then pulled: head office balance (with ours) + nothing pending.
- An answer lost after the head office applied a movement: the movement stays pending here, so the next copy counts it twice (forwards, never backwards) until it is sent again; the head office answers `already applied` and sends the member again, which puts the balance right at the next pull.
- Another store's spending lowers the balance at the next pull: that is the network's balance, not the order of sync.

**Push** (`LoyaltyPushService`, job `LOYALTY_PUSH` on `ho-link-1`, after the other jobs at start: first run 30 s, then the frequency):
1. Search: every `loyalty_transaction` row of a member with origin `HEAD_OFFICE` without a `hol_loyalty_movement_copy` row gets one, `PENDING` (500 per cycle; a scalar query, no sale is loaded). No hook in the selling services: earning, spending and returns write their rows as before, and those rows are never changed, so a movement is never missed or sent twice.
2. Members: up to 2 batches of 50 (`POST /ho/loyalty/members`), never tried first; the first batch also retries `ERROR`. Balance 0 in the upload: points travel as movements. `MERGED`: `LoyaltyCopyWriter.merge`. 
3. Movements: up to 4 batches of 50 (`POST /ho/loyalty/movements`), oldest first; a movement waits (stays `PENDING`, no attempt) while the member of its card is not `SENT`. The card sent is the member's card when the movement was made (the alias after a merge).
4. No new batch after 20 s; more waiting: the next cycle 5 s later.

| Outcome | Tracking row |
|---|---|
| Accepted (also `already applied`) | `SENT`, attempts + 1, `last_error` null, `last_push_date` |
| Rejected, or missing from the answer | `ERROR` with the reason, attempts + 1; retried at later cycles |
| The store cannot build it (member or movement deleted) | `ERROR`, attempts + 1 |
| Not delivered (unreachable, 401, 402, other status, unreadable) | No change; the cycle stops |

Exchange log: one row per batch (`UP`, records sent plus not built; `SUCCESS`, `WARNING` with the first problem, `ERROR` when nothing was accepted or not delivered) and one `ERROR` row for a failed search. Job result: `ERROR` (not delivered, search failed), `WARNING` (rejections), `SUCCESS`; message `members: 1 sent (0 merged), 0 rejected; movements: 3 sent, 0 rejected, 0 not built` or `nothing to send`. Log (store): INFO per cycle that found or sent something, when delivery fails and when it comes back; DEBUG otherwise.

Tables (store, prefix `hol_`, `ddl-auto`):

| Table (entity) | Content | Key |
|---|---|---|
| `hol_loyalty_member_copy` (`LoyaltyMemberCopy`) | A member enrolled here: `member_id`, `card_number`, `status` (`PENDING`, `SENT`, `ERROR`), `attempts`, `last_error` (1000), `last_push_date`, `outcome` (`CREATED`, `EXISTS`, `MERGED`), `surviving_card_number` | Unique `uk_hol_loyalty_member_copy_card`; indexes on (`status`, `attempts`) and `surviving_card_number` |
| `hol_loyalty_movement_copy` (`LoyaltyMovementCopy`) | A movement of a member of the register: `local_id` (the `loyalty_transaction` id, the key sent), `card_number`, `type`, `points`, `delta`, `movement_date`, `status`, `attempts`, `last_error`, `last_push_date` | Unique `uk_hol_loyalty_movement_copy_local`; indexes on (`status`, `local_id`) and `card_number` |

**Settings** (store): `ownership.loyalty=HEAD_OFFICE` (needs `headoffice.url`); `headoffice.loyalty-push.interval-seconds`, default 60, a whole number of seconds at least 1, checked only with the URL.

**Not done**: program changes at a store; a hold of points at the head office before a sale (decided 2026-10-03: no hold and confirm, spending against the store's balance, overspends reported); importing an existing member list (later tool); a member deleted at the head office (there is no delete); returns and vouchers in another store than the one that sold the ticket.

**Returns** (step 5, nothing new in the code): processed in the store that sold the ticket, by `LoyaltyService.applyReturn` as today; its `ADJUSTED` (points given back, linked to the sale) and `REVERSED` rows go up like any movement, and the head office applies them with the same rules, so after a partial then a full return its balance and totals equal the store's (`SharedLoyaltyRoundTripTest.returnsMatch`).

**Loyalty levels** (3.8.0, B3; `docs/modules/loyalty.md`, "Levels (3.8.0)"): `HoLoyaltyReceiver` keeps each member's level and last purchase while it applies the stores' movements, with the levels of the head office's active programme and the rules of a local installation (`LoyaltyLevels`); the last purchase is the latest store date of a sale (`EARNED` / `REDEEMED`), movements arriving out of order. A member enrolled at a store gets the level at 0; a merged card's survivor is recomputed as after an increase. `LoyaltyMemberCopyDTO` carries `levelName` and `lastPurchaseAt` down; the store writes them (validity 0: the level of its own balance) and keeps its own when a copy has none (an older head office). Deploy the head office before its stores. B5: the night run of the levels (`LoyaltyLevelsRun`, `loyalty.levels.night-hour`, "run now" `POST /loyalty/levels/run`) runs at the head office for the whole network, never at a store whose loyalty it holds; each chunk of members whose level changed is one record of the copies down (`HoLoyaltyLevelsHooks`).

### Catalogue owned by the head office (step 6)
Items, families, sub-families and barcodes decided by the head office reach every store whose catalogue is the head office's; each item carries the one selling price worked out for that store (design 3.3, 3.4). `PricingService` and the selling services are not changed: the till reads `item.unitPrice` as before.

**When it is active**
- Head office side: only on a head office **without an ERP** (`node.type=HEAD_OFFICE` and `application.standalone=true`, `@ConditionalOnInstallation(HEAD_OFFICE_WITHOUT_ERP)`, `NodeOwnership.isHeadOfficeWithoutErpSet`). A head office with an ERP (ParaFendri) serves no `CATALOGUE` domain and has no price lists: its items come from `erp/`, which has no hooks, and its stores keep `CATALOGUE=ERP`.
- Store side: `@ConditionalOnInstallation(CATALOGUE_FROM_HEAD_OFFICE)` (`NodeOwnership.isCatalogueFromHeadOffice`): `headoffice.url` set, `ownership.catalogue=HEAD_OFFICE`, `application.standalone=true`. Startup refusals: an explicit `ownership.catalogue=HEAD_OFFICE` without the URL or with `application.standalone=false` (see `docs/deployment-modes.md`).
- Until step 9 a franchise customer derived `CATALOGUE=HEAD_OFFICE` for its legacy item sync and never got these beans; the franchise profiles were removed at task 9.4a (`docs/modules/franchise.md`).
- Every other store (no setting, ERP): no catalogue bean, every API answers as before (the guards below are looked up with `ObjectProvider` and absent).

**Head office side** (`HoCatalogueService`, the `CATALOGUE` provider of the feed and `CatalogueHeadOfficeHooks`):
- Record codes `FAMILY:<code>`, `SUBFAMILY:<code>`, `ITEM:<code>`, `BARCODE:<barcode>` (`CatalogueKind`), every record for every store (`StoreTargets.all()`), plus per-store rows for the price lists (below). Inside a page a store applies families, then sub-families, items, barcodes. Item variants (ZEN, 3.1.0, step 7): also `CATEGORY:<code>` (the catégories, `item_category`) and `SECTION:<code>` (the sections, `item_section`), every record for every store as the families; the declaration order of `CatalogueKind` is the order a store applies them: catégories, families, sub-families, sections, items, barcodes (also the order of the startup backfill). A store of an older build leaves a record of these two kinds out ("record without a kind or a code", counted, its cursor still moves).
- Every save and delete through `ItemService`, `ItemFamilyService`, `ItemSubFamilyService`, `ItemBarcodeService` (hooks in the services, inside their transaction), every pack change (`ItemCompositionService`: the parent item, old and new parent) and the quick product (default family and sub-family included) is one change. A data import (`DataImportService`, FAMILIES, SUBFAMILIES, ITEMS, BARCODES) records the codes it saved at the end, in chunks of 500 per transaction (a crash between the import and the recording loses those changes; they travel with the next change of each record). 3.1.1: each chunk in bulk (`CopiesDownFeed.recordChanges` for every store: one update of the sequence, the every-store rows by the JDBC batch `JdbcDownChangeBatch.writeEveryStore`, casts kept), the same rows and numbers as one change per code; one change per code took about 100 ms (a JPA lookup with the driver's nvarchar against the varchar columns reads every row of the domain), so a chunk held the domain's sequence row about 40 s and the stores' pulls timed out (the item images run, 17,140 codes, 2026-10-28). The item images run records its codes the same way. An item's save also records its barcodes; deleting an item deletes its price list lines and records its barcodes.
- The code of an item, a family or a sub-family cannot change once created: 409 `The code of the item B001 cannot be changed: the stores know it by its code. Create a new one and deactivate this one.` (`CatalogueCodeChangeException`). A barcode value may change: the old value is answered as removed. A code longer than 90 characters (record codes hold 100) is refused with 400 on the item, family, sub-family and barcode APIs (`CatalogueCodeTooLongException`); an existing or imported one is skipped with a WARN line.
- The system item `TAX_STAMP` (created by every installation) and its barcodes never travel.
- On a store every API of these services answers as before (no hooks bean).

**Payload** (by codes only, never a database id; the `of(...)` of each DTO is used on both sides):

| Record | Fields |
|---|---|
| `FAMILY:` (`CatalogueFamilyCopyDTO`) | `kind`, `code`, `name`, `description`, `displayOrder`, `active`, `categoryCode` (step 7, a code only) |
| `CATEGORY:` (`CatalogueCategoryCopyDTO`, step 7) | `kind`, `code`, `name`, `description`, `displayOrder`, `active` |
| `SUBFAMILY:` (`CatalogueSubFamilyCopyDTO`) | the same and `familyCode` |
| `SECTION:` (`CatalogueSectionCopyDTO`, step 7) | the same and `subFamilyCode` (a code only: never waited for) |
| `ITEM:` (`CatalogueItemCopyDTO`) | `kind`, `itemCode`, `name`, `description`, `type`, `unitPrice` (the price for the pulling store: the line of its selling price list, otherwise `item.unitPrice`), `defaultVAT`, `unitOfMeasure`, `category`, `brand`, `itemDiscGroup`, `maximumAuthorizedDiscount`, `showInPos`, `barcode` (the old single field), `familyCode`, `subFamilyCode`, `components` (`[{itemCode, quantity}]`, active ones, sorted), `active`; step 7: the 14 variant fields (`navItemNo` ... `sectionCode`, by codes only; written by the store as they come, null stays null; `brand` written only when not blank); 3.1.2: `soldInBulk` (true or false; the store's own decision: written only on an item the copy creates, never compared, `bulk-sale.md`) |
| `BARCODE:` (`CatalogueBarcodeCopyDTO`) | `kind`, `barcode`, `itemCode`, `description`, `isPrimary`, `active` = barcode active **and** item active (a scan does not check the item) |
| Never sent | `stockQuantity`, `minStockLevel`, `costPrice`, `lastDirectCost`, `lastDirectNetCost`, `franchiseSalesPrice`, `fromFranchiseAdmin`, `erpExternalId`, `imageUrl` / `imageFilename` (task 6.8); 3.1.1: the images given by address are sent (`images`, "Item images" below) |
| Inactive at the head office | sent with `active=false` |
| Deleted at the head office | answered as removed |

**Store side** (package `store/holink`):

| Class | Role |
|---|---|
| `CatalogueDownHandler` | The `CATALOGUE` handler: records applied in kind order, each in its own transaction, tracked in `hol_down_record` (`APPLIED`, `WAITING`, `ERROR`), retried every cycle; `prepare()` gives the head office price back when the price right is off |
| `CatalogueCopyWriter` | Writes the copies by code (rules below) |
| `StoreCatalogueGuard` | Every 409 of the store APIs, the own price actions, the status map; one WARN line at startup when `sales_price` rows exist on head office items |
| `CatalogueRights` | The two rights, saved in `hol_link_right` |
| `CatalogueNetworkAPI` | `GET /catalogue/network` |

| Case | Store |
|---|---|
| New code | Saved with `origin=HEAD_OFFICE` |
| Same code as a local record | The head office values replace the store's, price included (`ownPrice` off); `origin` becomes `HEAD_OFFICE` (a query: the column is not updatable through a save). Stock, cost fields, image, ERP and franchise fields kept. Information on the tracking row: `a local item of this store became the head office item` |
| A barcode used by another item here | Moved to the head office item (the head office wins) |
| The old `item.barcode` field of another item holds a head office barcode (a `BARCODE:` record, or the `barcode` field of an `ITEM:`) | Cleared on that item: the till looks there after the barcode table, so a scan finds only the head office item |
| Each moved barcode | One exchange log row `WARNING`, e.g. `CATALOGUE: barcode 619... moved from the store's item L1 and removed from the old barcode field of the store's item L2 to the head office item B001` |
| Family, sub-family, item or pack component missing here | `WAITING`, `not in this store: family F1, sub-family SF1` (or `item I9`, `component items I8, I9`), retried every cycle |
| Item marked as own price | `unitPrice` kept, the head office price saved in `headOfficePrice` |
| Same copy as the store has | Nothing written |
| `active=false`, or removed | Inactive, never deleted; a removed code whose record is local is not touched |
| The store's other local items | Not switched off (unlike promotions and loyalty) |
| Pack | Components as sent (added, deleted, quantities) |

New columns (`ddl-auto`): `origin` `VARCHAR(20)` (`RecordOrigin`, null = local, read-only in JSON, not updatable through a save) on `item`, `item_family`, `item_sub_family`, `item_barcode`; `item.own_price` `bit` (null = false) and `item.head_office_price` `float` (both read-only in JSON; `ItemAPI.update` keeps them from the stored row). A store that owns its catalogue edits every record, whatever the origin.

**Rights** (decision 9): `mayChangePrices` and `canPurchase` come with each heartbeat answer (`HeartbeatJob` → `CatalogueRights.received`). The last values received are saved in `hol_link_right` (`code` unique, `granted`, `received_at`; written only when a value changes) and used after a restart and while the head office is unreachable. Never received: off. An answer without them (older head office) keeps the saved values. The four loyalty switches stay in memory (step 5 rule: unknown = not required).

**Guards** (catalogue owned by the head office; "head office record" = `origin=HEAD_OFFICE`):

| Request | Answer |
|---|---|
| `PUT`, `DELETE /item/{id}`, `PUT /item/{id}/package-flag` on a head office item | 409 `This item is managed by the head office: it is consult-only on this store.` |
| `PUT`, `DELETE /item-family/{id}`, `/item-sub-family/{id}`, `/item-barcode/{id}` on a head office record | 409, same text for a family, sub-family, barcode |
| `POST`, `PUT`, `DELETE /item-composition` whose pack (old or new parent) is a head office item; `POST /item-barcode` or `PUT` moving a barcode to a head office item | 409 (item text) |
| `PUT /item/{id}/own-price` `{"unitPrice": 12.5}` | Right on: 200 the item, `ownPrice=true` (the head office price stays in `headOfficePrice`). Right off: 409 `This store may not change the price of head office items: the head office gives the right on its Stores page.` 400 for an own item or a price missing, not a number or below 0; 404 unknown item |
| `DELETE /item/{id}/own-price` | 200: the head office price back, `ownPrice` off; allowed whatever the right; 400 for an own item |
| Own price endpoints on any other store | 404 `The items of this store are not decided by a head office.` |
| `POST /item/{id}/adjust-stock` | Always allowed, as before |
| Without the purchase right: `POST /item`, `/item/quick-product`, `/item-family`, `/item-sub-family`, `/item-barcode` | 409 `This store cannot create items, families, sub-families or barcodes: its items come from the head office (purchase right off on the head office Stores page).` |
| Without the purchase right: `POST /purchase-header/process-purchase`, `PATCH /purchase-header/{id}/set-paid`, the generic `POST`, `PUT`, `DELETE /purchase-header`, `POST /admin/purchase-invoices`, `POST`, `PUT`, `DELETE /vendor` | 409 `Purchases are closed on this store: its goods come from the head office (purchase right off on the head office Stores page).` Reads (history, details, lists) stay open |
| With the purchase right: `process-purchase` with a head office item | 409 `Head office items come only from the head office and cannot be purchased here: B001.` |
| With the purchase right: creating with a code used by a head office record | 409 `The code B001 is used by a head office item.` (family, sub-family, barcode alike), instead of the database error |
| `POST /admin/import/execute` FAMILIES, SUBFAMILIES, ITEMS, BARCODES, SALES_PRICES | 409 (plain text, like the other answers of that API) `Items, families, sub-families, barcodes and sales prices come from the head office on this store: they cannot be imported here.`; VENDORS follows the purchase right |
| `POST`, `PUT`, `DELETE /sales-price` | 409 `Selling prices come from the head office on this store: sales prices cannot be written here.` (see `docs/modules/pricing.md`) |
| The store's own items | Sellable and editable whatever the rights |
| `ItemImageController` | Not guarded: image files do not travel (task 6.8); a store may put its own picture on a head office item and the pull never overwrites it (3.1.1: only the images given by address travel, see "Item images" below) |

**Item search**: `GET /item/search` (the purchase item picker) gives `origin` for each item: `HEAD_OFFICE`, or null for an own item (on every installation; null where the catalogue is not the head office's).

**Status**: `GET /catalogue/network` (JWT; 404 on any other store) and the `catalogue` block of `GET /admin/holink/status`: `{fromHeadOffice, linkState, mayChangePrices, canPurchase, ownPriceCount, salesPriceRowsOnHeadOfficeItems}`. `GET /admin/holink/received/catalogue` lists the records like any domain. `GET /config` field `catalogueFromHeadOffice` (last).

**Images** (task 6.8, removed from version 2.1: plan, section 5, "Later, not scheduled"): files `uploads/pos-images/{family|subfamily|item}/{database id}.jpg` (JPEG, at most 400×400), the entity holding only `"<id>.jpg"`. Sending them would need an `imageVersion` in the copy, a `GET /ho/catalogue/images/{type}/{code}` and a store step that saves the file under its own id; to decide after L2.

**Item images (3.1.1)**: the images given by address (`item_image`, source URL; on ZEN filled by the catalogue job
from ZEN's products API, `erp-sync.md`, "Item images") travel with the item: `CatalogueItemCopyDTO.images`, a list of
`{url, main, sort}` in the images' order, empty when the item has none (built by `HoCatalogueService` from
`ItemImageRepository`, both store paths: stock point or not). The store's `CatalogueCopyWriter` replaces the item's URL
rows with them (its FILE rows, the store's own, untouched) and counts them in "unchanged" (the same images: the copy is
unchanged; other images: written). A copy without the field (a head office of an older build): the store keeps its
rows; a store of an older build ignores it (unknown properties are ignored). `Item.imageUrl` still never travels. The
first images run of a head office re-sends every item that got images to every store. Tests: `CatalogueCopyImagesTest`
(store).

### Price lists (task 6.4)
Head office without an ERP only (`HoPriceListService`, `HoPriceListAPI`, `@ConditionalOnInstallation(HEAD_OFFICE_WITHOUT_ERP)`).

| Table (entity) | Content | Key |
|---|---|---|
| `ho_price_list` (`HoPriceList`) | `code` (trimmed, uppercase, at most 50, cannot change), `name`, `active` | Unique `code` |
| `ho_price_list_line` (`HoPriceListLine`) | `price_list_id`, `item_id` (plain ids), `price` (same meaning as `item.unitPrice`, 0 or more) | Unique `uk_ho_price_list_line` (`price_list_id`, `item_id`); index on `item_id` |

Rules:
- A list holds only the items whose price differs from the base price. A store has one list or none (`ho_store.selling_price_list_id`); the price sent to a store is the line of its list for the item, otherwise the base price.
- A line created, changed (another price) or deleted records the item for the stores on that list only (`StoreTargets.of(stores)`); a list used by no store sends nothing. The base price (an item edit) reaches every store.
- Changing a store's list records the items of the old and the new list for that store only.
- A list used by a store cannot be deactivated or deleted (409 `This price list is the selling price list of 2 store(s): choose another list for them on the Stores page first.`); an unused list is deleted with its lines. An inactive list cannot be given to a store.

**API** `/admin/headoffice/price-lists` (JWT; 404 elsewhere; errors `{"error"}`):

| Request | Answer |
|---|---|
| `GET /`, `GET /{id}` | `{id, code, name, active, lineCount, storeCount}`, by code |
| `POST /` `{code, name, active}` | 201; 400 code or name missing, code too long; 409 code exists |
| `PUT /{id}` `{name, active}` | 200; 400 another code; 409 deactivating a list used by a store |
| `DELETE /{id}` | 204; 409 used by a store; 404 |
| `GET /{id}/lines?search=&page=&size=` | Page of `{id, itemId, itemCode, itemName, basePrice, price}` by item code; search on code and name; size 20 by default, at most 200 |
| `PUT /{id}/lines` `[{itemCode, price}]` (or `itemId`) | 200 the lines written; all or none: 400 naming the first unknown item or bad price |
| `DELETE /{id}/lines/{lineId}` | 204; 404 |

Page permission `read:admin-headoffice-price-lists` (seeded on a head office ADMIN, 25 head office permissions; the page comes with the frontend session, task 6.7).

### Head office as a warehouse (task 7A.1)
A head office **without an ERP** buys from its suppliers and keeps its own stock with the store's code and pages (design 3.5); it still has no till. Nothing in the purchase or stock code changes for it:
- `isStandalone()` means "no ERP". A head office without an ERP has `application.standalone=true`, so the 17 checks of `PurchaseHeaderAPI`, `VendorAPI`, `PurchaseInvoiceAPI`, `StockService` and `StockMovementService` let it purchase, keep vendors and purchase invoices, raise its stock and write `stock_movement` rows, exactly as a standalone store. `StoreCatalogueGuard` (the purchase right) does not exist on a head office.
- A head office **with an ERP** (`standalone=false`) answers as before: purchases, vendors and purchase invoices 403, stock not kept. Its frontend pages are `standaloneOnly`.
- **No CATALOGUE change from stock or cost** (checked in step 7A): a purchase writes the item's last costs with `itemRepository.save` (no catalogue hook), the stock moves with the native updates of `ItemRepository` (no hook), a stock adjustment goes through `ItemService.adjustStock` (no item save) and a BL validation through `StockService` (task 7A.2). None records a change, so no store pulls the item again; the item copy carries no stock and no cost anyway. Only a save through `ItemService.save` records one: an edit on the Items page (whatever field changed, cost and minimum stock included) and an image upload (`ItemImageController`); the stores then pull that one item and write nothing (`unchanged`). Proved by `HeadOfficeWarehouseTest`.
- The Items page sends the whole item, `stockQuantity` included (shown read-only there). Since step 7A `ItemAPI.update` keeps the stored stock, as it keeps the last costs: an edit made while the stock moves no longer writes back the quantity the page loaded (head office and store alike, `ItemStockAdjustmentTest.editKeepsStoredStock`).

Page permissions, one per head office route (seeded on a head office ADMIN at each start; frontend routes `standaloneOnly`, twins of the store pages): `read:admin-headoffice-vendors`, `-purchases` (history), `-purchase-new`, `-purchase-invoices`, `-stock` (stock report), `-stock-movements` (3.3.0: `-vendor-balance` removed with its page; a role that has it keeps the row, nothing reads it, and `db/3.3.0/update.sql` deletes it).

### Head office without stock (`headoffice.stock.enabled`, backend)
A head office that is only a consolidation layer (Happyness: catalogue, BLs, supply prices and supply invoices; its stock lives elsewhere) keeps no stock and makes no purchases. Key `headoffice.stock.enabled` in the "What this installation is" block of `application-headoffice.properties`: `true` (default, the warehouse above) or `false`. Frontend: see "Head office without stock: the pages" below.
- **Read on a head office only** (`NodeOwnership.isHeadOfficeWithoutStockSet`: `node.type=HEAD_OFFICE` and the key `false`). A store never reads it, whatever its value. On a head office, trimmed and case-insensitive; any other value (blank included) stops the startup: `Invalid value 'flase' for property headoffice.stock.enabled: true (...) or false (...)`. `ApplicationModeService.isHeadOfficeWithoutStock()`; startup summary `..., sales to nowhere, head office stock off, ...`.
- **An added gate**: it never replaces or changes `isSupplyFromErp`, the ownership, the store rights or the permissions. With an ERP it changes nothing visible (no BL, no stock there already).
- `GET /config` field `headOfficeStock` (last): `false` only on such a head office, `true` on every store.
- **Refusal filter** `HeadOfficeWithoutStockFilter` (`@ConditionalOnInstallation(HEAD_OFFICE_WITHOUT_STOCK)`: the bean exists only there; the shared purchase, vendor, stock and report classes are unchanged). A servlet filter after the security chain: 403 `{"error":"This head office keeps no stock and makes no purchases (headoffice.stock.enabled=false)."}`, any method, on `/purchase-header` and below (generic CRUD included), `/vendor` and below, `/admin/purchase-invoices` and below, `/report/stock`, `/report/stock-movements`, `/report/purchases`, `/item/{id}/adjust-stock`. Everything else passes (`/item/search`, BLs, network stock, supply prices and invoices). Inventory counts were already refused on any head office.
- **BLs** (`HoDeliveryService`): validation checks no stock (`ALLOW_NEGATIVE_STOCK` is not read), decrements nothing and writes no `DELIVERY_OUT`; number, `SENT`, the copy for its store, confirmations and invoices as before. `headOfficeStock` of a line is null.
- **Network stock** (`HoNetworkStockService`): `headOffice` is null on every row, and `belowZero=true` looks at the stores' columns only (`HoStoreStockRepository.findHeadOfficeItemsStoresOnly`).
- Item answers unchanged (`costPrice` stays). The data import is not changed.
- Switching `false` back to `true`: the stock was not moved by the BLs sent meanwhile; correct it item by item (adjust stock) before relying on it.
- Tests: `HeadOfficeStockKeyTest` (default, `false`, strict values, ERP head office, every store kind with the key absent, `false` or unreadable: `/config` true and no filter bean; the filter's refused and passed paths), `HoDeliveryServiceTest.withoutStock`, `withoutStockItemRules`, `SupplyRoundTripTest.withoutHeadOfficeStock`.

### Head office that supplies no store (`headoffice.supply.source=NONE`, 3.1.1)
A consolidation layer that neither keeps stock nor supplies its stores (ParaFendri: catalogue from Business Central,
promotions, loyalty, the stores' tickets; each store buys its goods itself). Third value of `headoffice.supply.source`
beside `HEAD_OFFICE` and `ERP`, which are unchanged (Happyness, ZEN).
- **Startup**: accepted only with `headoffice.stock.enabled=false` and without `headoffice.storeorders.post` (the store
  orders need a supplying head office); otherwise `Invalid combination: headoffice.supply.source=NONE with ...` names
  both keys (`NodeOwnership.checkSupplyNone`). Read on a head office only: a store never reads the key.
- **Beans**: none of the supply ones. `HEAD_OFFICE_OWN_SUPPLY` (BLs, supply prices, supply invoices and what the stores
  owe) and `HEAD_OFFICE_ERP_SUPPLY` (the ERP's invoices) are false; the new question `HEAD_OFFICE_SUPPLIES_STORES`
  (`HeadOfficeSupplyAPI`, `/ho/supply/**`, and the network stock `HoNetworkStockService` / `HoNetworkStockAPI`, fed only
  by the stores whose goods come from the head office) is false too: those URLs answer 404. No job: the head office runs
  none for its own BLs, and `IMPORT_SUPPLY_INVOICES` is only seeded with `ERP`. The 3.1.1 store orders are refused at
  startup (above).
- **Price lists**: on a head office whose catalogue comes from the ERP, every request on `/admin/headoffice/price-lists`
  is refused as with `ERP` (`HeadOfficeErpCatalogueFilter`: no supply list is used). Without an ERP the selling lists
  stay; no new supply list can be created (frontend).
- **The stores**: `GET /config` `supplySource` `NONE`. A store that reports `ownership.supply=HEAD_OFFICE` at its
  heartbeat is answered 409 `{"error":"This head office supplies no store (headoffice.supply.source=NONE), but this
  store gets its goods from the head office (ownership.supply=HEAD_OFFICE). Set ownership.supply=LOCAL in this store's
  file and restart the store."}`, after its contact and owners are recorded (the Stores page shows them), with a WARN on
  the head office. The store (3.1.1) shows `REFUSED` with that text on its Jobs page and writes it in its Communications
  log (`HeartbeatJob`, at the change of state); a store of before shows `ERROR ... HTTP 409`. Its other jobs (sales,
  loyalty) go on. A store with `LOCAL` or `ERP`, and a store of before 3.1 that sends no owners, are answered as before.
- **Frontend**: the Supply group is empty and gone (BLs, supply prices, supply invoices, what the stores owe, by
  `meta.ownSupply`; the ERP invoices by `meta.erpSupply`; the stock and purchase pages already by
  `meta.headOfficeStock`); Network stock (`meta.suppliesStores`) and Company information (`meta.ownSupply`, only the
  seller of the supply invoices) are hidden; menu, router guard and Roles page, one rule in
  `src/navigation/headoffice/supply-source.js` (`tools/supply-source-check.mjs`). Stores page: no invoicing section and no
  supply list; General Setup: no supply invoice settings; Price lists: no new supply list.
- Tests: `SupplySourceNoneTest` (core: the two refusals, the values, a store), `SupplySourceBeansTest` (the two NONE
  modes: no supply bean, no SUPPLY provider), `HeadOfficeHeartbeatAPITest` (409 and its body through MockMvc, then the
  store's client reads it as `REFUSED`), `HeadOfficeErpCatalogueFilterTest.priceListsBySupplySource`,
  `AppConfigAPITest.supplySource`.

### Head office without stock: the pages (frontend)
Frontend commit d5cb48e. Getter `appConfig/headOfficeKeepsStock`: `false` only on a head office whose `/config` gives `headOfficeStock: false`; `true` by default, when the field is absent or `/config` fails, and always on a store. Every part below is shown by its existing condition (`withoutErp`, `supplyFromErp`, permissions, store rights) **and** this getter, so no store page changes.

| Part | Without stock |
|---|---|
| Routes Vendors, Purchase history, New purchase, Purchase invoices, Stock report, Stock movements (Vendor balance until 3.2.0) | `meta.headOfficeStock: true` (`router/headoffice-routes.js`). Hidden from the menu, the small-screen menu and the search (`headOfficeMenu()`); a typed URL goes to the head office home (router guard, after the `withoutErp` step); the Roles page neither lists nor counts their permissions (`headOfficePermissionGroups()`; a role keeps them) |
| Items page (`ItemManagement.vue`) | No stock and last direct cost columns (with the low stock badge), no "Adjust stock" action, no Stock card (stock, minimum stock) and no Purchase costs card. The cost price stays |
| BL page (`Deliveries.vue`) | No head office stock column, no "above stock" warning or highlight, no `GET /item/{id}` when a line is added; the validation confirmation leaves out "the goods leave the head office stock" (`confirmValidateNoStock`) |
| Network stock (`NetworkStock.vue`) | No head office column, the stores' columns stay; subtitle and "below zero" help speak of the stores only (`subtitleNoStock`, `belowZeroHelpNoStock`) |
| Data import (`DataImport.vue`) | No Vendors type; the Items mapping offers no stock quantity and no minimum stock. The backend import is unchanged |

The home quick links hold no supply card, so nothing changes there. Labels in `en`, `fr`, `ar`. Checks: lint of the changed files in production mode and `npm run build`, both clean. Not seen in the browser (L2).

### Head office with the catalogue only from the ERP: the connector "navpospages" (ERP catalogue, step 5)
A second ERP connector, package `erp/navpospages` (since code cleanup step 6.3 `connector/happyness`, project connectors/happyness), for a Dynamics NAV / Business Central whose web services are the "POS pages"
(`ItemCategory`, `PointStockPOS`, `ItemBarCodePOS`): same ERP as `erp/dynamicsnav` (`connector/emtop` since code cleanup step 6.3), other pages. **Read only**: its RestTemplate
refuses any method other than GET before it leaves (`NavPosPagesConfig.GetOnly`). In step 5 it reads and translates; it hands
nothing to the import (every fetch of `NavPosPagesConnector` answers an empty list, every push a failure "read only"); step 6
makes the four catalogue fetches return the changes (below). No existing class changed: `@Primary` won over `NoOpErpConnector` (code cleanup step 2: the connectors are mutually exclusive by the connector in effect, no `@Primary`).

| Class | Role |
|---|---|
| `NavPosPagesProperties` | Settings `erp.happyness.*` (see `docs/deployment-modes.md`) |
| `NavPosPagesStartupCheck` | Startup refusals (the settings bean depends on it, so its message comes before a binding error) and one INFO line: address, company, location, pages |
| `NavPosPagesConfig` | Bean `navPosPagesRestTemplate`: NTLM, connect and read timeouts, GET only |
| `NavPosPagesRestClient` | `readCategories()` (`$select=Code,Description,Parent_Category,Type`, next links followed), `readItems()` (`$filter=Location_Code eq '<location-code>'`, a quote doubled, `$select=Item_No,Variant_Code,Description,Unit_Price,Family,Subfamily`, next links), `readBarcodesAfter(n)` (`$filter=Entry_No gt n&$orderby=Entry_No&$top=<barcode-page-size>&$select=Item_No,Cross_Reference_No,Entry_No`, one page per call). An HTTP error or a timeout: `NavPosPagesReadException` naming the page and the status, no retry |
| `NavPosPagesMapper` (no Spring) | To `ErpItemFamilyDTO`, `ErpItemSubFamilyDTO`, `ErpItemDTO`, `ErpItemBarcodeDTO`; each `erp/api/ErpRead` (was `NavPosResult`) gives the rows, read, kept, left out by reason, notes, and for barcodes the highest position read (here `Entry_No`) |
| `NavPosPagesReader` | Client + mapper: `readFamilies()`, `readSubFamilies()`, `readItems()`, `readBarcodesAfter(n)` |
| `NavPosPagesConnector` | The `ErpConnector` (the only one with `erp.connector=happyness`), read only |

Translation rules:
- **Categories**: `Type` trimmed, any case. `Family` rows: families (`externalId` = `code` = `Code`, `name` = `description` =
  `Description` trimmed, active). `Subfamily` rows: sub-families, family = `Parent_Category`, left out when that parent is not a
  `Family` row of the same read. Other types (`Categorie`) ignored. Blank `Code` left out.
- **Items**: one item per `Item_No` (trimmed; blank left out): the row with a blank `Variant_Code`, else the lowest; the other
  rows counted as variant rows. `name` = `description` = `Description` trimmed, family and sub-family codes (blank: null), VAT =
  `default-vat`, active. Price: with `price-includes-vat=true` `Unit_Price / (1 + default-vat/100)`, BigDecimal, 10 decimals,
  HALF_UP (`2.45` at 19 % gives `2.0588235294`); with `false` as it is. A null or zero price is kept as 0 and noted.
- **Barcodes**: trimmed; blank barcode or `Item_No` left out; `externalId` = barcode = `Cross_Reference_No`, item = `Item_No`;
  the same barcode twice keeps the highest `Entry_No`.

The price at the till: the till computes `unitPrice x (1 + VAT/100) x quantity` in floating point and shows 3 decimals; the
backend stores those values unrounded. For every price from 0.001 to 500.000 at 19 %, the price before VAT of 10 decimals comes
back to the ERP price at 3 decimals (1 unit and more; at most 6e-11 above it).

Tests: `NavPosPagesRestClientTest` (the URLs, GET, next link, HTTP error, timeout, non-GET refused before it leaves),
`NavPosPagesMapperTest` (the samples of `network-tests/src/test/resources/navpospages/`, location `DA-MG-GREM`; variants, a barcode twice, a
sub-family without its family, a `Categorie` row, `price-includes-vat=false`), `NavPosPagesStartupCheckTest`,
`NavPosPagesConnectorTest` (empty lists and failures; the connector injected in `ErpSynchronizationManager`: NoOp, Dynamics NAV,
navpospages), `NavPosPagesLiveReadTest` (skipped unless `-Dnavpospages.live=true`: a GET-only read of the ERP named in the
outside file `-Dnavpospages.file`, by default this PC's `configs/local/test_happyness_ho.properties` (never committed),
counts, five rows and the time per page, two barcode pages).

**Step 6: changes only** (since code cleanup step 3 the shared catalogue engine, `core/erp/engine`, see `erp-sync.md`,
"Catalogue engine": the engine reads the ERP through the connector's `ErpCatalogueSource`; navpospages gives
`NavPosPagesCatalogueSource` and its settings, and keeps the invoices in `NavPosPagesInvoices`). The four catalogue fetches
of `NavPosPagesConnector` take only what differs between the ERP and the head office tables (`CatalogueEngine`, was
`NavPosPagesSync`): the head office tables are the memory of what was seen, so a row the import did not save is taken
again at the next run.
- **Items: every change in one run** (2026-10-08). The items run applies all its changes itself (new, changed, deactivated),
  by code, in packets of `packet-size` (default 500), one after the other, each packet in its own transaction
  (`core/erp/engine/CatalogueImport` → `BootstrapCatalogueImport` → `ErpItemBootstrapService.importItems`, so the recorder aspect commits
  the items and their change rows for the stores together; no bulk update). The connector then hands nothing to the job
  (`ErpSyncJobRunner` and `ErpItemBootstrapService` unchanged). A failed packet ends the run in error ("Items: packet 2 of 3
  failed, 500 of 1200 rows applied before it (the next run goes on): ..."); the packets before it stay and the next run goes on
  with what is left. One items run at a time: a run asked while one is running (the scheduler and "Run now") is refused with
  a warning ("an items run is already running: this one does not start").
- **Barcodes: one run until caught up** (2026-10-08). The barcode run applies its rows itself the same way (packets of
  `packet-size`, each in its own transaction through `ErpItemBootstrapService.importItemBarcodes` and the recorder; the
  connector hands nothing to the job): first every item of the "needs its barcodes" list, then the cursor page after page
  until the ERP answers no row (`caughtUp`). A failed packet ends the run in error ("Barcodes: packet 2 failed, 500 rows
  applied before it (the next run goes on): ..."); the packets before it and the cursor saved after them stay. One barcode
  run at a time ("a barcode run is already running: this one does not start").
- Families and sub-families hand one packet of `packet-size` rows to the import per run (by code); the rest at the next
  runs.

| Rule | Detail |
|---|---|
| Compared | Families, sub-families: name (the import falls back to the code), description, active, ERP id, the family of a sub-family. Items: what the import applies: name, description, VAT, active, ERP id, the price **with VAT at 3 decimals** (a stored price before VAT is never seen as changed), family and sub-family (only when the ERP's one is at the head office: the import keeps the current one otherwise), discount group and maximum discount (the import clears them) |
| Price null or 0 | The item is handed inactive; active again when the ERP gives it a price |
| Item gone from the location | Handed inactive with the head office values, never deleted, **whatever their number** (2026-10-08: the percent guard and its key `deactivate-guard-percent` are gone; since code cleanup step 8 a leftover key stops the startup). Only items of the ERP: `item.erp_external_id` is set only by the ERP import; hand-made items, packs made at the head office, the data import and `TAX_STAMP` have none and are never touched |
| Empty answer | The ERP answers 0 rows for the location: nothing deactivated in that run, the warning "the ERP answered no item for the location: N items not deactivated" in the summary (a broken connection or a wrong location code, never a cleanup) |
| Blank Description | The page's `Description` gives the name and the description. Blank for an item already at the head office: its name and description are kept and it is not a change for those fields (handed for another change, it carries the head office's). A new item with a blank name takes its code (the import). Seen 2026-10-08 on the 308 rows of `FRANCHISE` at Happyness (filled in the other locations): the run before this rule had replaced their names by the code; they get their names back when the ERP fills the field |
| `TAX_STAMP_ERP_ITEM_CODE` | That ERP item is left out (the import never saves it) |
| Order | Sub-families wait while a family of the ERP is not at the head office; items while a family or sub-family is not (checked on the categories page itself). Barcodes wait while the last item run counted new items not at the head office yet, or no item run happened. The items run counts **before** applying (a run stopped by a failed packet keeps the barcodes waiting), then again once every packet is applied (0: the barcodes may run at once) |
| Barcode cursor | On `Entry_No`, pages of `barcode-page-size`, read until the ERP answers no row. It moves only over rows at the head office (checked in its barcode table, and again after each packet), left out (blank, item not at the head office) or replaced by a later row of the same barcode, and is saved after each packet: it never passes a row not saved. A row the import leaves out without failing stops the run (guard "N barcodes handed but not at the head office after their packet"), the cursor just before it; the next run hands it again. Rows at or below the cursor in an answer: the run stops, cursor kept. Gaps in `Entry_No` are no problem |
| New item later | An item handed as new once the cursor has started is listed ("needs its barcodes"); the next barcode run reads the barcodes of every listed item by `Item_No` (20 items per call), applies the missing ones in packets, and an item leaves the list once all its barcodes are at the head office (in the same run when they are saved); the cursor goes on in the same run |
| Summary | One entry per run in the communications log (the response of the pull, when `ERP_SYNC_TRACKING_LEVEL` is `ALL`, the default seeded): run, page, read, left out by reason, notes, waiting, guard. Items: `new`, `changed`, `deactivated` and `applied` (what the run applied; 0 applied in a dry run), `packets`; nothing held back. Barcodes: `itemsNeedingBarcodes`, `appliedForNewItems`, `alreadyAtHeadOffice`, `cursorFrom`, `cursorTo`, `pagesRead`, `applied`, `packets`, `caughtUp` (`toApply` in a dry run); nothing held back. Families, sub-families: new, changed, handed, `toHand` and `heldBackByCap` (the rest for the next runs). Never the list |
| Dry run | `dry-run=true`: reads, compares and writes the summary (the barcode run reads to the last page and ends); hands nothing; the state table is not written |

**State table** `erp_catalogue_state` (`state_key`, `state_value`, `updated_at`; primary key `pk_erp_catalogue_state`):
the barcode cursor, the count of the last item run, the items that need their barcodes. Not a JPA entity (Hibernate would
create it on every installation): made ready with plain SQL at the start by `core/erp/engine/JdbcCatalogueState` (was
`JdbcNavPosPagesState`), which exists only with a connector that has the ability `HEAD_OFFICE_STOCK_POINTS` (today
`erp.connector=happyness`). A store or a head office without this connector never gets it.

Its name was `navpospages_state` from 2.2.0 to 2.2.2 (code cleanup step 8, Zein 2026-10-11: renamed to a neutral name;
the old name is declared by the connector, `ErpConnectorDescriptor.oldCatalogueStateTable()`). At each start the bean
looks for both names (`INFORMATION_SCHEMA.TABLES`) and:
- new one missing, old one present: renames the table and its primary key in one transaction (`sp_rename`, every row
  kept), and logs `ERP catalogue engine: state table navpospages_state renamed erp_catalogue_state with its primary key,
  <n> rows kept`;
- both present: refuses the start, naming both tables, changing nothing (keep the one with the head office's
  `barcodes.cursor` row, drop the other);
- neither: creates `erp_catalogue_state` (`IF OBJECT_ID(...) IS NULL CREATE TABLE ...`);
- the new one alone: nothing.

Tests: `JdbcCatalogueStateTest` (H2: the detection, the case chosen, the refusal, the rows under the new name; the T-SQL
itself, `sp_rename` and the transaction, is proved only on SQL Server). The SQL and the upgrade: `docs/deploy-note.md`.

Tests: `CatalogueEngineTest` (was `NavPosPagesSyncTest`; 28: first load with packets (all items in one run, all barcodes in one run), nothing changed,
price change, price 0 then a price, item gone, 96 % gone, empty answer, every change in one run in packets with the summary of
what was applied, a failed packet then the next run, not twice at once, a blank Description, tax stamp item, barcodes waiting
for items, an empty barcode table with 3 pages in one run, a page bigger than a packet, a failed barcode packet, a row not
saved stopping the run, barcode runs not twice at once, a new item's barcodes in the next run, a "needs its barcodes" list
bigger than a packet, no list during the first load, dry run, the summary kept for the log, the items and barcode fetches
handing nothing to the job, invoices).

**Step 7: the changes of an ERP import reach the stores** (`HeadOfficeErpCatalogueRecorder`, an aspect beside
`HeadOfficeErpGuard`, `@ConditionalOnInstallation(HEAD_OFFICE_ERP_CATALOGUE_ONLY)`; nothing in `erp/`, `store/holink/` or `service/` changes). The four
imports of `ErpItemBootstrapService` save with the repositories and never call the catalogue hooks. Around each of them the
aspect lets the import run, then calls `CatalogueHeadOfficeHooks.afterSave(kind, null, saved)` for each record of the returned
list (`FAMILY`, `SUBFAMILY`, `ITEM`, `BARCODE`), as a save on the item pages does: one change row per record, an item also
records its barcodes, `TAX_STAMP` is never recorded.
- One transaction: the aspect opens it (`TransactionTemplate`, REQUIRED) around the import and the recording; the import's
  `@Transactional` joins it whatever the order of the advices. A failure while recording rolls back the import too, and the
  job ends in error (retried at its next run: the changes engine hands the same rows again).
- Recorded after the import: the `ho_down_sequence` row is locked only while recording. Before recording and every 200
  records the persistence context is flushed and cleared, so each query of the recording does not re-check the rows the
  import loaded.
- No hooks bean, or a null or empty list: nothing recorded, the sequence untouched.
- Since stock point copies step 4, the items and barcodes go in one bulk recording per list, for the stores of their
  points ("Stock points"); the families and sub-families keep one `afterSave` per record.
- Lock and pulls: the head office databases do not use read-committed snapshot, so a store's pull (`GET /ho/down`, read-only
  transaction of 15 s) waits on the sequence row while a batch records, and fails if the recording lasts longer; the store
  pulls again at its next cycle. Keep `erp.happyness.packet-size` such that a packet records in a few seconds (to measure
  at L2): between two packets the sequence row is free and the pulls go through. Seen 2026-10-08 at Happyness: one
  transaction of 1,000 items lasted about 84 s (the import's auto-flush; for the performance step, profiling first).
- Tests: `HeadOfficeErpCatalogueRecorderTest` (one change per record, an item's barcodes again, rollback on a recording
  failure and on an import failure, null or empty list, `TAX_STAMP`, no hooks bean, flush every 200, where the bean exists).

**Invoices from the ERP, step (a): the connector reads the franchise invoices by number** (connector only: no job, no head
office table, nothing in the application layer or in `DynamicsNavConnector` changes; the next steps store them and send them to
the stores). The page `FactureFranchise` (posted sales invoices to franchise customers, lines `FactureFranchiseSalesInvLines`),
GET only. Settings `erp.happyness.invoices.*` and `page.invoices` (`docs/deployment-modes.md`); since release 2.2 the years
and the starting point come from the General Setup (part D of the fixes after the second test of 2.2).

| Part | Detail |
|---|---|
| `ErpConnector.fetchSupplyInvoices(highestByYear)` | Default: an empty list (every other connector). `NavPosPagesConnector` answers `NavPosPagesInvoices.invoices`, its summary kept for the communications log like the catalogue fetches |
| `NavPosPagesInvoices.invoices(highestByYear)` | For each year from the starting year to this year (release 2.2, part D below), prefix `number-prefix` + 2 digits (`FVV26`): read after the highest number the head office gives for that prefix; without one, after the General Setup number when it is of that year, else from the first invoice of the year. Merged, each number once, by number. Nothing is kept by the connector: the head office's numbers are the memory. Dry run: read and summarised, nothing handed. Summary: run, page, per year `after` and `read`, read, left out, notes, handed |
| `NavPosPagesRestClient.readInvoicesAfter(prefix, after)` | `$filter=startswith(No,'FVV26') and No gt '<after>'` (only `startswith` on a first read; quotes doubled; `No gt` alone would also return the later years: the numbers are compared as text), `$orderby=No`, `$top=max-per-run`, next links followed up to `max-per-run`; `$select=No,<customer-field>,Sell_to_Customer_Name,Document_Date,Posting_Date,Client_Franchise,Prices_Including_VAT`; `$expand=<lines>($select=Document_No,Line_No,Type,No,Description,Quantity,Unit_of_Measure_Code,Unit_Price,Line_Discount_Percent,Line_Amount,Total_Amount_Excl_VAT,Total_VAT_Amount,Total_Amount_Incl_VAT)`. `Unit_Cost_LCY`, `Invoice_Discount_Amount` and `Transferred` are never read. The Happyness page has no `Prices_Including_VAT`: BC answers 400 "Could not find a property named 'Prices_Including_VAT'", the read is made again without it and it is not asked again until the next start; any other 400 (a customer field the page does not have) fails naming the page |
| `NavPosInvoiceRow` | A header field by field (the customer field and the lines property are settings), read with exact decimals (`41.000` stays `41.000`) |
| `NavPosPagesMapper.invoices(rows, customerField)` → `ErpSupplyInvoiceDTO` | number, document and posting dates (`0001-01-01`: none), customer number (the configured field), customer name, the three totals **from the first line**, `pricesIncludingVat` (null when the page does not give it), lines (`lineNo`, `type`, `itemCode`, `description`, `quantity` as BigDecimal, `unitOfMeasure`, `unitPrice`, `lineDiscountPercent`, `lineAmount`). `Type` `Item` with an item number: `ITEM` (an item at price 0 is kept); another type with an amount (G/L account...): `OTHER`, no item code; a line without type (a comment, BC writes `" "`; `_x0020_` too) and another type at amount 0: left out (counted). A row without number: left out |
| Warnings (`ErpSupplyInvoiceDTO.warnings`) | An item quantity with more than 3 decimals (2.2.1; until 2.2.0: not whole); prices including the VAT; the lines add up to more than 0.005 away from `Total_Amount_Excl_VAT` (an invoice discount does this too); `Client_Franchise` false; an `Item` line without item number (then `OTHER`, or left out at amount 0); no line (no totals) |

Seen on the Happyness BC (2026-10-08, the 8 invoices of 2021): line types `Item` and `" "` only; whole quantities; units `UN`,
`L` (76 lines) and `ML` (1 line, quantity 90): the stock unit question is open (`Quantity_Base` asked from the NAV team). The
page has `Sell_to_Customer_No` since 2026-10-09 (the NAV team): the invoices are mapped by it, the default customer field.

Tests: `NavPosPagesRestClientTest` (URL, quotes, `startswith` bound, next links, `max-per-run`, the 400 fallback, another 400),
`NavPosPagesMapperTest` (the invented sample `FactureFranchise.json`: Item lines, comments, `OTHER` lines, totals, warnings,
the customer field), `NavPosPagesInvoicesTest` (per year, start number, max per run, dry run, the connector summary),
`NavPosPagesStartupCheckTest`, `NavPosPagesConnectorTest` (the keys bound), `NavPosPagesLiveReadTest#liveReadInvoices`
(skipped unless `-Dnavpospages.live=true`: years 2021, the default customer field `Sell_to_Customer_No`, GET only).

**Invoices from the ERP, ZEN (item variants, 3.1.0, step 9a: the read in `connectors/zen`; 2026-10-25: ZEN's franchise
API)**. The same head office flow (`HoErpInvoiceService`, the store reception: unchanged), the connector `zen` with the
ability `SUPPLY_INVOICES`. The invoices are on ZEN's second custom API (ZEN's NAV team moved them there from NAV's
standard OData V4 page `SalesInvoice`, read until 2026-10-25): `<base-url>/api/sat/franchise/v1.0/companies(<id>)/salesInvoices`,
the id of the zsretail API (`erp.zen.company-id`, or looked up once by `erp.zen.company`: one company, one id), same NTLM
credentials, GET only, lines `salesInvoiceLines`. Settings `erp.zen.invoices.*`, all optional
(`docs/deployment-modes.md`); the starting point is the General Setup "Read ERP invoices after number" (checked by
`ZenInvoiceSettingCheck`: `FVE`, 2 digits of the year, digits). `ZenInvoices` is a copy of `NavPosPagesInvoices` (a connector
sees only erp-api), with these differences:

| Part | Detail |
|---|---|
| Only the stores' invoices | The page holds every posted sales invoice of the company. `ErpInvoiceCustomers.storeCustomerNumbers()` (erp-api; `HoErpInvoiceCustomers`, on a head office with the ERP supply): the ERP customer number of **every store that has one, active or not, whatever it owns**, trimmed, sorted. The filter only tells the stores' invoices from the other sales: an inactive store or one not supplied by the head office is the assignment's business (`STORE_INACTIVE`, `STORE_NOT_SUPPLIED`, assigned later), since an invoice left out at the read is never read again (the read goes on after the highest number saved). None: no GET, a warning, the run's summary `waiting: no store has an ERP customer number` |
| `ZenRestClient.readInvoicesAfter(prefix, after, customers)` | `$filter=startswith(number,'FVE26') and number gt '<after>' and (sellToCustomerNo eq '4110001' or sellToCustomerNo eq '4110002')` (the numbers in upper case, once, quotes doubled), `$orderby=number`, `$top=page-size`, next links followed up to page-size; **no `$select` on the header** (a field named there that the page lacks fails the read, HTTP 400; `cancelled` and `corrective` are read as soon as the page gives them); `$expand=salesInvoiceLines($select=documentNo,lineNo,lineType,number,variantCode,description,quantity,unitOfMeasureCode,unitPrice,lineDiscountPercent,lineAmount)`. The lines' `amount`, `amountIncludingVAT` and `vatPercent` are never read (a head office invoice line keeps no VAT rate; its cost is `lineAmount`). The first invoice (no starting point): `startswith(number,'FVE') and (<customers>)`, `$top=1`, `$select=number`. By number: `number eq '..' or ...`, 20 per GET, whatever the customer |
| Cancelled | **Not on the page yet** (a question for ZEN, `docs/variants-zen-analysis-2026-10-14.md` section F): until ZEN adds it, every invoice is read and, once assigned, sent to its store. Once the page gives `cancelled` true: left out (counted `cancelled` in the summary's `leftOut`, one log line naming them), never handed. A run reads past them: page after page (each after the last number of the one before) until page-size invoices not cancelled or the end of the year, so a page of cancelled invoices cannot hold the year. A cancelled invoice above the highest number saved is read again (and left out) at each run until a later one is saved: the cursor is the head office's highest saved number (`HoErpInvoiceService.highestByYear`), never the connector's. An invoice cancelled in NAV after the head office read it is not undone |
| Corrective | Not on the page yet either. Once the page gives `corrective` true (it cancels a credit memo): read as any other, the warning `corrective invoice (corrective true: it cancels a credit memo)` on the invoice and counted in the summary's notes |
| Lines | `lineType` (NAV's enum `salesLineType`) `Item` with an item number: `ITEM`, item code `ZenMapper.itemCode(number, variantCode)` = `43ZBPND01~001` (`number` alone when `variantCode` is blank), the code of the catalogue sync; the blank option `_x0020_` (a comment) and other types at 0 left out; other types with an amount (`G_x002F_L_x0020_Account`, `Resource`, ...) `OTHER`, e.g. ZEN's rounding line "AVANCES AUTOMATIQUES ET ARRONDIS" at -0.002 |
| Header | The totals from the header: before VAT `amount`, with VAT `amountIncludingVAT`, the VAT their difference (none when one is missing). Warning when the lines' `lineAmount` add up to more than 0.005 from `amount` (`TOTAL_TOLERANCE`: an invoice discount, a line left out). A `currencyCode` that is not blank: the warning `invoice in a foreign currency (currencyCode X)`, also noted. No `pricesIncludingVAT` (ZEN's prices are before VAT): `pricesIncludingVat` null |
| Seller | `erp.zen.invoices.seller-name`, default `ZEN` |

Seen on ZEN's test NAV (the sample `connectors/zen/src/test/resources/zen/salesInvoices.json`, 2026-10-24): one invoice
`FVE2600002` of customer `4110001` (Point de vente El Kef), twelve `Item` lines, the variants `001`-`012` of `43ZBPND01`,
unit `PCS`, some with a line discount, and the G/L rounding line at -0.002 (NAV writes `-0.00200000000000000000`, kept
as sent); the lines add up to `amount` 133.798, `amountIncludingVAT` 159.22 (VAT 25.422); `orderNo` `CV26000002`, the
sales order it delivers (3.1.1: `ErpSupplyInvoiceDTO.orderNo`, a store's order of that ERP number becomes `DELIVERED`,
`store-orders.md`, "Delivered"; kept in `ho_erp_invoice.order_no`). Tests: `ZenMapperInvoicesTest`,
`ZenInvoiceClientTest`, `ZenInvoicesTest` (connectors/zen), `ZenStartupCheckTest` (network-tests).
`headoffice.supply.source` stays `HEAD_OFFICE` in the configs until the live test (step 9b) and ZEN's answer on the
cancelled invoices.

**Invoices from the ERP, step (b): the head office side** (tables, the two-step job, the store's ERP customer number, the
supply source switch; no store code, nothing sent to the stores yet, no page). `headoffice.supply.source=ERP`
(`docs/deployment-modes.md`), accepted only on a head office whose catalogue only comes from the ERP, with the connector.

| Part | Detail |
|---|---|
| Switch | `NodeOwnership.isSupplyFromErpSourceSet`, `ApplicationModeService.isSupplyFromErpSource()`, `GET /config` `supplySource`, the startup line says "supply invoices from the ERP". `@ConditionalOnInstallation(HEAD_OFFICE_OWN_SUPPLY)` (= `isHeadOfficeWithoutErpSet` and the source not ERP) replaces `@ConditionalOnInstallation(HEAD_OFFICE_WITHOUT_ERP)` on `HoDeliveryService`, `HoSupplyInvoiceService`, `HoSupplyPriceService` and their three APIs; `@ConditionalOnInstallation(HEAD_OFFICE_ERP_SUPPLY)` (= `isErpCatalogueOnlySet` and the source ERP) on `HoErpInvoiceService` and `HoErpInvoiceAPI`. The catalogue feed, the selling price lists, the network stock and `HeadOfficeSupplyAPI` keep `@ConditionalOnInstallation(HEAD_OFFICE_WITHOUT_ERP)` |
| One SUPPLY provider | Head office without an ERP and catalogue-only head office: `HoDeliveryService`; catalogue-only with the source ERP: `HoErpInvoiceService`; a store and a head office whose ERP owns all three: none, as before (`SupplySourceBeansTest` scans every `DownDomainProvider`). Until step (c) `HoErpInvoiceService` answers no record (`load`, `currentTargets` empty): nothing reaches a store, the startup backfill records nothing |
| Confirmations | `HeadOfficeSupplyAPI` (`POST /ho/supply/confirmations`, `/stock`) injects `SupplyConfirmationReceiver`, implemented by `HoDeliveryService` and `HoErpInvoiceService` (exactly one where the API exists) |
| `ho_erp_invoice` | `bc_number` (unique `uk_ho_erp_invoice_number`), `year_prefix`, `document_date`, `posting_date`, `customer_no`, `customer_name`, `store_id` (null until found; plain id like `ho_delivery.store_id`, no foreign key), the three totals, `status` `READ` (no store yet) / `SENT` (store found) / `RECEIVED`, `mapping_status` (`ASSIGNED`, `NO_CUSTOMER`, `NO_STORE`, `STORE_INACTIVE`, `STORE_NOT_SUPPLIED`; null while held), `held` + `hold_reason`, `warnings` (one per line), `read_at`, `sent_at`, `received_at`, `received_by`, `store_note`, `confirmation_received_at`, `difference`, audit columns. Created by Hibernate like the other `ho_*` tables |
| `ho_erp_invoice_line` | `invoice_id`, `line_no` (the ERP's, unique per invoice), `line_type` `ITEM`/`OTHER`, `item_code`, `item_id` (head office item, null when not in its catalogue), `description`, `quantity` (DECIMAL(18,3) since 2.2.1, as the ERP sends it; null with more than 3 decimals; int and null when not whole until 2.2.0), `unit_of_measure`, `unit_price`, `line_discount_percent`, `line_amount`, `unit_cost` = `line_amount / quantity` at 5 decimals (null at amount 0, on an `OTHER` line, without a quantity above 0), `quantity_received` (DECIMAL(18,3) since 2.2.1) |
| `ho_store.erp_customer_no` | The store's BC customer number: the invoices are mapped by their `Sell_to_Customer_No` (the default customer field). Trimmed; unique at any case: `StoreService` answers 409 naming the other store; filtered unique index `ux_ho_store_erp_customer_no` (`WHERE erp_customer_no IS NOT NULL`) by `db/2.1.0/update.sql` and, when missing, at the start of a head office (`StoreErpCustomerIndex`: Hibernate cannot create a filtered index). A filtered index needs `QUOTED_IDENTIFIER ON` for every `INSERT` or `UPDATE` of `ho_store`: JDBC has it; sqlcmd needs `-I` (added to `devenv/common.ps1`) |
| Step 1, `readNew` | The highest `bc_number` per `year_prefix` of the table goes to the connector (`ErpSynchronizationManager.pullSupplyInvoices`, communications log `IMPORT_SUPPLY_INVOICES`); a year without one starts at the connector's start number. Each invoice in its own transaction, without a store; a number already here is skipped, also when another run saved it meanwhile (unique violation). Item codes not in the head office items: "items not in the catalogue: ..." in the warnings, the invoice is saved. Held (never given to a store): an item quantity with more than 3 decimals (2.2.1; until 2.2.0: not whole, those are read again by number: `decimal-quantities.md`, step 4), prices including the VAT. The first unexpected failure stops the saving and the run ends in error after step 2: the next run reads after the highest number saved, so no invoice is passed over |
| Step 2, `assignStores` | Every invoice without a store and not held, by number, each in its own transaction: the store whose `erp_customer_no` is its customer (any case), active, `ownerSupply` null or `HEAD_OFFICE` → `store_id`, `SENT`, `sent_at`; otherwise `mapping_status` says why and the next run tries again. Step 2 also runs when step 1 failed. `afterAssigned` is the marked hook where step (c) records the copy down |
| Run summary | read, saved, skipped, held, assigned, unassigned (by reason), failed; logged, kept in memory (`lastRun`, in the list answer) |
| Job | `ErpSyncJobType.IMPORT_SUPPLY_INVOICES`: `ErpSyncJobRunner` calls `erp/api/ErpSupplyInvoiceImport` (field `ObjectProvider`, so the constructor is unchanged), `ErpSyncWarningException` when absent; no checkpoint. Seeded by `ZZDataInitializer` only with the source ERP (every 15 minutes, disabled), also on a database whose jobs were seeded before. `HeadOfficeErpJobs.OFFERED_WITH_ERP_SUPPLY`: offered only on that head office, refused (and switched off at each start) on every other one |
| REST (for step d) | `admin/headoffice/erp-invoices`: `GET` (storeId, status, mapping, held, withWarnings, withDifference, search, page, size; `{content, ..., lastRun}`; withWarnings / withDifference `true` = only the invoices whose `warnings` column is not empty / whose `difference` is true, in the value and the count queries; absent or `false` = no filter. The page `ErpInvoices.vue` sends both switches: the whole page is paged, searched and filtered by the server), `GET /{id}` with lines, `POST /match-stores` (step 2 alone), `POST /run-now` (the ERP jobs' run now of the job: admin only, its status and log; `{job, summary}`). Permission `read:admin-headoffice-erp-invoices` added to the head office ADMIN at each start (the route comes in step d) |
| Confirmations | `receiveConfirmations`: by number and `line_no`, every item line required (an `OTHER` line is refused), each in its own transaction, idempotent like the BLs; `RECEIVED`, `received_at/by`, `store_note`, `difference`; another store's number, or an invoice without its store yet: "unknown invoice" |

Tests: `ModeQuestionTruthTableTest#supplySource` (the five modes and the refusals), `SupplySourceBeansTest` (the beans per
mode, one SUPPLY provider, one confirmation receiver), `HoErpInvoiceServiceTest` (10: two runs, the highest number per year,
the stores, held, warnings, a number saved meanwhile, a failure, confirmations, the page), `HeadOfficeErpJobsTest`,
`HeadOfficeErpTest` (the refused set with the new job), `StoreServiceTest` (the ERP customer number unique),
`ZZDataInitializerRolesTest` (the new permission), `AppConfigAPITest` (`supplySource`), `ErpCatalogueHeadOfficeTest` and
`OnHeadOfficeCatalogueConditionTest` (the supply beans now carry `@ConditionalOnInstallation(HEAD_OFFICE_OWN_SUPPLY)`).

**Invoices from the ERP, step (c): the ERP invoice reaches the store** (reception with stock, cost and purchase invoice in
one action; the store side stays under `@ConditionalOnInstallation(SUPPLY_FROM_HEAD_OFFICE)`, so an ERP store and a plain BL are unchanged).

| Part | Detail |
|---|---|
| Copy down | `ErpInvoiceCopyDTO`, kind `ERP_INVOICE`, record `ERPINV:<bc_number>`, to its store only: `invoiceNumber` (never `number`), `documentDate`, `postingDate`, `sellerName` (`erp.happyness.invoices.seller-name`, default `Head office`), `customerNo`, `customerName`, `sentAt`, the three totals, lines (`lineNo`, `lineType`, `itemCode`, `description`, `quantity`, `unitPrice`, `lineDiscountPercent`, `lineAmount`, `unitCost`). `HoErpInvoiceService.afterAssigned` records it (`recordChange`) in the assignment's transaction; `load` answers the store's `SENT` or `RECEIVED` invoices, never a held one or another store's; `currentTargets` gives every assigned invoice, so the invoices assigned in step (b) reach their store through the backfill at the first start of this build |
| A store not upgraded | Its handler reads the record as a BL, finds no number and counts an error without a retry row, and the puller saves the page's cursor: that store skips the invoice. After its upgrade, delete its `hol_down_cursor` row of `SUPPLY` (the next pull starts again from the start; documents already here are never changed) |
| Store tables | `hol_delivery`: `document_kind` (`BL` default / `ERP_INVOICE`), `seller_name`, `customer_name`, `total_excl_vat`, `total_vat`, `total_incl_vat`. `hol_delivery_line`: `line_type` (`ITEM` default / `OTHER`), `unit_price`, `line_discount_percent`, `line_amount`, `unit_cost`, `cost_applied`. `db/2.1.0/update.sql` adds them with the defaults (existing rows: `BL`, `ITEM`); the application also reads null as `BL` / `ITEM`. An `OTHER` line keeps `item_code` = `""` (the column stays NOT NULL) |
| Saved | `SupplyDownHandler`: kind `ERP_INVOICE` → `DeliveryReceptionService.saveReceived(ErpInvoiceCopyDTO)`: number = `invoiceNumber`, `TO_RECEIVE`; `ITEM` lines resolved to the store's head office item or waiting, like a BL line (quantity sent = quantity invoiced); `OTHER` lines with their amount, no item, quantity 0. Tracked `APPLIED` ("items not in this store yet: ..."), `ERROR` retried. A number already here is never changed |
| Reception | The same page and Confirm (`receive`). `ITEM` lines take the quantity received; an `OTHER` line takes none (a quantity for it: 400). Stock as for a BL. Costs (rule of the NAV team, 2026-10-09), once per item (`cost_applied`), from each paid line (amount above 0) whatever the quantity received, even 0 (the prices are per unit): `lastDirectCost` = the line's `Unit_Price` (before the line discount and the VAT), `lastDirectNetCost` = its net unit cost (`line_amount` / quantity invoiced = `Unit_Price` x (1 - `Line_Discount_Percent` / 100)); the same item on several paid lines: the highest `Line_No` wins; `updatedBy` `HEAD_OFFICE`. 3.1.2: `costPrice` is the weighted average cost, the entry of the item's paid lines together ("Item costs (CMP)"); a line received at 0 leaves it as it is. The selling price (`unitPrice` of the item) is never touched: only the catalogue writes it; the header discount is never read, by bulk updates (`ItemRepository.updateLastCosts`, `applyEntryCost`: the item entity is never saved, its stock is changed by native updates in the same transaction). A line at amount 0 (tester, gift) never changes a cost. A line waiting for its item (also one received at 0, for its costs) gets stock and costs later in `applyWaitingStock` (record codes `BL:` / `ERPINV:` in its answer) |
| Purchase invoice | In the reception's transaction, `SupplyInvoiceWriter.saveFromErpInvoice`, once by number, **no cost**: vendor `HEAD_OFFICE` (created with the seller name when absent, kept as it is otherwise), number and date of the ERP, the three totals copied, origin `HEAD_OFFICE` (consult-only), notes "ERP invoice <number> - <seller>". `ITEM` lines as invoiced: quantity invoiced, unit price = unit cost, the item's VAT when known, totals from the line amount; an item not here: no item, code and name in the description, attached later by `attachItems` from `applyWaitingStock`. `OTHER` lines: no item, quantity 1, their amount. `hol_delivery.invoice_number` = the ERP number |
| Confirmation up | `SupplyPushService` unchanged (number, lines, quantities), item lines only; `HeadOfficeSupplyAPI` → `SupplyConfirmationReceiver` (`HoErpInvoiceService`, by `bc_number` and `line_no`) |
| Reads | `ReceivedDeliveryDTO`: `documentKind`, `sellerName`, `customerName`, totals; per line `lineType`, `unitPrice`, `lineDiscountPercent`, `lineAmount`, `unitCost`, `costApplied`, and on an ERP invoice `sellingPrice` (the store's item price with its VAT, null when missing) and `lineTotal` (quantity received, or invoiced before, x unit cost) |
| Page (frontend) | `DeliveryReception.vue`: an ERP invoice is titled "Invoice <number> from <seller>", columns Item, Invoiced, Received (editable, item lines), Selling price, Unit cost, Line amount, `OTHER` lines greyed without quantity, the three totals, a banner listing the items not here yet; the same Confirm. No print button (it prints from the purchase invoices). A BL renders as before |

Tests: `DeliveryReceptionServiceTest` (saved once, 5 of 6, a 40 % line of BC, the last costs of the highest line and the CMP of both, a tester, received 0, the CMP cases, the selling price untouched, a missing item later, an `OTHER`
line, a plain BL), `SupplyInvoiceWriterTest` (no cost, vendor kept, attach), `HoErpInvoiceServiceTest` (copies down,
backfill after a restart, confirmations through `HeadOfficeSupplyAPI`), `SupplyErpInvoiceRoundTripTest` (end to end, the
old reading refuses the copy), `QueryParameterBindingTest` (now with `HoErpInvoiceRepository` and `updateLastCosts`).

### Stock points (release 2.2, in progress)
A head office whose catalogue comes from the ERP (`erp.connector=happyness`) has several points de stock: each one
is a `Location_Code` of the items page (FRANCHISE, a store's own location). Each store gets one point or none; a store
with a point will receive only the items of its point, with that point's fields. The word "location" is not used at
the head office. Plan: (1) tables and list API, (2) the items run writes the rows per point, (3) the store's point and
the filtered send, (4) screens, (5) rehearsal against 2.1, (6) docs and version.

Done (step 1):
- `ho_stock_point` (`HoStockPoint`): `code` (the ERP's Location_Code, trimmed, uppercase, unique, 20 characters,
  final), `name`, `active`, `sort_order` (1 first: the first point where an item is active will give the item's default
  copy).
- `ho_stock_point_item` (`HoStockPointItem`): `stock_point_id`, `item_id` (plain ids, unique together), `name`,
  `description`, `family_code`, `sub_family_code` (codes, as the ERP import receives them), `unit_price` (meaning of
  `item.unitPrice`, before VAT), `active`. Written by the items run from step 2, never deleted.
- `ho_store.stock_point_id`, nullable (null = no point, the catalogue as in 2.1). Set by no endpoint yet.
- `erp.happyness.location-code` is no longer required at startup and leaves the startup line. No point is created
  from it: the head office creates its points itself before any items run. Until step 2 the items run still reads the
  line.
- API `admin/headoffice/stock-points` (JWT; `HoStockPointAPI`, `HoStockPointService`; only on a head office whose
  catalogue comes from the ERP with `erp.connector=happyness`, 404 elsewhere):
  `GET` (list order), `GET /{id}`, `POST {code, name, active}` (201, placed last), `PUT /{id} {name, active}`,
  `DELETE /{id}` (204), `PUT /order [id, ...]` (every id once; numbered 1, 2, 3...). Each point carries `itemCount`
  and `storeCount`. 400: code or name missing, code too long, code changed, order not every id once. 409: code that
  exists at any case, deactivating or deleting a point used by a store, deleting a point that has items (deactivate it).
- Tests: `HoStockPointServiceTest`, `NavPosPagesStartupCheckTest` (no location-code needed).

Done (step 2), the items run (`CatalogueEngine.items`):
- `erp.happyness.location-code` is read nowhere any more (the property is gone; since code cleanup step 8 a leftover line stops the startup). The
  items page is read once per **active** point, in list order (`NavPosPagesSource.readItems(code)`, `$filter=Location_Code
  eq '<code>'`). No active point: the run reads nothing, writes nothing, and its summary says
  `waiting: no active point de stock: create one (Catalogue > Points de stock)`.
- Every point is read before anything is applied: a failed read fails the run, nothing is written.
- The item row is a default copy: the first point of the list where the item is active, else the first that has it.
  That merged list goes through the compare and the import of 2.1, unchanged. With one point it is that point's read,
  so the item table gets exactly the 2.1 values.
- Each point's rows (`HoStockPointRows`, port `core/erp/engine/StockPoints`, was `NavPosPagesStockPoints`): new, changed (name, description, family,
  sub-family, active, the price with VAT at 3 decimals), gone from the point = inactive, never deleted. Written after
  the items (a row needs its item), in packets of `packet-size`, each packet one transaction; a row whose item is not at
  the head office is left out and handed again at the next run. Same rules as the item: a blank Description keeps the
  row's name and description (a new row takes the code as name); a family or sub-family of the ERP that is not at the
  head office keeps the row's one. The TAX_STAMP ERP item gets no row.
- A point that answers no row: its rows are not touched and count, as they are, for the item's copy; no item is
  deactivated in that run (guard `stock points that answered no item (X): N items not deactivated`; when every point is
  silent, the 2.1 guard text). An inactive point is not read: its rows stay; an item found only there is deactivated.
- Summary: the 2.1 keys (read = rows of every point, leftOut and notes added up), plus `stockPoints`
  `{code: {name, read, noAnswer?, new, changed, deactivated, written, durationMs}}` in list order (durationMs: the read
  and the writing of that point's rows). Dry run: read and counted per point, nothing written.
- Nothing is recorded for the stores (step 3). Families, sub-families, barcodes and invoices unchanged.
- Tests: `CatalogueEngineTest` (the 2.1 cases with one point FRANCHISE; one point's rows equal the items, a second run
  writes nothing; no point; two points with prices, the first active point, an item of one point only; gone from one
  point; a silent point; a failed read; an inactive point; list order; dry run).

Done (step 3a), the store's point and the filtered send:
- `ho_store.stock_point_id` is set at creation (`stockPointId` in the body) or with
  `PUT admin/headoffice/stores/{id}/stock-point {"stockPointId": 2 | null}`; the generic PUT ignores it. Optional. 400:
  unknown or inactive point, a point without rows ("run the items job first"), a head office without stock points.
- A store **without** a point: `HoCatalogueService.load` runs the 2.1 code, untouched.
- A store **with** a point (`load`): an ERP item (erp_external_id set) is answered only when the point has a row for
  it, built from the item, then the row's name, description, family code, sub-family code, price and active flag
  (active only when the item is too); price: the store's selling price list line first, then the row's price. A barcode
  is answered only when its item has a row in the point, active only when the barcode, the item and the row are
  active. Anything else is answered as removed (inactive at the store). Items without an ERP id (hand-made, TAX_STAMP
  excluded as always) go to every store as before. Families and sub-families are not filtered.
- Recording (`CopiesDownFeed.recordChanges`, in bulk: one sequence update per batch, each code its own number):
  rows written by the items run (`HoStockPointRows.write`, same transaction) are recorded for the stores of that point
  only, with the barcodes of the items that entered the point or changed their active flag; a point without a store
  records nothing (the sequence does not move). A store whose point changes (given, changed, taken away) gets the
  items with a row in its previous or its new point (active or not, TAX_STAMP never) and their barcodes again, for
  that store only, in the same transaction as the change (stock point copies, step 2: before, every item and barcode of
  the head office; the copy of any other item does not depend on the point; queries
  `HoStockPointItemRepository.findItemCodesOfPoints` / `findBarcodesOfPoints`): same numbering
  (`CopiesDownFeed.recordChangesForStore`), rows written by `JdbcDownChangeBatch` (3.12.0: one MERGE for 500 codes; another
  number of rows than of codes stops the transaction). A new store created with a
  point gets the items of its point and their barcodes recorded for it, as for an assignment
  (`StoreService.create`, transactional; stock point copies, step 3); created with no point, nothing.
- **A store's catalogue prepared in the background** (3.12.0; `HoCataloguePreparations`, `HEAD_OFFICE_ERP_CATALOGUE_ONLY`). ZEN's
  345,281 change rows, written in the request that created the store, took 2 min 26 s and held the catalogue's sequence: every other
  store's pull waited.
  - More than 1,000 items: the transaction of the creation, or of the change of point, only writes a row of `ho_catalogue_preparation`
    (the store, its points, the last item done, how many, why it failed); undone, nothing waits. After the commit one thread takes the
    items by id, 1,000 at a time with their barcodes: the change rows of a block and the row's progress are one transaction, 0.2 s of
    the sequence's lock. 1,000 items or fewer: recorded in the request, as before.
  - The save's after-commit hook wakes the thread (`wake()`). The same thread also looks every minute for a store that waits (one
    short read when none does), so a lost call never leaves one: on a screen test the hook called Spring's own `resume()`, which
    does nothing (a `TransactionSynchronization` has a method of that name), and the store waited for ever. One thread for both:
    never two preparations at once, no block done twice.
  - Stopped in the middle: the next start goes on after the last block; no item gets two numbers. A block that fails, a Java error
    included, is tried again a minute later, the reason in the log and on the row. The point changed again before the end: from the start, with the items of every point. The store
    deleted meanwhile: the row goes.
  - The store never takes a part of a catalogue for the whole: while its row is there its pull of `CATALOGUE` is answered without a
    record, with its own cursor, `more` and `preparing: true` (`DownDomainProvider.preparing`, read before the horizon). A 3.12.0 store
    asks again at its next cycle, 5 s later (the job's message says why); an older one ignores the field, applies the empty page and
    asks again. The other domains are not held.
  - `GET /admin/headoffice/stores`: `cataloguePreparation` `{done, total, failure}`, null when it is ready; the Stores page shows it.
  - **DB**: section `catalogue-preparation` of `db/3.12.0/update.sql`. Tests: `StoreCreationPreparationTest` (the
    real save, its hook and the thread), `HoCataloguePreparationsTest`,
    `HoCataloguePreparationTableTest`, `JdbcDownChangeBatchTest`, `CopiesDownPullerTest.beingPrepared`.
- Packs whose component is not in the store's point, promotions on such an item, and head office BLs keep the 2.1
  wait at the store (documented, no rule).
- Tests: `HoStockPointCatalogueTest` (two points with different items and prices; no point = 2.1 answer; price list
  first; row changes for the point's stores only; no store, no recording; a store moved and back, moved from P1 to P2;
  a store created with a point, with none, with a point that cannot be given; assignable points);
  `StockPointCopiesQueryTest` (the queries of the stores of an item and of the codes of a point, with Hibernate over H2).

Done (stock point copies, step 4), a store is told only about the items of its point:
- On a head office whose catalogue comes from the ERP (`HoCatalogueService.recordsByStockPoint`), an item that came from
  the ERP and its barcodes are recorded for the stores whose point has a row for the item, active or not
  (`HoStockPointItemRepository.findStoreAndItemIds`), never for every store; an item in no point records nothing. This
  holds for every recording: the ERP imports, a save, a delete, a pack change (`afterSave`, `beforeDelete`,
  `afterPackChanged`), the startup backfill (`currentTargets`). A hand-made item and its barcodes still go to every store;
  TAX_STAMP never; families and sub-families still to every store. `load` is unchanged: it still answers each store from
  its point's rows. So a store with no point, or with another point, is no longer told the codes of the other points'
  items (they came back as removed and changed nothing at the store).
- The ERP imports (`HeadOfficeErpCatalogueRecorder`): one bulk recording per imported list
  (`HoCatalogueService.erpItemsSaved` / `erpBarcodesSaved`), the codes grouped by stores, one `recordChanges` (one
  sequence update) per group, instead of one `afterSave` per record. Before an import of barcodes, the value and the item
  of the barcodes it may change are read as the import finds them (by ERP id, then by value; `barcodesBefore`): a
  barcode moved to another item also goes to the stores of its old item (every store when that item was hand-made), so a
  store that had it gets it as removed; a value changed under the same ERP id records the old value too, to the same
  stores.
- An item saved by an import before its point's rows exist (a new item) records nothing; the rows written next record it
  for the stores of the point (`stockPointRowsChanged`). An item change that moves no row (VAT, active flag, type, unit,
  packs) or a barcode run reaches the stores of the item's points through the recording above.
- Lock: `stockPointRowsChanged` reads the stores of the point, and `storeStockPointChanged` the rows of the points, after
  taking the lock of the sequence row (`CopiesDownFeed.lockSequence`, no number taken). An items run and a store given the
  same point at the same time: the second to take the lock sees what the first committed. The databases seen do not use
  read-committed snapshot: there the two transactions can also end in a deadlock, one of them fails and is done again (the
  next items run, or the user's save); nothing is missed silently.
- Tests: `HoStockPointSyncTest` (through the real aspect: an item change that moves no row, an item in no point, a
  barcode run, a barcode moved between points, from a hand-made item, a value changed under the same ERP id; a pack
  change; a new item then its rows; a delete; the startup backfill and a second start), `StockPointCopiesQueryTest` (the
  backfill and before-import queries), `HoStockPointCatalogueTest` (a store is no longer told the other point's items).

Done (stock point copies, step 5), the upgrade of an existing database:
- At each start, before the backfill (`CopiesDownFeed.initialise` runs every `CopiesDownUpgrade` first; a failed one is
  logged as a WARN and the start goes on), on a head office whose catalogue comes from the ERP
  (`ErpCatalogueRowsUpgrade`): each every-store row of an ERP item or of a barcode of an ERP item, written before step 4,
  is split into one row per store whose point has a row for the item (active or not), with the same `change_version`,
  then deleted. A store that already has its own row for the code keeps the higher number. One transaction, set-based
  SQL (an UPDATE, an INSERT ... SELECT, a DELETE), no timeout; the sequence is not touched.
- Effect for each store: every code of its point's items keeps the number it would read, so a store that has pulled
  past it reads nothing again, and a store behind it (created with a point before step 3, not pulled since) still reads
  it from its own row. A store with no point, or whose point does not have the item, is no longer told about it.
  Families, sub-families, hand-made items, TAX_STAMP and codes of deleted records are not touched.
- It runs only while such every-store rows exist: a second start counts none and changes nothing. Log line
  `Head office copies down, upgrade: every-store rows of ERP items and barcodes: N deleted; store rows: N written with
  their number, N raised to it`.
- Its SELECT parts were run on the 2.2 test database `pos_headoffice_222_test` (SQL Server): 3,317 every-store ERP rows,
  no store with a point there, so that database would lose those rows and get none per store.
- Tests: `ErpCatalogueRowsUpgradeTest` (H2, tables named as on SQL Server: three stores, one created with a point and never
  pulled, one with its own rows older and newer, one without a point; what each store reads before and after; a second
  run; nothing to do), `HoStockPointSyncTest.upgradesBeforeBackfill`; `InstallationBeansProofTest` (the record gains
  `ErpCatalogueRowsUpgrade` on the head offices whose catalogue comes from the ERP only).

Done (step 3b), invoices from the ERP:
- When an invoice gets its store (`HoErpInvoiceService.assignStores` / `matchStoresNow`) and that store has a point,
  the item lines whose item came from the ERP and has no row in that point are named in a warning
  `items not in the point de stock of this store: A, B`, added to `warnings` (the "with warnings" filter finds it).
  A warning only: the invoice is sent as before and the store waits for the item as in 2.1. Not recalculated when the
  store's point changes later. A store without a point, and items made at the head office: no new warning.
- Tests: `HoErpInvoiceServiceTest` (`itemsOutsideTheStockPoint`, `storeWithoutStockPoint`).

Done (step 4), the screens (frontend routes with `meta.erpCatalogue`: menu, guard and Roles page only when
`appConfig/erpOwnsOnlyCatalogue` and, 3.1.1, `appConfig/headOfficeStockPoints` (GET /config `headOfficeStockPoints`:
the connector has `HEAD_OFFICE_STOCK_POINTS`, so the Stock points API exists; `ApplicationModeService.
isHeadOfficeStockPoints`); hidden on a store and on every other head office):
- **Points de stock** (`/headoffice/stock-points`, `StockPoints.vue`, Catalogue menu, permission
  `read:admin-headoffice-stock-points`): the list in reading order (up and down buttons send the whole order), code,
  name, status, items (3.1.1: a link to Item cards on the point, `?point=<id>&pointStatus=ALL`), stores, last read;
  create, rename, activate, deactivate, delete with the API's messages.
- **Items by point de stock**: retired in 3.1.1, see Item cards' point filter ("Fiches items", "Point de stock filter,
  3.1.1" and "Point de stock values, 3.1.1 step 2"). Its route `/headoffice/stock-point-items?stockPointId=` sends on to
  Item cards (`fromStockPointItems`: `point`, `pointStatus=ALL`); its API (`GET .../stock-points/items` and
  `/items/{rowId}`, `HoStockPointItemsService`, `findRows` / `findRowsSearched`) and the permission
  `read:admin-headoffice-stock-point-items` are gone (a role row that has it stays, unread).
- **Stores page**: a column "Point de stock" (a warning badge when the store has none; 3.14.0, `stockPointColumnShown`: hidden when no store has
  a point and every store that ever connected reads its items from the ERP itself, such a store shows "-"), a select next to the ERP
  customer number at creation and in edit (the active points with items, and "None"); changing the point of an existing
  store asks a confirmation saying the items of the previous and the new point, with their barcodes, are sent to it again
  (ZSRetail-Front release/2.3.0, stock point copies), then `PUT .../stock-point`.
- Backend: the last read of each point (`ho_stock_point.last_read_at`, `last_read_status` OK / NO_ANSWER / FAILED,
  `last_read_summary`), written by the items run (`StockPoints.recordRead`, never in a dry run; a failed read,
  a failed packet of items or of rows is FAILED with its message), in the list of points (3.1.1: the rows' page API
  retired with the page, above). The permission `read:admin-headoffice-stock-points` is given to ADMIN at startup
  (`ZZDataInitializer.HEAD_OFFICE_ADMIN_PERMISSIONS`).
- Tests: `CatalogueEngineTest.lastReads`, `ZZDataInitializerRolesTest`, `ErpAbilityBeansTest.headOfficeStockPointsFlag`.

Fixes after the first test of 2.2 (head office whose catalogue comes from the ERP only):
- **One job, "Sync catalogue"** (`ErpSyncJobType.SYNC_CATALOGUE`, `core/erp/engine/CatalogueJob` (was `NavPosPagesCatalogueJob`) through the runner's hook
  `ErpCatalogueSync`): in one run, every family (in packets, again while some are held back), every sub-family, the items
  and the rows of every point de stock, then the barcodes (the barcode run until it has caught up, the barcodes of the
  new items included). Seeded disabled ("0 0 * * * *") only on this head office; the four separate catalogue jobs are
  refused there (switched off at each start, hidden, not run); every other installation refuses SYNC_CATALOGUE.
- A part that fails stops the run there (the parts before it stay saved; the next run goes on). Nothing shows as a
  success when it did nothing: no active point de stock ("No point de stock: create one in Catalogue > Points de stock,
  then run the job again."), a part that waited, was refused (a run already running) or kept something back (a guard),
  a barcode run not caught up, and a dry run make the run a warning with the reasons (`ErpSyncWarningException`: "Run
  now" shows them, the job's status is WARNING). One row of the communications log per run (operation
  SYNC_CATALOGUE): `parts` with each part's counts and `durationMs`, `result`, `message`.
- The items run counts the items whose family or sub-family is not among the ERP's categories (imported without it, as
  before): `notInCategories` and `notInCategoriesFirst` (the first ten, "code (family X)").
- **Price lists** are not used on this head office: no menu entry or route (`meta.notWithErpCatalogue`), every request
  on `/admin/headoffice/price-lists` and the PUT of a store's selling price list answer 403 (`HeadOfficeErpCatalogueFilter`),
  no selling price list on the Stores page. Existing lists and store settings are kept as they are (a list a store
  already had still gives its price in the copies; nobody can change it here).
- Items by point de stock (popup and Barcodes column fixes): retired in 3.1.1, see Item cards point filter.

Fixes after the second test of 2.2 (head office whose catalogue comes from the ERP only):
- **A. Price lists.** Selling price lists are not used: the price sent to a store is always its point row's price (an
  item made at the head office keeps its own price); an old list on a store is ignored, not deleted
  (`HoCatalogueService.listPrices` is empty there; `HoPriceListService` lists, creates and gives no selling list,
  `SELLING_NOT_USED`; the PUT of a store's selling list is refused by `HeadOfficeErpCatalogueFilter`). Supply price
  lists stay reachable when this head office makes its own BLs and invoices (headoffice.supply.source=HEAD_OFFICE): the
  Price lists page shows, supply lists only; it is hidden (menu, route, API 403) only when the supply comes from the
  ERP. This replaces the price list point of the first fixes.
- **B. A store with no point de stock** receives only point rows, never the item table: it is a point with no rows,
  so every ERP item and ERP barcode is answered as removed (an item made at the head office still goes everywhere). The
  2.1 path stays only on a head office with a manual catalogue. The point stays optional ("None"); the Stores page shows
  "No point de stock: this store receives no items." on that line. Moving a store to or from "None" sends the items
  of the point it leaves or gets again (stock point copies, step 2). The ERP invoice warning follows the same rule (every ERP item line of a store with no point is
  named). Before deploying: give every store its point, or its items become inactive at its next pull.
- **C. Roles on a head office.** A new head office database gets only the ADMIN role and the admin user (no
  RESPONSIBLE, no POS_USER, none of their users; `ZZDataInitializer.ensureDefaultRoles` / `initUsers`). Nothing on a head
  office needs those two roles: the user's legacy role is worked out from the role's name, a custom role gives
  RESPONSIBLE or POS_USER without the rows, and a cashier role cannot sign in on a head office. An existing head office
  database keeps them as they are (nothing deleted or changed). The head office Roles page lists only the permissions
  of the pages this head office shows (the menu's rule) and has no "POS role" switch; the admin can still create roles
  (since the last step of 2.2, a head office page: see "Store pages as in 2.1.0" below). A store keeps its three
  roles, its default users and all its permissions.
- **D. Where the invoices from the ERP start.** The file lines `erp.happyness.invoices.years` and
  `invoices.start-number` are gone: until code cleanup step 8 a line left in a file was ignored with a WARN; since
  then it stops the startup (a dead key of the connector, `HappynessConnectorDescriptor.deadKeys`). One General Setup setting, seeded only on a head office with
  `headoffice.supply.source=ERP`: "Read ERP invoices after number" (`ERP_INVOICES_READ_AFTER`, empty by default), with
  "Last invoice read" (`ERP_INVOICES_LAST_READ`, read only, written after each run by `HoErpInvoiceService`: the highest
  number saved). A value that is not an invoice number (prefix, 2-digit year, digits) is refused with a clear message
  (`NavPosPagesInvoiceSettingCheck`, through `GeneralSetupValueCheck`; the API answers 400 and the screen shows it).
  The two settings are shown on the head office General Setup page (card "Invoices from the ERP"), not on the store
  General Setup page.
  The years read (`NavPosPagesInvoices.invoices`): with no invoice saved, from the year of the setting's number (empty: the
  year of the oldest invoice on the page, one GET `$top=1`; an empty page reads nothing) to this year, its year after
  the number, the later years from their start; with invoices saved, from the oldest saved year to this year, each
  after its highest saved number, the setting ignored, so changing it reads no old invoice. Summary `startingPoint`.
  The rest of the invoice flow is unchanged.

**Store pages as in 2.1.0 (last step of 2.2).** A page a store uses stays exactly as in release/2.1.0; what is
specific to a head office is in a head office page (`src/views/admin/headoffice/`, routes in
`src/router/headoffice-routes.js`, the head office menu points to them; same route names and permissions as before):

| Head office page | Instead of | What differs |
|---|---|---|
| `HeadOfficeUsers.vue` (Settings > Users) | `UserManagement.vue` | No badge (badge code, expiration, badge permissions, revoke, reactivate); the role list offers the roles that exist (`GET /app-roles`, the first one by default); the badge fields are never sent, so a user's badge is kept as it is |
| `HeadOfficeRoles.vue` (Settings > Roles) | `RoleManagement.vue` | Only the permissions of the pages this head office shows, named by their menu entry; no "POS role" switch (an existing role keeps its flag); select all / none change only the listed permissions |
| `HeadOfficeErpCommunications.vue` (ERP > communications) | `ErpCommunications.vue` | `extends` the store page; only the operation filter adds `SYNC_CATALOGUE` |
| `HeadOfficeGeneralSetup.vue` (Settings > General Setup) | `GeneralSetupManagement.vue` | Only the settings a head office reads, by its mode (below); same look and same save (the changed values, `PUT /general-setup/{id}` each); a refused value shows its reason under its field and in the error toast |

The guard of the points de stock and of the price lists (`meta.erpCatalogue`, `meta.notWithErpCatalogue`) is the
route guard `byCatalogueSource` of those head office routes (it was in `src/router/index.js`, now as in 2.1.0).
`RoleManagement.vue`, `GeneralSetupManagement.vue`, `ErpCommunications.vue` and `src/router/index.js` have no diff
against release/2.1.0. Files a store loads that still differ from 2.1.0: the i18n files (keys added only),
`src/navigation/headoffice/index.js` and `src/router/headoffice-routes.js` (head office menu and routes; on a store a
head office route goes to the store home as before); backend: `ZZDataInitializer` (head office branches only),
`GeneralSetupService` (a value check hook, no check bean on a store), `ErpSyncJobRunner` and the job enums (a job type
only a head office creates), `ErpCatalogueSync` and `GeneralSetupValueCheck` (interfaces with no store bean), the
entities `HoStockPoint`, `HoStockPointItem`, `Store.stockPointId` (Hibernate creates their empty tables and column in
every database), `db/2.2.0/update.sql` and the version.

**Head office General Setup.** The general settings a head office reads (backend readers, checked 2026-10-09), and the
card of `HeadOfficeGeneralSetup.vue` that shows them. "Own supply" is a head office without an ERP or with the ERP
catalogue only, and `headoffice.supply.source=HEAD_OFFICE`.

| Setting | Read on a head office | Card (when) |
|---|---|---|
| `ERP_INVOICES_READ_AFTER` | Yes: where the reading of the ERP invoices starts (`JpaHeadOfficeCatalogue`), checked on save | Invoices from the ERP (supply from the ERP) |
| `ERP_INVOICES_LAST_READ` | Yes: written after each run (`HoErpInvoiceService`), read only | Invoices from the ERP (supply from the ERP) |
| `SUPPLY_INVOICE_TAX_STAMP`, `SUPPLY_INVOICE_TAX_STAMP_MILLIMES` | Yes: the stamp line of a supply invoice (`HoSupplyInvoiceService`) | Supply invoices to the stores (own supply) |
| `ALLOW_NEGATIVE_STOCK` | Yes: a BL below the stock (`HoDeliveryService`, only when the head office keeps stock) | Stock (own supply and stock kept) |
| `ERP_SYNC_TRACKING_LEVEL` | Yes: what the ERP communications log keeps (`ErpCommunicationService`) | ERP (with an ERP) |
| `TAX_STAMP_ERP_ITEM_CODE` | Yes: the ERP item the item import never saves (`JpaHeadOfficeCatalogue`, `ErpItemBootstrapService`); empty: none left out | — (not on the page since 2026-10-09; the setting stays, empty) |
| `ERP_SYNC_LAST_ITEM_FAMILY`, `_ITEM_SUBFAMILY`, `_ITEM`, `_ITEM_BARCODE`, `_LOCATION`, `_CUSTOMER`, `_DELETION_LOG` | Yes, with an ERP that owns everything: the checkpoints of the imports a head office runs; never written with the ERP catalogue only (one job, no checkpoint) | ERP, read only (with an ERP, not the ERP catalogue only) |
| `ERP_SYNC_LAST_SALES_PRICE`, `_SALES_DISCOUNT` | No: the price import is refused on a head office | — |
| `DEFAULT_LOCATION` | Yes, with an ERP that owns everything: the ERP reference location (`ErpReferenceLocationService`) | — (set on its own page, ERP > Reference location, which also marks the location) |
| `POS_SHOW_IMAGES` | Only as a side effect: the family and sub-family lists drop their images when false (default true) | — (a till display setting) |
| `LOYALTY_ENABLED` | Only in `GET /config`, which no head office page reads; points adjusted at the head office do not ask it | — |
| `PASSENGER_CUSTOMER` | Written at the first start, never read (no sale, Customers page hidden) | — |
| `ERP_SKIP_CHEQUE_PAYMENTS` (removed in 3.2.0: `payment_method.send_to_erp`) | No: the export of a store's sessions | — |
| `TILL_GRANT_MAX_MINUTES` (3.1.0), `POS_SHOW_STOCK`, `MAX_DAYS_FOR_RETURN`, `ENABLE_SIMPLE_RETURN`, `RETURN_VOUCHER_VALIDITY_DAYS`, `RETURN_VOUCHER_ENABLED` and `EXCHANGE_ENABLED` (3.7.0, never seeded on a head office), `BLOCK_RETURN_FOR_PROMOTION`, `AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE`, `ENABLE_CASH_DISCREPANCY_CHECK`, `CASHIER_CLOSING_TICKET`, `ENABLE_PAYMENT_METHOD_CHANGE`, `PLAFOND_ESPECE`, `PAYMENT_METHOD_*_TITLE_NUMBER_LENGTH`, `ENABLE_TAX_STAMP`, `TAX_STAMP_VALUE_MILLIMES`, `TICKET_SHOW_LOYALTY_*`, `TOMBOLA_ENABLED` | No: the till, its tickets, returns, payments and sessions | — |

A head office whose catalogue and supply come from the ERP shows two cards: Invoices from the ERP (the two invoice
settings) and ERP (tracking level).

### NAV items (item variants, ZEN, 3.1.0, step 11a)
A read-only page, store and head office, for a catalogue of one item per ERP variant (`item.nav_item_no` set,
`docs/variants-zen-analysis-2026-10-14.md`): one line per NAV item number, a line opens on its variants.

- **When it exists**: `GET /config` `navItems` = at least one item has a NAV item number
  (`ItemRepository.existsByNavItemNoIsNotNull`, one seek on `ix_item_nav_item_no`), read on each call, no cache: the
  menu entry appears at the next login or reload after the first catalogue read (head office) or copy down (store).
  EMTOP and Happyness have no NAV item number: no entry, the route sends home (frontend `appConfig/navItems`; store
  route `admin-nav-items` in `NAV_ITEMS_ROUTES`, head office twin `admin-headoffice-nav-items` with `meta.navItems`).
  No configuration key.
- **Permission**: the Items one (`admin-item-management` on a store, `admin-headoffice-items` on a head office); no
  permission of its own, nothing added to the role seeds or the Roles page.
- **API** (core, `NavItemAPI`, `NavItemService`): `GET /nav-item?page&size&search&status` (status `ACTIVE`, the default:
  the active variants only, a NAV item without one has no line; `ALL`: every variant) answers `{content, page, size,
  totalElements, totalPages, withStock, withStockPoints}`; a line: NAV item number, name (the NAV description), family,
  sub-family, catégorie and section (code and name; a store has no catégorie/section rows, the name is null there),
  number of variants, active points de stock (head office), stock. `GET /nav-item/variants?navItemNo&status`: the
  variants by size order (none last), colour, choice, code. The NAV number is a query parameter: it may hold a `/`.
  `GET /nav-item/names?navItemNo=..` (promotions on every variant, step 1b): `{number: name}` of the numbers asked.
- **Grouping**: `ItemRepository.NAV_ITEMS` groups and pages in the database (`group by nav_item_no`, a count query
  apart); the variants are read only when a line opens. Index `ix_item_nav_item_no` (entity `@Index` and
  `db/3.1.0/update.sql`), plain on purpose: a filtered index on `item` would refuse every later write to `item` from a
  session with `QUOTED_IDENTIFIER OFF` (sqlcmd's default) on every customer.
- **Stock**: only where the installation keeps its own, `ApplicationModeService.keepsOwnStock()` = the supply not the
  ERP's and not a head office with `headoffice.stock.enabled=false` (the rule the Items page already uses; frontend
  getter `appConfig/keepsStock`). ZEN's head office: no stock; ZEN's franchise store (`erp.connector=none`): its stock; a
  store whose catalogue is the ERP's (the supply then too): no stock (`KeepsOwnStockTest` on the deploy files).
- **Points de stock** (head office only, `HoNavItemStockPoints`, the core interface `NavItemStockPoints`): per line, the
  active points where a variant has an active row; per variant, a price grid with one column per point that has a row
  of one of the variants (list order): the price with VAT, a clearance price shown after the normal price struck
  through, an inactive row greyed. A store shows each variant's own price; a variant sent at its clearance price
  (`clearance`, `publicPrice`, `ownPrice` of the item, as the till has them) shows its public price struck, the price
  sold and the "Soldé" badge with the till's rule (front `clearanceShown`), through the head office's component
  (`ClearancePrice.vue`).
- **Item form**: a read-only "Variant" block after the basic information (NAV item number, variant code and
  description, size and its order, colour, choice, season, division, catégorie, section), rendered only when the item
  has a NAV item number, with a link to the page searched on that number. Such an item opens read-only; on a head office
  whose catalogue is the ERP's its row gets a View action (no other item gains one).
- Tests: `NavItemQueryTest` (the grouped queries on H2), `NavItemStockPointsQueryTest` (head office, on H2),
  `NavItemServiceTest`, `AppConfigAPITest` (`navItems`), `KeepsOwnStockTest` (network-tests).
- **Step 11d (front only)**: the page is named "ERP items" ("Articles ERP", "أصناف ERP"; the routes, the API and the
  "NAV item no." column keep NAV) and comes before "Items" (renamed from "Item Management"; "Articles", "العناصر") in
  the menu. A click anywhere on a line opens or closes it (the chevron kept). In the variants: the variant column shows
  the variant description only when it differs from the NAV item's (trimmed, any case: ZEN gives the item's description
  when the sizes and colours have none), else the variant code; size, colour and choice read "description (code)", the
  code alone without a description. The Filters card starts collapsed.
- **Item cards, step 3 (head office)**: the head office page has no menu entry any more and its route
  `/headoffice/nav-items` redirects to Item cards (query kept, `search` read as `q`); see "Fiches items". The store page
  (`admin-nav-items`), the API and the item form's Variant block link are unchanged.

### Catégories, sections and clearance (item variants, ZEN, 3.1.0, step 11b)
- **Pages "Catégories" and "Sections"** (read only, store and head office; store routes `admin-item-categories`,
  `admin-item-sections` (`CATEGORY_ROUTES`, `SECTION_ROUTES`), head office twins with `meta.itemCategories` / `meta.itemSections`): the ERP's
  tree catégorie > famille > sous-famille > section (`ItemTreeService`). Catégories: code, name, status, number of
  families (`ItemFamilyRepository.FAMILY_COUNTS_BY_CATEGORY`, active or not); a line opens on its families
  (`GET /item-category/families?code`). Sections: code, name, status and the path catégorie › famille › sous-famille
  (by codes; a level without a row shows its code only). API GET only: `GET /item-category`, `GET /item-section`
  (`ItemCategoryAPI`, `ItemSectionAPI`, not the generic controller: nothing is written here). A few hundred rows at
  most, read whole.
- **When they exist**: `GET /config` `itemCategories` / `itemSections` = the table has a row (an exists query each, read
  on each call, no cache). Empty for EMTOP and Happyness: no entry, the routes send home. The Items permission, as NAV
  items.
- **Famille page**: a "Catégorie" column (code and name) only when `itemCategories` is true. The sous-famille page has
  no section column (a sous-famille has several sections; the Sections page shows the link).
- **Items by point de stock** (head office, the clearance in its price cell): retired in 3.1.1, see Item cards point
  filter (the card's Stock points tab and, with a point chosen, the list's Price column strike the normal price by the
  back end's `clearanceApplies`).
- Tests: `ItemTreeQueryTest` (H2), `ItemTreeServiceTest`, `AppConfigAPITest` (`itemCategories`, `itemSections`).

### Till levels catégorie and section (item variants, ZEN, 3.1.0, step 1: API)
The till's drill-down becomes one list of levels, `[catégorie?] famille sous-famille [section?] → items`, the optional
levels only where `GET /config` gives `itemCategories` / `itemSections` (the front, step 2, reads them). Read only,
store and head office, `PosCatalogueService` and `ItemService`; the selling side is untouched.
- **Tree**: the item's own. Its catégorie is its famille's (`item_family.category_code`); a section is one of its own
  sous-famille (`item_section.sub_family_code`), matched on the item's `section_code` (codes trimmed, blank = none). An
  item with a section code but no sous-famille is reached by no section (as the local ZEN rows TEST-SEC: no tile, as
  before). Each listed item is reached once.
- **Fall-throughs**, what no tile of a level holds, shown under the level above: the familles whose catégorie code is
  empty or names no catégorie; the items without famille and sous-famille that carry a catégorie code; the items of a
  sous-famille whose section code is empty or not one of its sections. An inactive catégorie or section hides what it
  holds, as an inactive sous-famille does.
- **Endpoints** (each `[]` when the installation has not the level, no error even for an unknown id; the codes as query
  parameters, an ERP code may hold a '/'; images stripped by `POS_SHOW_IMAGES` as the other POS calls):

  | Call | Answer |
  |---|---|
  | `GET /item-category/pos` | the active catégories (entities), by display order then code |
  | `GET /item-family/pos?category={code}` | the active familles of that catégorie |
  | `GET /item-family/pos?withoutCategory=true` | the active familles of no catégorie (fall-through) |
  | `GET /item-section/pos?subFamily={id}` | the active sections of a sous-famille, by display order then code; 400 for an unknown sous-famille |
  | `GET /item/pos/by-section/{id}` | the items of a section (own sous-famille, its code), `listedInPos`; 400 for an unknown section |
  | `GET /item/pos/without-section/{subFamilyId}` | the items of a sous-famille in none of its sections (fall-through) |
  | `GET /item/pos/without-family?category={code}` | the items of a catégorie without famille (fall-through) |

  `GET /item-family/pos` without parameter is unchanged (both parameters: 400). Empty tiles: catégories follow
  `POS_HIDE_EMPTY_FAMILIES` (a catégorie leads to an item through an active famille with items, or items without
  famille), sections `POS_HIDE_EMPTY_SUB_FAMILIES`; off, the active lists as they are. Counted with two grouped queries
  beside `findPosGridLevels`, on the same conditions (`ItemRepository.POS_LISTED`): `countPosSectionItems` (sous-famille,
  section code) and `countPosCategoryItems` (catégorie code of the items without famille).
- **Search** (`GET /item/pos/search`): with catégories, `categories` (active, leading to an item); with sections,
  `sections` (active, in an active sous-famille of an active famille, holding an item); at most 10 each, ordered as the
  families. Then every hit of `families`, `subFamilies`, `categories`, `sections` is the entity's own fields plus
  `path`, a list of `{level: category|family|subFamily|section, id, code, name}` from its catégorie down to itself
  (`PosLevelDTO`; the front shows "Homme › Chemise" and opens the level by the ids). Without both levels nothing is
  added and the two tables are not read: EMTOP and Happyness get the answer of before, byte for byte. `content`, `more`
  and `exactId` are unchanged.
- Tests: `PosCatalogueLevelsTest` (lists, settings, search groups, paths, levels off), `PosLevelItemsTest` (items,
  fall-throughs, each item reached once), `PosLevelCountQueryTest` (H2, the two queries against `listedInPos`),
  `PosSearchResponseTest` (the JSON without levels equals the one of before; the hits with their path).

### Variant label (item variants, ZEN, 3.1.0, step 11c, store)
- **Rule**, one place (frontend `src/libs/item-label.js`, `itemLabel(item)`): an item reads `name — variantDescription`
  when its variant description, trimmed, is not empty, differs from the name and the name does not already end with it
  as whole words (`JEANS` + `S` still reads `JEANS — S`); the comparisons ignore case and spaces. Otherwise the name
  exactly as before: EMTOP and Happyness have no variant description. Proof: `tools/item-label-check.mjs` (Node).
- **Where**: the till's item tiles, cart lines (a collapsed line with a variant may take two lines, one otherwise),
  pending and table recall (the cart line keeps `variantDescription`), discount popup, RFID messages, payment recap,
  split bill, return screen; the printed sale, split and reprinted tickets (`ReceiptTemplate.vue`), both return
  vouchers, the admin ticket and return details, the A4 invoice (`InvoiceTemplate.vue`) and the warranty slip. Not the
  head office's ticket and return history (later). X / Z tickets and the journal list no item.
- **Data**: a sale line points to its item and sends it whole, `variantDescription` included (sale, split, pending
  and table tickets, ticket history: `SalesLineVariantJsonTest`). The return endpoints build their own item map
  (`ReturnHeaderAPI.itemData`: id, name, code, variant description; `ReturnLineDataTest`). No copy of the label is
  kept with the sale: a reprint shows the item's current name and variant, as the name alone did before.
- **Ticket printer**: 80 mm only; the name column (about 21 characters) wraps the label like a long name, and a word
  longer than the column breaks (`overflow-wrap: anywhere` in `receiptPrintStyles.js`).

### Fiches items (head office, 3.1.0, in progress)
One read-only head office page that unites Items, ERP items and Items by point de stock: a list, and an item card in a
popup. New code beside the three pages: their APIs (`/item`, `/nav-item`, `/admin/headoffice/stock-points/items`) do not
change, and nothing of it is in a store WAR (headoffice project only, no core class touched). Since step 3 (below) the
ERP items page and, when the catalogue is the ERP's, the Items page are hidden from the head office menu and their
routes send to Item cards. Items by point de stock: retired in 3.1.1 (its route sends here, its API is gone), see Item
cards point filter.

- **Step 1, the list (back end)**: `GET /admin/headoffice/item-catalogue?page&size&search&status` (`HoItemCatalogueAPI`,
  `HoItemCatalogueService`, `HoItemCatalogueRepository`), on every head office (ERP catalogue or manual, with or
  without variants or points de stock): no configuration key, no `@Conditional` bean. JWT like the other admin APIs;
  the page will have the Items permission (`admin-headoffice-items`). Answer `{content, page, size, totalElements,
  totalPages, withStock, withStockPoints}`; `withStock` = `ApplicationModeService.keepsOwnStock()`, `withStockPoints` =
  a point de stock exists (`ho_stock_point` has a row; the ERP items page's own flag is true on every head office).
- **A line**: one per NAV item number when the item has one, else one per item (packs, TAX_STAMP, items made by hand).
  Key `navItemNo` or `itemId` (never both); `code` (the NAV number or the item code), name, family, sub-family,
  catégorie and section (code and name), `variants` (1 for a single item), `stockPoints` (active points where an item
  of the line has an active row, 0 without points), `active` (a NAV line is active when one variant is), `stockQuantity`
  (the sum, only with `withStock`), `single` (no NAV number: the page offers the item's actions on the line). Order:
  code, then the smallest item id. At most 200 lines per page.
- **Status**: `ACTIVE` (the default) counts the active variants only, so a NAV item whose variants are all inactive
  and an inactive item have no line; `ALL` counts every variant and shows such lines inactive.
- **Search** (trimmed, any case, contains): NAV number, item code, name, the legacy `item.barcode` and
  `item_barcode.barcode`. A search keeps whole lines: a NAV item shows when one of its variants (of the status)
  matches, and every variant of the status is counted, not only the matching one.
- **SQL** (native, standard: it runs on H2 in `ItemCatalogueQueryTest`): `GROUP BY nav_item_no, CASE WHEN nav_item_no
  IS NULL THEN id END`, so an item code equal to another item's NAV number stays its own line; the count is a
  `COUNT(*)` over the grouped query. The search parameter is cast to `VARCHAR(255)` (the driver sends text as
  nvarchar). Every selected column has its own alias (`HoItemCatalogueRepository.LINE_COLUMNS`, `line_count` for the
  counts), read by the repository's column constants: SQL Server names an aggregate without an alias "" and Hibernate
  refuses two empty names ("duplicated sql alias []"), while H2 names them itself; `ItemCatalogueQueryTest` checks the
  result column labels. The barcode part is only in the query of a search, and the matching items are a `UNION` (text match, then
  barcodes) joined as a derived table: written as `OR id IN (barcodes)` SQL Server probed `item_barcode` once per variant row
  (ZEN's test head office: 294,025 probes, 2.5 s for a page and as much for its count).
- **SQL, 3.12.0 (ZEN's 172,641 items)**: a page is read in two steps (`ItemCatalogueQuery.lines`): which lines, in the order asked, with
  nothing but their key and what the sort needs; then the columns of these 20 lines (`columns`). The items are read once: each
  is marked (`hit`) when it matches the search and the filters, a line is kept when one of its items is (`marked`). The texts go
  through `SearchPrefilter` first, where the item's four texts and the barcodes are varchar columns of a checked collation
  (`SearchPrefilterColumns`; else the LIKE alone) (`backend.md`, "Speed with a large catalogue"). With a search the number of lines comes with the
  page (`COUNT(*) OVER ()`), without one it is counted apart, which is faster. The family sort compares the places of the names
  (`DENSE_RANK`), not the names. The index `ix_item_lines` holds what a page reads (`db/3.12.0/update.sql`). Before / after, this PC:
  list 1.15 s / 0.35 s, "robe" 0.93 / 0.60, a search with a filter up to 2.8 / 0.7, by family 1.3 to 2.3 / 0.54; on one processor
  2.2 / 0.96 and 4.6 / 1.7. Happyness (40,839 items): list 0.34 / 0.27, search 1.3 / 0.3.
- **Points de stock**: by NAV number through `HoStockPointItemRepository.countActivePointsOfNavItems` (the ERP items
  page's query, unchanged), by item id for the single items (`HoItemCatalogueRepository.ITEM_POINT_COUNTS`).
- **The page follows the customer's data** (2026-10-18, after the tests on ZEN and Happyness), no configuration:
  `GET /admin/headoffice/item-catalogue/filters` (read once when the page opens) answers the flags `hasVariants` (a NAV
  number has 2 items or more), `hasFamilies`, `hasDivision`, `hasCategory`, `hasSection` (one existence check each: ZEN
  has divisions but no catégorie or section), `stockPointCount`, `hasBarcodes`, and the filter choices (families and
  sub-families that have an item, the division codes of the items, catégories and sections with their names, the points
  de stock in list order). The list's Variants, Family / Sub-family, Category / Section (with a catégorie or a section)
  and Points de stock (more than one) columns, and the Division, Catégorie and Section filters each with its own flag,
  show only when the data has them; the search placeholder names the NAV number and the barcode only where they exist.
  The list has no Actions column: a click on a line, or Enter on the focused line, opens the card; Configure pack and
  Adjust stock are in the card (its header for a single item, each variant's menu for a NAV item), as on the Items page.
- **Classification column** (2026-10-23, every items page, `docs/frontend.md`): the Family / Sub-family and Category /
  Section columns are one "Classification" column, catégorie › famille › sous-famille › section (still sorted by
  family); the filters in that order, the catégorie and section ones only when `GET /config` has the level (as the menus'
  Catégories and Sections pages) and the page has choices. The filter choices give `parentCode` for the narrowing: a
  family's `item_family.category_code`, a section's `item_section.sub_family_code` (null otherwise, and on a customer
  without the levels); a sub-family keeps its `parentId`. `ItemCatalogueFiltersQueryTest.filters`.
- **List filters and sort** (`HoItemCatalogueQuery`, native SQL built with only the filters set; the two fixed list
  queries of `HoItemCatalogueRepository` are gone. 3.1.1: the query, its flags and choices and the line DTOs are core's,
  `core.repository.ItemCatalogueQuery`, `core.service.ItemCatalogueService`, `core.dto.ItemCatalogueLineDTO` /
  `ItemCatalogueFiltersDTO`, shared with the store's Articles page (`GET /item-catalogue`, `admin-pages.md`); the head
  office keeps in `HoItemCatalogueQuery` its point de stock filter, written as an item condition of the criteria
  (`stockPoint`), the count and the choices of its points de stock; with a search each line also gives
  `matchedItemIds`): `familyId`, `subFamilyId`, `divisionCode`, `categoryCode`,
  `sectionCode`, `stockPointId` (an active row there), `variants=ALL|YES|NO` (2 variants or more of the status),
  `priceMin` / `priceMax` (the item's own price with VAT, `unit_price × (1 + defaultvat / 100)`), `sort=code|name|family|variants|price`
  (2026-10-22: variants = the line's `variant_count`, price = its `price_min`, lines without a price last both ways; each
  then by code ascending; no sort on the point de stock count, which is read after the page, not in the SQL),
  `dir=asc|desc`. The filters on the items keep whole lines (a NAV item shows when one variant of the status matches and
  counts every variant of the status): two derived tables joined, kn (NAV numbers) and ki (items without one); written
  in the outer WHERE beside "kn.nav IS NOT NULL OR", a point de stock filter took 2.3 s instead of 0.2 s on Happyness.
  A line gains `priceMin` / `priceMax` (with VAT, the variants of the status). The page sends status All by default
  (the API's default stays Active).
- **Point de stock filter, 3.1.1** (step 1 of retiring Items by point de stock): the page shows it from one point (All
  by default, not chosen: the list as before; the column still from two). With `stockPointId`, `stockPointStatus`
  `ACTIVE` (default; absent, blank or unknown too) | `INACTIVE` (`r.active = 0`) | `ALL` (any row) picks the row at that
  point (page: "Statut au point", address `pointStatus`), and `priceMin` / `priceMax` filter the row's selling price
  with the item's VAT (the clearance price when it applies, `StockPointPrice`, else `r.unit_price`) instead of the
  item's own price; all in the one subquery of the point (`HoItemCatalogueQuery.stockPoint`, head office only: core's
  query, the card and the store's Articles page unchanged). The item Status filter applies as before. Measured on ZEN's
  test head office (1 point): selling price ≤ 50 TND with VAT 13,892 items, own price 12,152. Test
  `StockPointFilterQueryTest`.
- **Point de stock values, 3.1.1 step 2.** List, a point chosen: each line's `priceMin` / `priceMax` are the selling
  prices with VAT of its rows there (the variants of the item status with a row of the row status, the step 1 rule;
  a NAV line their range), `pointPrice` true, and the price sort follows them; added after the page,
  `clearanceVariants` (rows selling at their clearance price) and, with one, `normalPriceMin` / `normalPriceMax` (the
  page strikes the normal range before the selling one when it differs, and shows "N soldés", as the card's band).
  Core's `ItemCatalogueQuery.Criteria` gained `linePrice` / `linePriceJoin` (null: the SQL is unchanged, asserted by
  `StockPointFilterQueryTest.lineSqlUnchanged`), set by `HoItemCatalogueQuery.stockPoint` (`LEFT JOIN
  ho_stock_point_item pr`, one row per item and point). Card, Stock points tab: each `PointPrice` also carries the row's
  `name`, `description`, `familyCode` / `familyName`, `subFamilyCode` / `subFamilyName` and `differences` (the fields
  that differ from the item's: trimmed, null and blank the same, else exact; `differs` when one does); under the price,
  "À ce point" with the row's name and family › sub-family that differ, the description in the tooltip, nothing when
  identical (ZEN and ParaFendri today). Tests `StockPointFilterQueryTest`, `HoNavItemStockPointsTest`,
  `NavItemStockPointsQueryTest`.
- **Discounts per item, 3.12.0** (`ItemDiscountReads`; `pricing.md`, "A discount per item"). List: each line's `discount`, left out
  when there is none: `{"percentageMin":10,"percentageMax":10,"items":2,"startDate":"2026-12-23","endDate":"2026-12-31",
  "sameDates":true,"planned":{"percentage":33.38898164,"startDate":"2027-01-01","endDate":"2027-02-01"}}` (in force today, over the
  variants of the status: one without any counts as 0; `items` the variants that have one; the dates only when they are the same
  for all, no `endDate`: permanent; `planned` the first one to come). Filter `discount=WITH|PLANNED|WITHOUT` (in force / one starts
  later / neither, for no variant of the line). Card: `header.discounts` (the ERP number's own) and `variants[].discounts`:
  `{"fromItemNumber":true,"current":{"percentage":10,"startDate":"…","endDate":"…","fileName":"remises.xlsx","by":"zen",
  "at":"2026-12-23T09:40:49"},"planned":[…],"plannedFromItemNumber":true}`. `plannedFromItemNumber`: true when the planned ones
  listed for the variant are its ERP number's; false when they are its own (even alike the number's: one file with both gives two
  rows) or when the list is empty. A variant with a row of its own, in force or planned, lists its own planned ones only; the
  number's are in `header.discounts`. Table empty: nothing is read and the list's statement is the same. Measured on
  `zen_own_headoffice` (172,641 items, 23,433 lines): a page 1.0 to 1.2 s without any discount as with 20,000 (the discounts add 5 to
  20 ms); WITH 1.4 s, PLANNED 0.5 s, WITHOUT 2.3 s, their counts 0.2 to 1.4 s.
- **Natural code sort**: the codes of digits only first, by their number (`000002` before `0000016`), then the others
  as text, then the smallest item id; written `code COLLATE Latin1_General_BIN NOT LIKE '%[^0-9]%'` (every SQL Server
  version; 2 to 3 times cheaper than a REPLACE chain under the database's collation: 0.4 to 1.0 s of CPU against 1.5 to
  2.7 s for Happyness's 40,839 lines). The H2 tests run a portable form (REPLACE of the ten digits). Name and Family
  sorts then sort by code; lines without a family last.
- **Measured** (2026-10-18, dev SQL Server 2019 starved of memory, page life expectancy 72 s; page / count, warm):
  Happyness `zs_test_happy_ho_new` (40,839 lines, no NAV number, families, 2 points): no filter 0.32-0.44 s / 0.05 s for
  every sort; family 0.29 s / 0.08 s; price range 0.57-0.60 s / 0.13-0.16 s; point de stock 0.14-0.20 s / 0.05-0.11 s;
  search 0.9-1.8 s / 0.8-1.3 s. ZEN `zen_headoffice` (2,385 lines): at most 0.41 s for a page and its count.
- **Step 2, the item card (back end)**: `GET /admin/headoffice/item-catalogue/card?navItemNo=…|itemId=…[&search=…]`
  (`HoItemCatalogueAPI.card`, `HoItemCatalogueService.card`, `ItemCatalogueCardDTO`), one answer for the popup. Exactly
  one key (a blank `navItemNo` counts as absent), else 400 `{"error"}`; 404 `{"error":"Not found"}` when nothing is
  found. `itemId` of an item that has a NAV number answers its NAV item's card (a card is always a line of the list).
  - `header`: `navItemNo` or `itemId`, `code`, `name`, `active`, `single`, family, sub-family, catégorie and section
    (code and name) with the list's rules (the smallest value; active when one variant is), `variantsCount` (every
    variant), `withStock`, `withStockPoints`.
  - `variants`: every variant, active or not, in the ERP items page's order (`ItemRepository.findNavItemVariants`:
    size order, none last, colour, choice, code): `itemId`, `itemCode`, variant code and description, size, colour and
    choice (code and description), `seasonCode`, `divisionCode`, `active`, `type`, `isPackage` (type `PACKAGE`, as the
    pack configuration reads it), `defaultVAT`, `unitPrice` (before VAT), `stockQuantity` (only with `withStock`),
    `barcodes` `[{barcode, isPrimary, description}]` (the active ones, by value, one IN query for all the variants),
    `highlighted`, `prices` (point id → the ERP items page's `PointPrice`: `unitPrice`, `active`, `clearance`,
    `clearancePrice`, `clearanceApplies`, `sellingPrice`).
  - `stockPoints` `[{id, code, name}]`: the points with a row of one of the variants, in list order
    (`HoNavItemStockPoints.prices` / `points`, unchanged); with no point de stock, no point and no price.
  - `details`: the item form's read-only fields (`description`, `unitOfMeasure`, `category`, `brand`, `itemDiscGroup`,
    `maximumAuthorizedDiscount`, `costPrice`, `minStockLevel`, `lastDirectCost` (step 3, only with `withStock`),
    `showInPos`, `imageUrl`, `origin`) of the highlighted variant, else the first one, with its `itemId`.
  - Highlight: the first variant (in the order) whose item code, legacy barcode or an active barcode equals the search
    (trimmed, any case); a "contains" match, the NAV number or an inactive barcode highlights nothing.
  - Measured on `zen_headoffice`, NAV item 42ZTAPOH04 (90 variants, 1 point): the card's queries (variants by
    `ix_item_nav_item_no`, families, barcodes and rows by item id, points) 64 ms cold, 0 to 12 ms warm, about 1,500
    logical reads.
- Tests: `ItemCatalogueQueryTest` (headoffice, H2 with Spring's naming strategies: grouping, status, paging and count,
  barcode exact and contains, legacy barcode, an item code equal to a NAV number, point counts by item);
  `ItemCatalogueCardTest` (the card through the real repositories on H2: header, variants in order, barcodes per
  variant, points and rows with an inactive row and a clearance, highlight exact and contains, single item, the API's
  400 and 404, no point de stock).
- **Step 3, the old pages hidden** (2026-10-18, both repos; inventory of what the old pages did first). Item cards replaces
  the head office pages **ERP items** (always) and **Items** when the catalogue comes from the ERP; Items by point de
  stock stayed (retired in 3.1.1, see Item cards point filter). The routes are kept one release, as redirects, and the store pages, routes, shared components, i18n keys
  and APIs do not change.
  - **Routes** (`router/headoffice-routes.js`): `admin-headoffice-nav-items` is a route-level `redirect` to
    `admin-headoffice-item-cards` (before the guards, so also without `navItems`); `admin-headoffice-items` carries
    `meta.ownCatalogue` and a `beforeEnter` (`byCatalogueOwner`) that sends to Item cards when
    `appConfig/catalogueFromErp` (read from `/config` in `main.js` before the router starts); otherwise the Items page
    opens as before. Both keep the query and read `search` as `q` when `q` is absent (`router/item-cards-query.js`). The
    twin rule is unchanged: `/admin/item-management?…` and `/admin/nav-items?q=…` typed on a head office reach their
    head office route, then Item cards. Not `meta.headOfficeHidden` (it sends home).
  - **Menu** (`navigation/headoffice/index.js`): no ERP items entry; the Items entry only when the catalogue is not the
    ERP's (`shownByCatalogueOwner` in `linkShown()`, the menu, the search bar and the Roles page); the home quick link
    "Items" is now Item cards. `withPermission` and `headOfficeQuickLinks` skip a link whose route (or menu link) is gone
    with a `console.warn`, never an error (`navigation/headoffice/menu-links.js`, checked by
    `tools/headoffice-menu-check.mjs`). A permission is named after the first link the head office shows: the Items
    permission is "Item cards" where the catalogue is the ERP's, "Items" otherwise. `read:admin-headoffice-items` stays
    the permission of all these pages (`ZZDataInitializer`, roles unchanged).
  - **Card Details** (`ItemCatalogueCard.vue`; `ItemCatalogueCardDTO`, headoffice only): Brand, Minimum stock
    (`details.minStockLevel`), the image as a thumbnail (`GET /item-image/item/{id}`, public, as the item form) instead of
    "Image: yes/no"; where the head office keeps its stock (`withStock`): Stock of the details' variant with the Items
    page's "Low stock" badge (stock, none counting 0, `<=` the minimum) and Last direct cost (`details.lastDirectCost`,
    null without stock). Each `variants[]` gains `minStockLevel`; the Variants tab's stock cell shows the same badge.
  - **Status Inactive** on the list: `status=INACTIVE` = the lines without an active variant (every variant counted;
    `HAVING` on the line's active flag, `HoItemCatalogueQuery.Criteria.inactiveOnly`); the page offers All (default),
    Active, Inactive, kept in the address.
  - **Price filter**: with VAT on Item cards (`unit_price × (1 + VAT)`); the old Items page filtered `unit_price` before
    VAT.
  - What a head office without an ERP catalogue keeps on Items (Item cards cannot write it): add, edit, delete an item;
    barcodes; kits; the image; prices, VAT, max discount, discount group, shown in POS. Moving them to the card is a
    later step.
  - Tests: `ItemCatalogueFiltersQueryTest.inactiveStatus`, `ItemCatalogueCardTest` (minimum stock, last direct cost);
    front `tools/headoffice-menu-check.mjs`.
- **Stock per store** (2026-10-22, both repos): the card answers `storeStocks` `[{storeCode, storeName, itemCode,
  variantDescription, quantity, storeTime}]`, what each store last sent (`ho_store_stock`, "Stock of the stores", task
  7A.5) for the card's item codes, and `header.withStoreStocks` (a row exists). One query
  (`HoStoreStockRepository.findAtActiveStores`: `ho_store_stock` joined to `ho_store` on `store_id`, the active stores
  only (null counts as active, as the network stock page's default), by store code then item code); the store's own
  items with the same code are kept, as on that page; `variantDescription` from the card's variants, null for a single
  item; `storeTime` as text. A head office where no store sends its stock (an ERP head office, stores without
  `ownership.supply=HEAD_OFFICE`) has no row: the card's tab "Stock per store" is absent (it follows the data, like
  Variants, Barcodes and Stock points). The card endpoint and the network stock page are unchanged. Tests:
  `ItemCatalogueCardTest.storeStocks` (2 variants × 2 active stores = 4 rows in order, an inactive store and another
  code left out), `noStoreStocks`.

### Head office with the catalogue only from the ERP: the pages (frontend, ERP catalogue step 4)
Frontend commit fb3aadd. Mode question `erpOwnsOnlyCatalogue` (`src/navigation/mode-questions.js`, getter
`appConfig/erpOwnsOnlyCatalogue`): `nodeType` `HEAD_OFFICE`, `ownership.CATALOGUE` `ERP`, `CUSTOMERS` and `SUPPLY` not `ERP`,
read from `GET /config` as it is (no new field). Always false on a store and when `/config` fails. `hasErp` is true there
(an owner is the ERP), so the existing ERP rules apply, with these exceptions:

| Part | On this head office |
|---|---|
| Pages of a head office without an ERP (menu `WITHOUT_ERP`, routes `meta.withoutErp`): price lists, BLs, supply prices, supply invoices, store balances, network stock, and vendors, purchases, stock pages | Shown and reachable; the stock and purchase pages still follow `headOfficeStock` (hidden when `false`) |
| Data import | Hidden (menu `HIDDEN_WHEN_CATALOGUE_ONLY`; the router's twin rule redirects it, `hasErp`) |
| ERP group | ERP jobs (with statistics) and ERP communications log shown (`hasErp`) |
| ERP reference location | Hidden from the menu, route redirected home (new route meta `erpOwnsAll`) |
| Stores page (`StoresManagement.vue` `withoutErp()`) | Price list, rights and supply settings shown |
| Items, families, sub-families, barcodes | Read-only, pack configuration shown (`catalogueFromErp`, unchanged) |

Every other installation keeps its menu, routes and guards. `tools/mode-truth-table.mjs`: the 40 existing rows answer as
before on every profile, 3 rows added (`HM-dataImport`, `HM-refLocation`, `R-erpOwnsAll`), and the new profile of
`tools/mode-fixtures.json` (`newModes.headoffice-erp-catalogue`) is checked against its intended answers. Lint of the
changed files in production mode, a build without the eslint cache and the truth table: clean. Not seen in the browser (L2).

### Head office with the catalogue only from the ERP: the refusals (ERP catalogue, step 2)
A head office with `ownership.catalogue=ERP` and its customers and supply not the ERP's (`isErpCatalogueOnly`, see
`docs/deployment-modes.md`) reads its catalogue from the ERP: families, sub-families, items and barcodes are read-only there.
- **Refusal filter** `HeadOfficeErpCatalogueFilter` (`@ConditionalOnInstallation(HEAD_OFFICE_ERP_CATALOGUE_ONLY)`: the bean exists only there, never
  on a store, a head office without an ERP or one whose ERP owns all three; in no file of `configs/` or `configs/`). A servlet
  filter after the security chain, like `HeadOfficeWithoutStockFilter`: 403 `{"error":"The catalogue of this head office comes
  from the ERP: families, sub-families, items and barcodes are read-only here."}` on `PUT`, `PATCH`, `DELETE` under
  `/item-family/` and `/item-sub-family/` (and any write but `POST` on the two paths themselves), and every `POST`, `PUT`,
  `PATCH`, `DELETE` on `/item-barcode` and below. A `GET` always passes. No controller changes.
- **Already refused by the controllers** (`isCatalogueFromErp`, their own 403 message, unchanged): `POST /item`, `PUT` and
  `DELETE /item/{id}`, `POST /item/quick-product`, `POST /item-family`, `POST /item-sub-family`, `POST /admin/import/preview`
  and `/execute`.
- **Open on purpose**: the packs (`PUT /item/{id}/package-flag`, `/item-composition`), the item images (`/item-image`), the
  price lists, the supply prices. The own price endpoints answer 404 on any head office (no store catalogue guard).
- The ERP import writes through the repositories and never reaches the filter.
- Tests: `HeadOfficeErpCatalogueFilterTest` (refused and passed paths, the message, where the bean exists).

### BLs (task 7A.2, head office)
A BL (delivery note) sends goods from the head office stock to one store (design 3.5, decision D12). Head office without an ERP only (`HoDeliveryService`, `HoDeliveryAPI`, `@ConditionalOnInstallation(HEAD_OFFICE_WITHOUT_ERP)`); elsewhere the API answers 404 and the domain `SUPPLY` is not served. No price on a BL: step 7B invoices the received BLs.

| Table (entity) | Content |
|---|---|
| `ho_delivery` (`HoDelivery`) | `delivery_number` (`BL-000001`, null while `DRAFT`; index `ix_ho_delivery_number`, no unique constraint because SQL Server allows one null only in a unique column: the sequence makes the numbers unique), `store_id` (`ho_store.id`), `status` (`DRAFT`, `SENT`, `RECEIVED`, `INVOICED`; index with the store), `document_date`, `sent_at`, `sent_by`, `received_at` (store clock), `received_by` (store login), `confirmation_received_at` (head office clock), `note` (500), `store_note` (500) |
| `ho_delivery_line` (`HoDeliveryLine`) | `delivery_id`, `line_no` (unique with the BL), `item_id` (head office item), `item_code`, `item_name` (as when the line was written), `quantity_sent`, `quantity_received` (null until received) |
| `ho_number_sequence` (`HoNumberSequence`) | `code` (unique; `BL`), `last_value`: incremented inside the validation's transaction (the row stays locked until the commit; a rollback gives the number back). The row is created at the start (`HoDeliveryService.initialise`) |

**Status rules**

| Status | Set by | Allowed |
|---|---|---|
| `DRAFT` | `POST` | Edit (`PUT`: store, date, note, lines replaced), delete, validate. No number, no stock moved, not visible to any store |
| `SENT` | `POST /{id}/validate` | Nothing at the head office; the store receives it (task 7A.3). Cancelling a sent BL is not in 7A (plan, section 5): the store confirms 0 and the head office corrects its stock |
| `RECEIVED` | the store's confirmation (task 7A.4) | — |
| `INVOICED` | step 7B | never set in 7A |

**Validation**, all or nothing in one transaction: the BL row is locked (`findForUpdate`, SQL Server `UPDLOCK`: a second validation waits and then gets 409); the store is checked again; each line's item must still be deliverable; unless `ALLOW_NEGATIVE_STOCK=true` (general setup of the head office) the stock of every line must be sufficient, otherwise 409 listing each short item (`Stock not sufficient at the head office: B001: 20 in stock, 50 on the BL; B003: 0 in stock, 1 on the BL.`) and nothing changes. Then: the number, `SENT`, `sent_at` and `sent_by`; each line leaves the stock with `StockService.decrementForDelivery` (atomic; a stock taken meanwhile by another validation is caught there and everything rolls back) and one `DELIVERY_OUT` movement (`reference_type` `BL`, `reference_id` the BL, the number as note); the BL is recorded for its store only: `CopiesDownFeed.recordChange(SUPPLY, "BL:<number>", StoreTargets.of(store))`. No item is saved: no CATALOGUE change (`HoDeliveryServiceTest.noCatalogueChange`).

**Lines**: an item by `itemId` or `itemCode`, active, of type `PRODUCT` or `PACKAGE` (a pack leaves as one item, as at the till), never `TAX_STAMP`, once per BL; quantity a whole number above 0. A BL holds head office items only: a store's own items never exist at the head office.

**Store of a BL**: known and active (400); when the store reported `ownership.supply` (heartbeat, `ho_store.owner_supply`) and it is not `HEAD_OFFICE`: 409 `The store C does not receive goods from the head office (ownership.supply=LOCAL in its settings).` A store that has not reported yet is accepted.

**Copy down** (`DeliveryCopyDTO`, record `BL:<number>`, domain `SUPPLY`): `number`, `documentDate` (`yyyy-MM-dd`), `sentAt` (`yyyy-MM-ddTHH:mm:ss`, head office clock), `status`, `note`, `lines` `[{lineNo, itemCode, itemName, quantitySent}]`; never a database id. `load` answers only the numbered BLs of the pulling store (any other code is removed), so a BL for C is never seen by B. Startup backfill: every numbered BL for its store.

**API** `/admin/headoffice/deliveries` (JWT; errors `{"error"}`):

| Request | Answer |
|---|---|
| `GET /?storeId=&status=&search=&dateFrom=&dateTo=&difference=&page=&size=` | `{content, totalElements, totalPages, number, size}`, newest first. `status` one status or `all`; `search` on the number and the note; dates `yyyy-MM-dd` on the document date; `difference=true`: BLs with a line received in another quantity; size 20 by default, at most 200. Row: `{id, number, storeId, storeCode, storeName, status, documentDate, sentAt, sentBy, receivedAt, receivedBy, confirmationReceivedAt, note, storeNote, lineCount, quantitySent, quantityReceived, difference, lines: null}`. 400 for a status, date or page that cannot be read |
| `GET /{id}` | The same with `lines` `[{lineNo, itemId, itemCode, itemName, quantitySent, quantityReceived, difference, headOfficeStock}]` (`difference` = received − sent); 404 |
| `POST /` `{storeId, documentDate, note, lines: [{itemCode or itemId, quantity}]}` | 201 the draft. 400 with the line: `Choose the store of the BL.`, `Unknown store id 9.`, `The store C is inactive.`, `A BL needs at least one line.`, `Line 2: unknown item B999.`, `Line 1: the item OFF is inactive.`, `Line 1: the item S1 is a service: it has no stock.`, `Line 1: the tax stamp cannot be delivered.`, `Line 1: the quantity must be a whole number above 0.`, `Line 3: the item B001 is already on line 1.`; 409 for a store whose goods do not come from the head office |
| `PUT /{id}` | 200 the draft replaced; 409 `Only a draft BL can be changed: BL-000001 is SENT.`; 404 |
| `DELETE /{id}` | 204; 409 when not a draft; 404 |
| `POST /{id}/validate` | 200 the BL `SENT`; 409 not a draft, store, stock; 400 an item no longer deliverable; 404. Since 3.1.0 (test log I-35) the answer has `missingSupplyPrices`: the codes of the items without a supply price for the store (`HoSupplyInvoiceService.missingSupplyPrices`, the same `pricesFor` as the invoice). A warning only: the BL is sent, one WARN line, and the Deliveries page shows a toast that does not block (the first 10 codes). A BL carries no price; the store's cost comes with the supply invoice, which refuses an item without a price (`create`, 409; the preview lists them in `missingPrices`) |

Page permission `read:admin-headoffice-deliveries` (33 head office permissions).

### BLs at the store (tasks 7A.3, 7A.4)
A store whose goods come from the head office receives its BLs by the copies down, confirms what it counted, and its stock goes up at once; the confirmation travels up as a document (design 2.4, 3.5).

**When it is active**: `@ConditionalOnInstallation(SUPPLY_FROM_HEAD_OFFICE)` (`NodeOwnership.isSupplyFromHeadOffice`): `headoffice.url` set, an **explicit** `ownership.supply=HEAD_OFFICE`, `application.standalone=true`. Startup refusals of an explicit `ownership.supply=HEAD_OFFICE`: without the URL (`SUPPLY` is now in `COPIES_DOWN_DOMAINS`), with `application.standalone=false`, and without `ownership.catalogue=HEAD_OFFICE` (`Invalid combination: ownership.supply=HEAD_OFFICE without ownership.catalogue=HEAD_OFFICE. A BL names head office items by their code ...`). Beans: `DeliveryReceptionService`, `SupplyDownHandler`, `SupplyPushService`, `SupplyPushJob`, `DeliveryReceptionAPI`.
- Until step 9 a franchise customer derived `SUPPLY=HEAD_OFFICE` for its legacy reception and never got these beans; the franchise profiles were removed at task 9.4a.
- Every other store (no setting, ERP, `ownership.supply=LOCAL`): none of the beans; `/admin/deliveries` answers 404; `/config` `supplyFromHeadOffice` false; no `SUPPLY_PUSH` job.

**Tables** (store, prefix `hol_`, `ddl-auto`):

| Table (entity) | Content |
|---|---|
| `hol_delivery` (`ReceivedDelivery`) | `delivery_number` (unique), `document_date`, `sent_at`, `note` (the head office note), `status` (`TO_RECEIVE`, `RECEIVED`), `received_at` (store clock), `received_by` (login), `store_note`, and the confirmation up: `push_status` (null until confirmed, then `PENDING`, `SENT`, `ERROR`), `attempts`, `last_error` (1000), `last_push_date`; index `ix_hol_delivery_push` |
| `hol_delivery_line` (`ReceivedDeliveryLine`) | `delivery_id`, `line_no` (unique with the BL), `item_code`, `item_name`, `item_id` (this store's item; null while it is not here), `quantity_sent`, `quantity_received` (null until confirmed), `stock_applied` (null until confirmed; false while the item is missing) |

**Received** (`SupplyDownHandler`, domain `SUPPLY`, after the catalogue in the same cycle): a new BL number is saved `TO_RECEIVE`, each line resolved to this store's item with that code **and origin `HEAD_OFFICE`** (a store's own item with the same code is never used); tracked in `hol_down_record` (`APPLIED`; information `items not in this store yet: B009`). A number already here is never changed (a BL does not change once sent; a received one belongs to the store's count). A removed code only drops its tracking row: a BL is a document, never deleted.

**Reception** (`DeliveryReceptionService.receive`, one transaction, the row locked): the store confirms the quantity of each line; a line absent from the body, or without a quantity, is received as sent; a quantity above the quantity sent is accepted (the store counted it; the frontend asks to confirm). Each line whose item is here and whose quantity is above 0 goes into the stock (`StockService.incrementForDelivery`) with one `DELIVERY_IN` movement (`reference_type` `BL`, `reference_id` the `hol_delivery` row, the number as note), `stock_applied` true; a line of 0 needs nothing. A line whose item is missing keeps its quantity and waits (`stock_applied` false). The BL becomes `RECEIVED`, `push_status` `PENDING`. Nothing calls the head office: it works offline. A second confirmation: 409 `This BL has already been received: BL-000001.`, nothing changes.

**Waiting lines** (`SupplyDownHandler.retry`, every cycle, also when the head office is unreachable): the lines of the BLs to receive get their item when it has arrived; the confirmed lines that wait get their stock once their item is here (each BL in its own transaction, locked). A BL whose stock still waits counts as waiting: the `COPIES_DOWN` run is `WARNING` with `BL:BL-000001: stock in waits: not in this store: item B009`.

**Confirmation up** (`SupplyPushService`, job `SUPPLY_PUSH`, order 5, first run 35 s, then `headoffice.supply-push.interval-seconds`, 60, editable on the link page): `POST /ho/supply/confirmations` with `[{number, receivedAt, receivedBy, note, lines: [{lineNo, itemCode, quantityReceived}]}]` (`DeliveryConfirmationDTO`), batches of 20, at most 2 per cycle (the first retries the rejected ones). It does not wait for the waiting lines: the quantities are facts of the count. Accepted: `SENT`, never sent again. Rejected: `ERROR` with the reason, retried. Not delivered (unreachable, 401, 402, unreadable answer): nothing changes, the cycle stops, one exchange log row per failure episode (`LinkExchangeLog.recordFailure`). One exchange row per batch.

**Head office receiver** (`HeadOfficeSupplyAPI`, `/ho/**` chain, head office without an ERP; `HoDeliveryService.receiveConfirmations`, one transaction per BL, the row locked, one result per BL in batch order `{documentNumber, accepted, message}`):

| Case | Answer |
|---|---|
| A `SENT` BL of this store, every line once, item codes matching, quantities 0 or more | Accepted: `RECEIVED`, `quantity_received` per line, `received_at`, `received_by`, `store_note`, `confirmation_received_at` (head office clock). The head office stock is not changed (the goods left at the validation): a difference is shown, not booked |
| The same BL again with the same quantities (an answer lost) | Accepted, nothing changes |
| Already received with other quantities | Rejected `already received with other quantities` |
| Unknown number, another store's BL, a draft | Rejected `unknown BL BL-000001 for this store` |
| No number; a line not on the BL or with another item code; a quantity missing or below 0; a line twice; a line missing | Rejected (`number is required`, `line 3 does not match the BL`, `line 1: quantityReceived must be 0 or more`, `line 1 is given twice`, `every line of the BL is required`) |

Log (head office): one INFO line per batch, one WARN line per rejected confirmation.

**API** `/admin/deliveries` (store, JWT; 404 elsewhere; errors `{"error"}`):

| Request | Answer |
|---|---|
| `GET /?status=&page=&size=` | `{content, totalElements, totalPages, number, size}`, newest first; `status` `TO_RECEIVE`, `RECEIVED` or `all` (400 otherwise). Row: `{id, number, documentDate, sentAt, note, status, receivedAt, receivedBy, storeNote, pushStatus, lastError, lineCount, quantitySent, quantityReceived, difference, missingItems, stockWaiting, lines: null}` |
| `GET /{id}` | The same with `lines` `[{lineNo, itemCode, itemName, itemHere, quantitySent, quantityReceived, difference, stockApplied, storeStock}]`; 404 |
| `POST /{id}/receive` `{note, lines: [{lineNo, quantityReceived}]}` | 200 the BL `RECEIVED` (`storeStock` null in this answer: `GET /{id}` reads the new stock); 409 already received; 400 `Unknown line 9 on BL-000001.`, `Line 1 is given twice.`, `Line 1: the quantity received must be a whole number, 0 or more.`, a note over 500; 404 |

**Link page**: `GET /admin/holink/status` field `supply` (see "Head office link page"); `GET /admin/holink/received/supply` lists the BLs received like any domain; the job `SUPPLY_PUSH` in the jobs list and the exchange log.

**Permission** `read:admin-holink-deliveries` (the reception page): ADMIN gets it when the role is created on such a store, and **at every start** when it lacks it (`ZZDataInitializer.addMissingPermissions`, the same top-up as a head office's pages; decision 13): an existing store switched to `ownership.supply=HEAD_OFFICE` needs no manual tick. Only that permission is added; nothing is removed; other roles are not changed.

### Stock of the stores (task 7A.5)
Every store whose goods come from the head office copies its stock up; the head office shows it per store and item, next to its own stock (design 3.5, 3.9). Only those stores (decision 10): a linked store without `ownership.supply=HEAD_OFFICE` sends no stock, as before.

**Store** (`SupplyPushService`, the same job `SUPPLY_PUSH`, after the confirmations): table `hol_stock_copy` (`StockCopy`: `item_id` unique, `item_code`, `quantity_sent`, `sent_at`), the quantity the head office accepted last. Each run sends, in batches of 500 (at most 2 per run), the items of type `PRODUCT`, `PACKAGE` or none, except `TAX_STAMP`, whose `coalesce(stock_quantity, 0)` differs from `quantity_sent` or without a row (`StockCopyRepository.findToSend`), and the codes of the rows whose item no longer exists (`findRemoved`): `POST /ho/supply/stock` `{takenAt, items: [{itemCode, itemName, quantity, own}], removed: [codes]}` (`StockReportDTO`; `own` true for an item whose origin is not `HEAD_OFFICE`). Delivered: `quantity_sent` is the quantity sent (a change made after the read goes with a later batch), removed rows deleted, one exchange row `SUCCESS`. Not delivered: nothing changes (one failure row per episode). Nothing changed: nothing sent, no row. Nothing in the selling path reads or writes `hol_stock_copy`: the change is found by a query.

**Head office** (`HoNetworkStockService`, head office without an ERP): `POST /ho/supply/stock` saves the batch in one transaction: table `ho_store_stock` (`HoStoreStock`: `store_id`, `item_code` unique together, `item_name`, `quantity`, `own_item`, `store_time` (store clock of the read), `received_at`); a code without a value or over 100 characters is skipped; removed codes are deleted. Answer `{saved, removed}`; 400 `{"error"}` for a `takenAt` that cannot be read.

**API** `/admin/headoffice/stock` (JWT; 404 elsewhere):

| Request | Answer |
|---|---|
| `GET /?storeId=&search=&page=&size=` | `{stores: [{id, code, name, lastStockAt}], content: [{itemCode, itemName, headOffice, byStore: {"<storeId>": quantity}}], totalElements, totalPages, number, size}`: the head office items (products and packs, not `TAX_STAMP`) by code, search on code and name, with the head office stock and each store's; `storeId` one store, absent: every active store by code. A store that never sent an item has no entry for it. 400 for an unknown store or a page below 0 |
| `GET /own?storeId=&search=&page=&size=` | The stores' own items (not from the head office): `{content: [{storeId, storeCode, storeName, itemCode, itemName, quantity, storeTime, receivedAt}], ...}` by store and code |
| `belowZero=true` on both (optional, filtered in the query) | `GET /`: only the items whose stock is below zero in a column shown (the head office, or the store `storeId`, or any active store); `GET /own`: only the own items below zero. Absent or false: as above |
| `GET /` 3.1.0 (network stock step 1): `stock=ALL\|IN_STOCK\|ZERO\|BELOW_ZERO`, `familyId`, `subFamilyId`, `divisionCode`, `categoryCode`, `sectionCode` (each optional) | The stock filter on "the columns shown" (the head office's own stock where it keeps one, `COALESCE(stock_quantity, 0)`; the store `storeId`, or every active store, a null active counting as active): `IN_STOCK` one above 0, `BELOW_ZERO` one below 0 (`belowZero=true` is this value when `stock` is absent), `ZERO` none other than 0 (a store that never sent the item counts as 0). The item filters on the item's columns. Native SQL built with only the filters set (`HoNetworkStockQuery`; the two JPQL queries `findHeadOfficeItems*` are gone), one `EXISTS` on `ho_store_stock` by `item_code` per item; measured (2026-10-22, counts) at most 0.44 s on `zen_headoffice` (21,903 items, 21,903 store rows) and 0.09 s on Happyness's test head office (40,838 items). The page shows the item filters only when Item cards' `GET /admin/headoffice/item-catalogue/filters` has them (flags over every item, services included). Tests: `NetworkStockQueryTest` (headoffice, H2), `SupplyRoundTripTest` through `InMemoryNetworkStock.lineQuery` |
| `GET /` 3.1.0 (network stock step 2): `sort=code\|name\|headOffice\|store-<id>\|total`, `dir=asc\|desc` | `code` (the default): natural, the codes of digits only first by their number (`000002` before `0000016`), then the others as text (`HoItemCatalogueQuery.codeOrder(column, id, dir, portable)`, Item cards' rule on another column); `name`; `headOffice` (`COALESCE(stock_quantity, 0)`, only where the head office keeps stock); `store-<id>`: that store's quantity (`LEFT JOIN ho_store_stock` on the unique key, only for this sort), the items it never sent last in both directions (`CASE WHEN … IS NULL THEN 1 ELSE 0 END` first); `total`: the sum of the active stores (a grouped derived table, only for this sort), the items none sent last. Each then by code ascending. A store not shown (an old link) or a total with fewer than 2 stores shown sorts by code. Each row gains `itemId` and `navItemNo` (the item card), and with 2 stores shown or more `totalStores` (the stores shown that sent the item, null when none); the answer gains `withTotal`. Measured (2026-10-22, a page of 20): at most 0.22 s on `zen_headoffice`, 0.35 s on Happyness |
| `GET /own` 3.1.0 (step 2): `stock=ALL\|IN_STOCK\|ZERO\|BELOW_ZERO` (on the row's quantity; `belowZero=true` as `BELOW_ZERO`), `sort=store\|code\|name\|quantity\|storeTime\|receivedAt`, `dir` | The same rows and values as before, from native SQL (`HoNetworkStockQuery.ownLines`, `ho_store_stock` left joined to `ho_store`; the JPQL `findOwnItems` is gone). Default order: store code, then item code (natural; it was the store id). Name and the two times: the absent ones last; each sort then by store code and item code. Tests: `NetworkStockSortsTest` (H2: every sort, nulls last both ways, the total, the own filters and sorts), `HoNetworkStockServiceTest` (H2 through the service: the sort as asked, the fallbacks, `totalStores`, `itemId` / `navItemNo`, the own values) |

`GET /admin/holink/status` field `supply` gets two keys at the store: `stockToSend` (items whose stock waits to be sent) and `stockSentAt` (last accepted push, null before). Page permission `read:admin-headoffice-network-stock` (34 head office permissions).


### Supply prices and invoicing settings (step 7B, part 1)
What a store whose deliveries are invoiced pays for the goods (design 3.6). Head office without an ERP only. Nothing here is ever sent to a store: the supply price is used only when an invoice is created (part 2).

**Settings on the store row** (`ho_store`, set with the generic `POST` / `PUT /admin/headoffice/stores`, each field applied when sent, kept when absent; never sent with the heartbeat):

| Column | Rule |
|---|---|
| `deliveries_invoiced` bit | The store's received BLs are invoiced; null read as false |
| `billing_legal_name` (200), `billing_tax_number` (50), `billing_address` (500) | Trimmed; blank clears; longer: 400 `The billing legal name is longer than 200 characters.` Copied onto each invoice |
| `supply_price_mode` | `PRICE_LIST` (null reads as it) or `PERCENT_OFF` |
| `supply_price_list_id` | A price list of kind `SUPPLY`; null = the base supply price. Set at creation or with `PUT /admin/headoffice/stores/{id}/supply-price-list` `{"priceListId": 4}` (or null); the generic `PUT` ignores it. 400 for an unknown, inactive or selling list |
| `supply_discount_percent` | `PERCENT_OFF` mode, from 0 to 100 (400 `The supply discount must be from 0 to 100 %.`) |
| `invoice_rhythm` | `PER_BL` (null reads as it): one invoice per BL, created when the confirmation arrives; `GROUPED`: by hand |

**Price list kinds**: `ho_price_list.kind` `SELLING` (null = every list made before) or `SUPPLY`, given at creation (`POST` `{"kind": "SUPPLY"}`, default `SELLING`), cannot change (400). `GET /admin/headoffice/price-lists?kind=SUPPLY` filters (400 for another value); `kind` is in every answer and `storeCount` counts the stores using the list as their list of its kind. A selling list given as a supply list, or the reverse: 400 `The price list FRANCHISE is a supply price list, not a selling price list.` A list used by a store as its supply list cannot be deactivated or deleted (409 `This price list is the supply price list of 1 store(s): ...`). A supply list line records nothing on the copies down (no store has it as its selling list). The lines of a supply list (`GET /{id}/lines`, and the answer of `PUT /{id}/lines`) give the base supply price as `basePrice` (null when none); a selling list still gives the selling price.

**Base supply price**: table `ho_item_supply_price` (`item_id` unique, `price` before VAT), kept apart from `item` (the item form sends the whole item, and the item copy must never carry it). `HoSupplyPriceAPI` `/admin/headoffice/supply-prices`:

| Request | Answer |
|---|---|
| `GET /?search=&page=&size=` | `{content: [{itemId, itemCode, itemName, sellingPrice, supplyPrice}], totalElements, totalPages, number, size}`: products and packs (not `TAX_STAMP`), by code; `supplyPrice` null when none |
| `PUT /` `[{itemCode or itemId, supplyPrice}]` | All or none; `supplyPrice: null` deletes; 400 for an unknown item or a price below 0 |

**The supply price of a store** (`HoSupplyPriceService.pricesFor`, before VAT, to the millime half up):
- `PRICE_LIST`: the line of the store's supply list for the item, else the base supply price, else none (the invoice then refuses the item, part 2).
- `PERCENT_OFF`: the selling price the head office works out for that store (its selling list line, else `item.unitPrice`; never a price the store set itself) × (1 − percent / 100). No percentage set: 409.

Page permission `read:admin-headoffice-supply-prices` (35 head office permissions).


### Supply invoices (step 7B, part 2)
The head office invoices the received BLs of a store whose deliveries are invoiced (design 3.6, decision D12). `HoSupplyInvoiceService`, `HoSupplyInvoiceAPI`, head office without an ERP only.

| Table (entity) | Content |
|---|---|
| `ho_supply_invoice` (`HoSupplyInvoice`) | `invoice_number` (unique, `FHO-yyyy-000001`), `store_id`, `invoice_date`, `subtotal` (before VAT), `tax_amount`, `total_amount` (with VAT and the stamp), buyer snapshot (`buyer_name`: the billing legal name, else the store name; `buyer_tax_number`, `buyer_address`), seller snapshot (`seller_name`, `seller_tax_number`, `seller_address` from the head office `CompanyInformation`: company name, matricule fiscal, address, postal code, city, country), `note`, `paid` (false at creation), `paid_date`, `paid_note`, `created_by` (`AUTO` for a per-BL invoice) |
| `ho_supply_invoice_line` (`HoSupplyInvoiceLine`) | `invoice_id`, `line_no`, `delivery_number` (null for the stamp), `item_id`, `item_code`, `item_name`, `quantity` (confirmed), `unit_price` (supply price before VAT), `vat_percent` (the item's `defaultVAT`, 0 when none), `vat_amount`, `line_total`, `line_total_including_vat`; one line per BL line received above 0 |
| `ho_delivery` + `invoice_id`, `invoice_note` | The invoice of the BL; why its automatic invoice was not created |
| `ho_number_sequence` | Code `FHO-<year>`: one sequence per year of the invoice date |

**Creating** (one transaction, the BL rows locked): every BL `RECEIVED`, of that store, not invoiced; the store's deliveries invoiced. Amounts to the millime: line total = quantity × supply price; VAT = line total × rate; header sums. Supply prices of the invoice date (`HoSupplyPriceService`; price frozen at BL validation: plan, section 5). **Tax stamp**: head office setting `SUPPLY_INVOICE_TAX_STAMP` (seeded `false` on a head office only); when `true`, one last line `TAX_STAMP`, quantity 1, `SUPPLY_INVOICE_TAX_STAMP_MILLIMES` / 1000 (its own head office setting, seeded 1000; the till ticket's `TAX_STAMP_VALUE_MILLIMES` is not read), VAT 0, no BL. **Nothing received**: when every chosen BL was received at 0, 409 `Nothing was received on these BLs: nothing to invoice.` (never an invoice of the stamp alone). **Invoice date**: 400 when in the future (`The invoice date cannot be in the future.`) or before the date of the last invoice issued (`The invoice date cannot be before the date of the last invoice (FHO-2026-000002 of 2026-10-06).`): the numbers follow the dates. The preview applies both rules. Then: the number, the BLs `INVOICED` with `invoice_id` (`invoice_note` cleared), and the record `INV:<number>` of the domain `SUPPLY` for that store only (`HoDeliveryService.load` and `currentTargets` hand the `INV:` codes to the invoice service; a store never receives another store's invoice or supply price).

**Rhythm `PER_BL`**: `HoDeliveryService.receiveConfirmations` calls `afterReceived` for each BL it set `RECEIVED` (not for a confirmation sent again), after that BL's transaction: the invoice is created in its own transaction with today's date. When it fails (no supply price, no percentage) the confirmation is still accepted, the BL stays `RECEIVED` and keeps the reason in `invoice_note` (e.g. `No supply price for the store B: B002.`); it is invoiced by hand once fixed. A store whose deliveries are not invoiced, or `GROUPED`, or a BL received at 0 on every line: nothing happens (no invoice, no `invoice_note`).

**Not in 7B**: cancelling an invoice (a credit note, later), partial payments.

**API** `/admin/headoffice/supply-invoices` (JWT; errors `{"error"}`):

| Request | Answer |
|---|---|
| `GET /?storeId=&paid=&dateFrom=&dateTo=&page=&size=` | `{content, totalElements, totalPages, number, size}`, newest first. Row: `{id, invoiceNumber, storeId, storeCode, storeName, invoiceDate, subtotal, taxAmount, totalAmount, buyer..., seller..., note, paid, paidDate, paidNote, deliveryNumbers, lines: null}` |
| `GET /{id}` | The same with `lines` `[{lineNo, deliveryNumber, itemCode, itemName, quantity, unitPrice, vatPercent, vatAmount, lineTotal, lineTotalIncludingVat}]`; 404 |
| `GET /to-invoice?storeId=` | `[{id, number, documentDate, receivedAt, quantityReceived, invoiceNote}]`: the store's `RECEIVED` BLs not invoiced, oldest first, without those received at 0 on every line; 400 unknown store |
| `POST /preview` `{storeId, deliveryIds, invoiceDate}` | The invoice it would be (no id, no number), `missingPrices` listing the items without a supply price; those items are also in `lines`, in their place by BL: item code, item name, BL number, quantity, `missingPrice: true`, no line number, price or amounts (the flag is absent from priced lines and from the copies sent to the stores); totals count only the priced lines; writes nothing; same 400 / 409 on the BLs |
| `POST /` `{storeId, deliveryIds, invoiceDate, note}` | 201. 400: `Choose the store of the invoice.`, `Choose at least one received BL.`, `Unknown BL id 9.`, a date that cannot be read. 409: `The deliveries of the store C are not invoiced (setting on the Stores page).`, `BL-000004 is SENT: only received BLs can be invoiced.`, `BL-000003 is not a BL of the store B.`, `BL-000001 is already invoiced.`, `No supply price for the store B: B002, B009.`, a percentage missing |
| `PATCH /{id}/paid` `{paid, paidDate, note}` | Paid (date today when absent) or unpaid (date cleared); 400 without `paid`; 404 |
| `GET /balances` | What each store owes: `[{storeId, storeCode, storeName, invoiceCount, total, paid, unpaid, unpaidCount}]`, stores with an invoice, by code (amounts with VAT) |

`GET /admin/headoffice/deliveries/{id}` (and the list) gives `invoiceId`, `invoiceNumber`, `invoiceNote`.

Page permissions `read:admin-headoffice-supply-invoices`, `read:admin-headoffice-store-balances` (37 head office permissions).


### Supply invoices at the store (step 7B, part 3)
On a store whose goods come from the head office (the 7A supply beans), an invoice of the head office arrives by the copies down (record `INV:<number>`, kind `INVOICE`; a record without `kind` is a BL) and becomes a purchase invoice, consult-only, once. No store setting: an invoice arrives only when the head office invoices that store.

| Part | Rule |
|---|---|
| `SupplyDownHandler` | Dispatches on `kind`; `INVOICE` goes to `SupplyInvoiceWriter` in its own transaction, tracked in `hol_down_record` (`APPLIED`, information `items not in this store: B009`; `ERROR` retried every cycle) |
| `SupplyInvoiceWriter` | Saved once by `invoice_number` (`PurchaseInvoiceHeaderRepository.findByInvoiceNumber`); the same number again writes nothing. Header: vendor `HEAD_OFFICE`, `NO_GROUPING`, totals copied (never recomputed), notes `Head office invoice - BL BL-000001, BL-000002 - <note>`, seller snapshot into `snapshotVendor*`, `origin` `HEAD_OFFICE`, written by `HEAD_OFFICE`. Lines: one per invoice line, the item with that code and origin `HEAD_OFFICE` (the stamp: the store's `TAX_STAMP` item); an item not here: no item, description `BL-000001 - B009 <name>`. No `purchase_header` is created (the BL moved the stock), so the store can never invoice it again |
| Vendor `HEAD_OFFICE` | Created at the first invoice: the seller's name ("Head office" when none), phone `N/A`, address and tax number. `SupplyVendorGuard` (in `VendorAPI` through an `ObjectProvider`, absent elsewhere): create with that code (any case), update or delete it, or give that code to another vendor: 409 `The head office vendor is consult-only: it holds the invoices of the head office.` / `The vendor code HEAD_OFFICE is kept for the head office's invoices.` A purchase by hand on it (`POST /purchase-header/process-purchase`, `POST /purchase-header`, `PUT /purchase-header/{id}` with that vendor in the body, `POST /admin/purchase-invoices`): 409 `No purchase by hand on the head office vendor: it holds only the invoices of the head office.` (`SupplyVendorGuard.purchase`, controllers only: `SupplyInvoiceWriter` saves through the repository and is not checked; 2026-10-06, existing purchases left as they are). |
| Cost | For each line naming a head office item: the last costs `lastDirectCost` = the supply price, `lastDirectNetCost` = the line total / quantity, before VAT (`ItemRepository.updateLastCosts`, a bulk update, never a save of the item). The weighted average cost (`costPrice`) goes in with the BL's lines ("Item costs (CMP)" below). The store's own items and the tax stamp are never touched |
| `purchase_invoice_header.origin` (new, null = the store's own) | `HEAD_OFFICE` for a received invoice. The purchase invoice list already gives the vendor code (badge on `HEAD_OFFICE`); `PurchaseInvoiceService` is not changed. The purchase invoice API has no edit or delete, so a received invoice is consult-only by construction |
| `hol_delivery.invoice_number` (new) | Set on each BL of the invoice (the BL numbers of the invoice and those its lines name); `GET /admin/deliveries` and `/{id}` give `invoiceNumber`. A BL saved after its invoice takes it from the purchase invoice (below) |

### Item costs (CMP, weighted average cost, 3.1.2)
`Item.costPrice` is the **weighted average cost** (coût moyen pondéré, CMP) of an installation that keeps its own stock;
`lastDirectCost` / `lastDirectNetCost` keep their meaning (the last purchase or invoice, informative). No new column.
The stock report's value is still `stockQuantity` x `costPrice`.

| Part | Rule |
|---|---|
| The rule | After an entry of `qtyIn` units at the net unit cost (after the line discount, before VAT): CMP = (stock before x CMP + qtyIn x cost) / (stock before + qtyIn), computed in `DECIMAL(19,5)`, rounded to 3 decimals. No CMP yet, or a stock before at 0 or below: the unit cost. `qtyIn` 0: unchanged, except a CMP still null, which takes the cost. An entry without a cost (a BL before its invoice, an adjustment +, an inventory +, a free line) and every exit (sales, returns, adjustments -, inventories -, a BL out) never change it |
| Where | `ItemRepository.applyEntryCost` (`APPLY_ENTRY_COST`, one native row update) through `StockService.applyEntryCost`, always **after** the entry's stock increment in the same transaction: the stock before is the stock now minus `qtyIn`. A no-op unless `ApplicationModeService.keepsOwnStock()`: nothing where the ERP keeps the stock, nothing on a head office with `headoffice.stock.enabled=false` |
| Local purchase (`PurchaseHeaderService`) | Per line: the last costs by `updateLastCosts`, the stock, then the CMP at the net unit price. `PURCHASE_RECEPTION` carries the net unit cost in `unitPriceHt`. The item is never saved (a save after the stock increment of an earlier line of the same item put back the stock it was loaded with: the same item on two lines lost the first line's quantity; `EntryCostQueryTest` shows the mechanism) |
| ERP invoice reception (`DeliveryReceptionService.applyCost`) | Per item, once (`cost_applied`), after the lines' stock: quantity = the quantities received on its paid lines (amount above 0), cost = their amounts / their quantities invoiced; the last costs from the highest line as before. A line at amount 0: its quantity enters the stock but stays out of the entry (valued at the CMP before). A paid line received at 0: the last costs are written, the CMP stays. `DELIVERY_IN` carries the paid line's net unit cost |
| BL + head office invoice | The BL brings the stock without a cost (`DELIVERY_IN` without price, never filled later). Its invoice (`SupplyInvoiceWriter.save`) stamps `unit_price`, `unit_cost` (line total / quantity) and `line_amount` (unit cost x quantity sent) on the BL's lines by item code (an item invoiced at 0: amount 0, no cost). A BL already received gets its CMP at once (`SupplyDownHandler` calls `DeliveryReceptionService.applyInvoicedCosts` in the invoice's transaction, quantity = the quantity received); a BL still to receive gets it at its reception, with the stock. A BL whose record comes after its invoice takes the costs and the invoice number from the purchase invoice lines already here (`SupplyInvoiceWriter.stampFromInvoice`, by BL number and item code) |
| The known compromise | A BL received, then partly sold before its invoice arrives: the stock before (the stock now minus the quantity received) is below 0 and the CMP becomes the invoice cost; the gap on the units already sold is not recovered (it would mean revaluing the sales) |
| Item card | `PUT /item/{id}` keeps the stored `costPrice` (like the stock): an edit made while a reception writes it never puts back the value the page loaded. A creation takes it as the starting CMP. **"Ajuster le CMP"**: `POST /item/{id}/adjust-cost` `{costPrice, reason}`, the value rounded to 3 decimals and one `COST_ADJUSTMENT` movement (quantity 0, direction IN, `unitPriceHt` the new CMP, notes `CMP <old> → <new> : <reason>`, created by the user); 400 without a reason or with a cost missing or below 0; 403 without the right `write:admin-item-cost` (checked by the API too) or where the installation keeps no stock of its own. The right is given to ADMIN at every start wherever `keepsOwnStock()` (`ZZDataInitializer.COST_ADMIN_PERMISSIONS`) |
| Excel import | The cost price column is written for a new item only (its starting CMP); an existing item keeps its CMP |
| Unit cost on the ticket line | `SalesLine.unitCost` (`sales_line.unit_cost`, DECIMAL(19,3), `db/3.1.2/sales-line-unit-cost.sql`): the item's CMP, half up to 3 decimals, when its ticket is **completed** (`SalesHeaderService.frozenCost`, set as each line is built by `processCompleteSale`, `completePendingSale`, `splitAndPay`), the free line of a FREE_QUANTITY promotion included (goods given cost too). Null on a held ticket (its lines are written again when it is paid), for the tax stamp and for an item without CMP; 0 for an item that carries no cost by nature, a service or a discount item (`ItemType.carriesNoCost`, also on its return lines); a cancelled ticket keeps none. Copied the same way in every configuration (where the ERP keeps the stock the item's cost is copied as it is). A pack has no rule of its own: the till puts its components on the ticket, each line takes its own CMP. `ReturnLine.unitCost` = the cost of its sales line (a return line always has one), null included: a return reverses exactly the cost its sale counted, never today's CMP. Both written on the insert only (`@Column(updatable = false)`: a later save, the `synched` flag or the generic `PUT /sales-line/{id}`, never changes it) and never in JSON (`@JsonIgnore`). The lines written before 3.1.2 stay null (no estimate from today's CMP). Stock movements keep the selling price |
| Who sees the line cost | `GET /sales-header/{id}/details` adds `lineCosts` (line id to unit cost, null when unknown) only for a role with `read:admin-margins` (`SalesHeaderAPI.MARGINS_PERMISSION`, checked by the API), given to ADMIN with `write:admin-item-cost` at every start wherever `keepsOwnStock()`. `TicketsHistory.vue` shows it as the column "Coût" of the ticket's lines. The head office copies of the tickets (`TicketLineCopyDTO`) and the ERP exports do not carry it. Note: `Item.costPrice` itself still travels in every item of the till's JSON (to be hidden in a later step) |
| Screens | `ItemManagement.vue`: where the stock is kept here, the field "Coût moyen (CMP)" with a hint, read-only on an existing item (editable at the creation); the button "Ajuster le CMP" beside it (an existing item, `$can('write', 'admin-item-cost')`) opens a window: current CMP, new CMP, mandatory reason. `RoleManagement.vue`: the right in the Stock group. `StockMovementsReport.vue`: the type `COST_ADJUSTMENT` |
| Cost history (3.1.2) | `item_cost_history` (`db/3.1.2/item-cost-history.sql`, `ItemCostHistory`): one row per change of the CMP, in the transaction of the change (`CostHistoryService.record`): date, old cost (null for a first cost), new cost, source (`LOCAL_PURCHASE`, `INVOICE_RECEPTION`, `SUPPLY_INVOICE`, `MANUAL`, `EXCEL_IMPORT`, `ITEM_CREATION`), document (`PURCHASE`, `ERP_INVOICE` or `BL` and its number; none by hand, at an import or a creation; the reason typed by hand in `note`), the entry's quantity and net unit cost, the user (who confirmed the reception, else `HEAD_OFFICE` for the costs that came later with an invoice; `Import` for the import). None when the cost does not change, none on a sale, nothing where the stock is not kept here. An entry locks the item's row before it reads the old cost (`ItemRepository.lockForCostChange`, `findCostPriceById`). Read by the item card ("Historique du coût", `GET /item/{id}/cost-history`, the cost rights) and the stock value at a date (`modules/reporting.md`) |

Tests: `EntryCostQueryTest` (the SQL on H2 in SQL Server mode, every rule, the same answers as the tests' in-memory rule
`InMemoryItems.entryCost`; the stale save), `StockServiceEntryCostTest` (each kind of installation, the no-ops),
`PurchaseHeaderServiceCostTest`, `DeliveryReceptionServiceTest` (the average, received not invoiced, a free line, once,
a first cost, a negative stock), `SupplyInvoiceCostTest` (invoice after or before the reception, partly received, sold
before the invoice, a BL after its invoice, an item at 0, the store's own item), `SupplyInvoiceRoundTripTest` (end to
end), `ItemCostAdjustmentTest`, `DataImportCostTest`, `ZZDataInitializerRolesTest.costRightWhereTheStockIsKept` (both
rights). The line cost: `SaleUnitCostTest` (a sale, a free line, the stamp, no CMP, a pack's components, a held ticket
paid later, a cancelled one, a split bill, a CMP change after the sale), `LineUnitCostColumnTest` (H2: DECIMAL(19,3), never
updated, never in JSON), `ReturnRefundLoyaltyTest.returnTakesTheSaleLineCost`, `TicketDetailsLineCostsTest` (the right).
The cost history: `StockServiceEntryCostTest` (a row per change, none unchanged, a first cost), `PurchaseHeaderServiceCostTest`,
`DeliveryReceptionServiceTest`, `SupplyInvoiceCostTest` (the document and the user), `ItemCostAdjustmentTest` (`MANUAL`,
the endpoint and its rights), `ItemCreationStockTest`, `DataImportStockMovementsTest`, `SaleDecimalQuantityTest` (none on
a sale).

### Consolidated sales API (task 2.5, head office)
What the head office pages Tickets history, Sessions history and Returns, and the home cards, read (pages: task 2.5 frontend, "Head office pages" below).

**Common rules**
- `ConsolidatedSalesAPI` (`headoffice/controller`) and `ConsolidatedSalesService` (`headoffice/service`), both `@ConditionalOnInstallation(HEAD_OFFICE)`: on a store these URLs answer 404. JWT like the other admin APIs; the license filter applies (402). As everywhere in the application, the API checks no permission: the pages are protected by their route permission in the frontend.
- They read the consolidation tables only (`ho_ticket`, `ho_return`, `ho_session` and their lines), never the store tables.
- Field names follow the store's own pages (`GET /sales-header/history`, `/cashier-session/history`, `/return-header/history` and their details) where the data is the same, so the new pages can follow the store pages. References are small objects with the store's property names (`customer.name`, `createdByUser.fullName`, `cashierSession.sessionNumber`, `item.itemCode`, `paymentMethod.name`). Every row adds `storeId`, `storeCode`, `storeName`, `receivedAt` (first reception) and `lastReceivedAt` (last reception), head office clock.
- Not there, compared with the store pages: ERP fields (`synchronizationStatus`, `erpNo`, `synched`, `fiscalRegistration`), the store's database ids (`cashierId`, user and item ids), voucher use (`usedAmount`, voucher status), the session `paymentSummary` (the count lines are given instead).
- Dates are ISO strings (`2026-10-03T10:15:30`); `id` is the head office row id.

**Lists**: `GET /admin/headoffice/tickets`, `GET /admin/headoffice/sessions`, `GET /admin/headoffice/returns`.

| Parameter | Tickets | Sessions | Returns | Rule |
|---|---|---|---|---|
| `page` | yes | yes | yes | From 0, default 0; below 0: 400 |
| `size` | yes | yes | yes | Default 10; from 1 to 200 (0 or less gives 10, more than 200 gives 200) |
| `storeId` | yes | yes | yes | Head office store id (from `store-options`); absent: every store |
| `dateFrom`, `dateTo` | `salesDate` | `openedAt` | `returnDate` | `yyyy-MM-dd` (from: 00:00, to: end of the day) or `yyyy-MM-ddTHH:mm[:ss]` (exact, inclusive). Anything else: 400 `{"error":"Invalid dateFrom '<value>': expected yyyy-MM-dd or yyyy-MM-ddTHH:mm"}` |
| number: parameter `salesNumber`, `sessionNumber`, `returnNumber` | `salesNumber` | `sessionNumber` | `returnNumber` | Contains, any case |
| `status` | `TransactionStatus` | `SessionStatus` | `TransactionStatus` | Name, any case; blank or `all`: any |
| `sessionNumber` | yes (exact) | — (it is the number filter) | yes (exact) | With `storeId`, the "View tickets / View returns" links of a session, as on the store pages (`?session=`) |

Order: newest first (`salesDate`, `openedAt`, `returnDate` descending, then id). Answer: `{"content":[rows], "totalElements":n, "totalPages":n, "number":page, "size":size}`, the shape of the store history endpoints.

**Ticket row** (`content[]` of tickets): `id`, `storeId`, `storeCode`, `storeName`, `salesNumber`, `salesDate`, `subtotal`, `taxAmount`, `discountAmount`, `discountPercentage`, `totalAmount`, `paidAmount`, `changeAmount`, `status`, `notes`, `invoiced`, `invoiceNumber`, `customer` (`{customerCode, name}`, null for a walk-in ticket), `createdByUser` (`{username, fullName}`; `fullName` is the login when the store sent no name), `cashierSession` (`{sessionNumber}` or null), `receivedAt`, `lastReceivedAt`, `salesLinesCount`, `paymentsCount`.

**`GET /admin/headoffice/tickets/{id}`**: the row without the two counts, plus `completedDate`, `discountSource`, `promotion` (`{code, name}` or null), `loyaltyMember` (`{cardNumber, name}` or null), `loyaltyPointsEarned`, `loyaltyPointsRedeemed`, `loyaltyDeductionAmount`, `tableNumber`, and
- `salesLines[]`: `lineNo`, `item` (`{itemCode, name}`), `quantity`, `unitPrice`, `discountPercentage`, `discountAmount`, `discountSource`, `promotion` (`{code}` or null), `vatPercent`, `vatAmount`, `unitPriceIncludingVat`, `lineTotal`, `lineTotalIncludingVat`;
- `payments[]`: `lineNo`, `paymentMethod` (`{code, name}`), `totalAmount`, `paymentDate`, `titleNumber`, `dueDate`.

404 `{"error":"Not found"}` for an unknown id (the same for sessions and returns).

**Session row**: `id`, `storeId`, `storeCode`, `storeName`, `sessionNumber`, `cashierFullName` (the login when there is no name), `cashierUsername`, `openedAt`, `closedAt`, `status`, `openingCash`, `realCash`, `posUserClosureCash`, `responsibleClosureCash`, `salesCount`, `totalSalesAmount`, `returnsCount`, `totalReturnsAmount`, `simpleReturnsAmount`, `voucherReturnsAmount`, `cashDifference`, `responsibleDifference`, `verificationNotes`, `verifiedByName`, `verifiedAt`, `receivedAt`, `lastReceivedAt`.
- The totals come from the copies of the same store with that session number: finished tickets (`COMPLETED`, `REFUNDED`) and completed returns (simple or voucher by `returnType`). They are complete once the session's tickets and returns have arrived.
- `cashDifference` = `posUserClosureCash` − (`openingCash` + `totalSalesAmount` − `simpleReturnsAmount`), `responsibleDifference` the same with `responsibleClosureCash`, rounded to 2 decimals, null when that count is empty: the store page's formula. 3.12.0: less the credits of the exchanges, which nobody can count; the payment summary's row says them (`exchangeCreditAmount`, `exchangeCreditCount`, `exchangeCreditOnly`; `cash-sessions.md`, "The credit of an exchange").

**`GET /admin/headoffice/sessions/{id}`**: `{session: <row>, salesCount, totalSalesAmount, returnsCount, totalReturnsAmount, simpleReturnsAmount, voucherReturnsAmount, counts: [...]}`, `counts[]`: `lineNo`, `counterType` (`POS_USER`, `RESPONSIBLE`), `paymentMethod` (`{code, name}`, null for cash), `denominationValue`, `quantity`, `lineTotal`, `referenceNumber`.

**Sales by cashier** (3.9.0): `sessions/{id}` also returns `salesByCashier` (`name`, `ticketsCount`, `salesAmount`, `returnsCount`, `returnsAmount`) when the copies of its tickets and returns name more than one cashier ("passation de caisse"); absent otherwise. The copies did not change, and the list of the passations is not in them (`cashier-change.md`, step 5).

**Payment summary of a session** (2026-10-05): `sessions/{id}` also returns `paymentSummary` and `hasPerMethodRespClosure`, the same as the store's `GET /cashier-session/{id}/details` (`CashierSessionService.getSessionDetails`), built from the head office copies by `ConsolidatedSalesService.session`. One row per method found in the session's ticket payments or count lines: `code`, `name`, `ticketCount` (distinct tickets), `systemAmount`, `isEspece`, `posClosureAmount`, `deltaPOS`, `respClosureAmount`, `deltaResp`, `countOnly`, `systemOnly`, with the store's rules; no `syncStatus` or `erpNo` (ERP data of the store). The tickets are the finished ones (`COMPLETED`, `REFUNDED`) of the same store and session number, as for the session totals, read in one query (`HoTicketRepository.paymentsBySession`). Cash is the head office's own payment method of type `CLIENT_ESPECES` (`ZZDataInitializer` seeds it with the code `CLIENT_ESPECES` on every installation, as on the stores): its row's `systemAmount` is the session's `realCash` (0 when null), and a count line without a method code (the store's mapper sends none for the cash denominations) goes to it. `hasPerMethodRespClosure`: at least one `RESPONSIBLE` count line. A store whose cash method has another code would show its cash payments as a separate, non-cash row. Tests: `ConsolidatedSalesServiceTest` (`paymentSummary`, `paymentSummaryRealCase`).

**Return row**: `id`, `storeId`, `storeCode`, `storeName`, `returnNumber`, `returnDate`, `returnType`, `totalReturnAmount`, `notes`, `status`, `discountPercentage`, `originalSalesHeader` (`{id, salesNumber, salesDate, totalAmount}`: the head office ticket of the same store with that number; `id`, `salesDate`, `totalAmount` null when that ticket has not arrived), `returnVoucher` (`{voucherNumber, voucherAmount, expiryDate}` or null), `createdByUser` (`{username, fullName}` or null), `cashierSession` (`{sessionNumber}` or null), `receivedAt`, `lastReceivedAt`.

**`GET /admin/headoffice/returns/{id}`**: `{returnHeader: <row>, returnLines: [...]}`, `returnLines[]`: `lineNo`, `item` (`{itemCode, name}`), `quantity`, `unitPrice`, `unitPriceIncludingVat`, `lineTotal`, `lineTotalIncludingVat`, `notes`.

**`GET /admin/headoffice/store-options`**: `[{id, code, name, active, ownership, promotionExtraIgnored, promotionKindsIgnored}]` by code (3.11.0 `promotionExtraIgnored`: too old for a promotion's extra percentage; 3.12.0 `promotionKindsIgnored`: older than 3.12.0, so it receives no progressive promotion, no amount per piece and no linked offer before its upgrade; both false for a store that has reported nothing or that owns its promotions), for the store filter of the three pages (the Stores page's `GET /admin/headoffice/stores` belongs to that page and carries more).

**`GET /admin/headoffice/dashboard/today`** (home cards): the fields of the store's `GET admin/dashboard/today`, all stores together, today on the head office clock.

| Field | Head office value |
|---|---|
| `todaySalesCount`, `todaySalesAmount` | Tickets with `salesDate` today and a finished status (`COMPLETED`, `REFUNDED`): count and sum of `totalAmount`. A ticket cancelled after it was sent no longer counts |
| `todayReturnsCount`, `todayReturnsAmount` | Returns with `returnDate` today and status `COMPLETED` (the store counts by `createdAt`, without a status) |
| `openSessionsCount` | Sessions `OPENED`: 0 by design (sessions arrive once closed) |
| `pendingTicketsCount` | Tickets `PENDING`: 0 by design (parked tickets are never sent) |

The head office home hides these last two cards.

**Pages and permissions** (for the frontend session; "Add a page to the head office" applies): three head office only pages (no `twinOf`), components under `src/views/admin/headoffice/`.

| Page | Route name = `meta.resource` | Suggested path | Permission (seeded on a head office ADMIN since task 2.5) | Calls |
|---|---|---|---|---|
| Tickets history | `admin-headoffice-tickets` | `/headoffice/tickets` | `read:admin-headoffice-tickets` | `tickets`, `tickets/{id}`, `store-options` |
| Sessions history | `admin-headoffice-sessions` | `/headoffice/sessions` | `read:admin-headoffice-sessions` | `sessions`, `sessions/{id}`, `store-options` |
| Returns | `admin-headoffice-returns` | `/headoffice/returns` | `read:admin-headoffice-returns` | `returns`, `returns/{id}`, `store-options` |

The three permissions are in `ZZDataInitializer.HEAD_OFFICE_ADMIN_PERMISSIONS` (and the copy in `ZZDataInitializerRolesTest`); an existing head office ADMIN role gets them at the next start (`addMissingHeadOfficePermissions`). The frontend must add the three routes with these exact names, so the two lists stay equal.

**Head office pages** (task 2.5 frontend): `src/views/admin/headoffice/HeadOfficeTicketsHistory.vue`, `HeadOfficeSessionsHistory.vue`, `HeadOfficeReturns.vue` (their Excel files, 3.14.0: `list-exports.md`), shared code in `consolidated-sales.js` (store options, status labels, formats). New pages, not the store pages: they follow the store pages' layout, columns and detail, read only.
- Lists: a Store column first (code and name), then the store page's columns; the cashier on tickets; a status column on returns. Filters: number, from / to (date and time on tickets, day on sessions and returns, as on the store pages), store (`store-options`, inactive stores marked), status, and the exact session number on tickets and returns.
- Details: ticket with lines, payments (reference = `titleNumber`, due date) and summary, the loyalty member, the reception dates; session with its totals (sales, returns simple and voucher, both differences, as computed by the API), verification and the count lines in two tables (cashier, responsible); return with its original ticket (date and total, or "not received from the store yet"), voucher and lines.
- Links open in a new tab, filtered on the store: a session's View tickets / View returns (`?storeId=&session=`), a ticket's or a return's session (`/headoffice/sessions?storeId=&number=`), a return's original ticket (`/headoffice/tickets?storeId=&ticketId=`, opens its detail).
- Labels in `admin.headoffice.sales.*` and the store pages' keys (en, fr, ar). Nothing changed in the store pages, routes or menu.

### Connect a store
1. At the head office, **Network → Stores**, create the store with **code = the store's `DEFAULT_LOCATION`** (General Setup of the store). For an ERP store that is its NAV location code.
2. Copy the key from the dialog: it is shown once (a lost key is replaced with regenerate-key).
3. In the store's outside file (configuration step C1, `docs/deployment-modes.md`), set `headoffice.url` (the head office base URL, with `/zsretail/api`) and `headoffice.api-key` (the key), then restart the store. A store of a network states its network lines there (`sales.upstream` among them); the dev scripts write the key with `Set-DevMachineValue`.
4. To copy the store's sales to the head office (step 2), also set `sales.upstream`: `HEAD_OFFICE` on a store without ERP, `ERP,HEAD_OFFICE` on an ERP store (the NAV export is not affected). (The network lines set it.) Optional: `headoffice.sales-push.from-date`, `batch-size`, `interval-seconds` (see "Sales copies"). Without `sales.upstream` the store keeps the heartbeat only.
   Shared loyalty (step 4): set `ownership.loyalty=HEAD_OFFICE` too. At the first pull the store's own members and program are switched off (kept); give the store its rights on the head office Stores page (`canEditMembers`). Optional: `headoffice.loyalty-push.interval-seconds`.
5. Restart the store. About 15 s after the start its log shows `Head office link: PENDING -> ONLINE`; the head office Stores page shows the store's last contact and version. At start the log lists the jobs (`Head office link: jobs on ho-link-1: HEARTBEAT every 60 s, SALES_PUSH every 60 s` with `sales.upstream`); then from about 20 s one `Head office sales push: ... sent ...` line per cycle until the history is caught up.

**L2 checks (task 1.4)** (the pair on this PC, `RS01` connected as above):

| Case | Store log | Head office |
|---|---|---|
| Both running | `PENDING -> ONLINE`, then nothing more at INFO | Stores page: `RS01` last contact moves every 60 s, version `1.12.0` |
| Head office stopped | `ONLINE -> OFFLINE (head office unreachable ...)`; selling unchanged | — |
| Head office started again | `OFFLINE -> ONLINE` at the next heartbeat | last contact moves again |
| Wrong key in the store file, or `RS01` deactivated | `-> REFUSED (store code or key refused by the head office)` | WARN `wrong key` / `inactive store` |
| `DEFAULT_LOCATION` emptied in the store | `-> NOT_CONFIGURED` | last contact stops |
| `headoffice.url` commented out again | no `Head office link` line | — |

**L2 checks (task 1.5)** (same pair; on the store, "Lien headoffice" ticked for ADMIN as described above):

| Case | Store: Head office link page | Head office: Stores page |
|---|---|---|
| Both running | ONLINE, last success and last attempt within the last minute, URL, store code | `SHOWROOM-S` ONLINE, "just now" or "1 min ago"; a store never connected shows NEVER |
| Head office stopped | Check now: OFFLINE with "head office unreachable (...)"; last success kept | (stopped) |
| Head office started, store stopped for more than 3 min | — | the store turns OFFLINE within 30 s of passing 180 s, without reloading the page |
| Store deactivated at the head office | Check now: REFUSED, "store code or key refused by the head office" | INACTIVE |
| Store without `headoffice.url` | no menu entry; `/admin/holink/status` redirected to home; `GET /admin/holink/status` 404 | — |

### Convention for the head office code
- **Same data, same page.** Pages that edit data the head office owns (items, promotions, loyalty, customers, users, settings) are the existing pages, never copies.
- **Different data, new page.** What exists only on a head office (stores list, tickets / sessions / returns of the stores in `ho_ticket`, `ho_return`, `ho_session` since task 2.3, shipments, the `/ho/**` endpoints) is new code in its own folder:
  - backend: feature package `com.digithink.zsretail.headoffice`, with the same sub-packages as `erp/` (`controller`, `service`, `model`, `repository`, `dto`, `scheduler`);
  - frontend: `src/views/admin/headoffice/` (admin pages of a feature live under `views/admin/<feature>`, like `views/admin/franchise`), routes `admin-headoffice-*` under `/headoffice/...` in `src/router/headoffice-routes.js` (task 1.6, "Add a page to the head office").
- Existing store pages are not modified to serve the head office: a shared page gets a head office route with `meta.twinOf`. First content: the stores list (task 1.2).
- **Store side of the link.** Code that runs on a store and calls the head office lives in `com.digithink.zsretail.holink`, never in `headoffice`; its beans carry `@ConditionalOnInstallation(LINKED_TO_HEAD_OFFICE)` (task 1.4), or `@ConditionalOnInstallation(SALES_TO_HEAD_OFFICE)` for the sales copies (task 2.1). Its tables are prefixed `hol_` (task 2.1). Its pages live in `src/views/admin/holink/`, routes `admin-holink-*` (task 1.5).

### Dev head office: `configs/dev/headoffice.properties` (was the profile `headoffice-dev`)
The head office application (configuration step C1), no ERP. Outside file: `server.port=888`, database `pos_headoffice` (same SQL
Server and login as the dev stores), ERP sync off.
- Own log file `C:/zsretail-headoffice/backend.log` and image folder `uploads/headoffice/pos-images`, so it does not share them with the store instance.

### Dev head office with an ERP: `configs/dev/headoffice-erp.properties` (task 3.4, was the profile `headoffice-dynamics-dev`)
Type `headoffice` with catalogue, customers and supply `ERP` and `erp.connector=emtop` (the preset `headoffice-erp` until configuration step C1). Same database `pos_headoffice`, port 888, log file and image folder as `dev/headoffice.properties`, which stays the head office without ERP.
- `erp.emtop.*`: the settings of `configs/dev/store-test-nav.properties`, the **NAV test instance** (`192.168.10.166:24/test4`). Never the NAV of `configs/dev/store-a-erp.properties` or `configs/customers/erp-prod.properties`: that is the customer's production NAV (correction from Zein, 2026-10-03). A comment in the file says so, and `HeadOfficeErpProfileTest` fails if the URL or host of those files appears in it.
- `erp.sync.enabled=true`, `erp.sync.scheduler.delay=60000`: the import jobs enabled from the ERP jobs page run; all are seeded disabled.
- Switching one `pos_headoffice` database between the two outside files: the ERP jobs are seeded at the first start in ERP mode; started again with `headoffice-dev` (no ERP) nothing runs them (no scheduler) and the item pages allow creating by hand again.

### Head office with an ERP (task 3.4, decision D2)
The head office of an ERP customer (ParaFendri) gets its items, families, sub-families and barcodes from Business Central with the existing import jobs, filtered on one **ERP reference location** chosen at the head office. It exports nothing. A head office without ERP keeps creating items by hand or by data import. Nothing in `erp/` is changed: what is specific lives in `headoffice` and only exists on a head office.

**What happens with `node.type=HEAD_OFFICE`, `application.standalone=false`, `erp.connector=emtop` (was `erp.dynamicsnav.enabled=true`), `erp.sync.enabled=true`** (read in the code, every place where ERP mode changes behaviour):

| Place | ERP mode does | On a head office |
|---|---|---|
| Startup (`NodeOwnership`) | Owners derived from the ERP row: catalogue, customers, supply `ERP`; promotions, loyalty `LOCAL` | Accepted. Sales go nowhere (a head office never sells, whatever the flags). An explicit owner `HEAD_OFFICE` stays refused |
| `GET /config` | `standalone: false`, `ownership` with `ERP` | Fine: the frontend uses `standalone` to show the ERP pages of the head office (below) |
| `ZZDataInitializer` (every start) | Seeds the ERP checkpoint settings and, on an empty table, the 12 ERP jobs: all disabled (`EXPORT_RETURNS` and `EXPORT_SESSIONS` were enabled before 3.14.0); seeds `ERP_SYNC_TRACKING_LEVEL` (3.2.0: no more `ERP_SKIP_CHEQUE_PAYMENTS`); no passenger customer | Guarded: `HeadOfficeErpJobs.switchOff` runs right after it (it takes the initializer as a dependency) and before any scheduled task: the exports and the price import disabled, no next run. The settings are harmless; no passenger customer is needed (no sale) |
| `ErpSyncScheduler` (`erp.sync.enabled`) | Runs every enabled job when due, through `ErpSyncJobRunner.run` | Guarded: `HeadOfficeErpGuard` (aspect) refuses the jobs of `NOT_ON_HEAD_OFFICE` in the runner with a warning (status `WARNING: This ERP job does not run on a head office: ...`); imports run as on a store |
| ERP jobs API `admin/erp/jobs` | Lists every job; run now, enable, change, statistics by id | Guarded by the same aspect: the list leaves them out; `POST {id}/run`, `PATCH {id}`, `PUT {id}`, `GET {id}/statistics` answer 404 `{"error":"This ERP job does not run on a head office"}`. The store page works as it is |
| ERP communications log `admin/erp/communications` | Read-only log of the ERP calls | Fine as it is |
| Import jobs (`DynamicsNavRestClient`) | Items through the stock keeping units of `DEFAULT_LOCATION` (warning "DEFAULT_LOCATION is not configured" without it); prices and discounts on the responsibility center of the location marked default; locations, families, sub-families, barcodes, customers, deletions unfiltered | Fine once the reference location is chosen (below). Consequence: the head office has the items that have a stock keeping unit at that location; choose the location that carries the network's catalogue (e.g. the central warehouse) |
| `ItemAPI`, `ItemFamilyAPI`, `ItemSubFamilyAPI`, `CustomerAPI`, `LocationAPI` | Create (and change or delete locations) refused: the data comes from the ERP | Intended: the head office catalogue is the ERP's. Promotions target the imported items by code |
| `DataImportAPI` | Refused (without an ERP only) | Intended; the head office Data import page is already hidden with an ERP (task 1.6) |
| `PurchaseHeaderAPI`, `PurchaseInvoiceAPI`, `VendorAPI` | Refused | Fine: a head office does not buy (shipments come at step 7) |
| `StockService`, `StockMovementService` | No local stock | Fine: no stock at the head office before step 7 |
| `InvoiceAPI` (from POS tickets) | Refused | Fine: no ticket at the head office |
| `DynamicsNavRestClient`, `DynamicsNavConnector`, `DynamicsNavConfig` (`erp.connector=emtop`) | The NAV connector instead of the no-op one | Needed for the imports |
| Selling services | Not reached: no cashier session or cashier login on a head office (task 1.1); franchise flags refused everywhere since task 9.4a | Unchanged |

**Jobs on a head office** (`HeadOfficeErpJobs.NOT_ON_HEAD_OFFICE`, never run, never offered): `EXPORT_TICKETS`, `EXPORT_RETURNS`, `EXPORT_SESSIONS` (a head office has no ticket, return or session) and `IMPORT_SALES_PRICES_AND_DISCOUNTS` (filtered on the responsibility center of one location, it would give one store's prices as if they were the network's; a head office does not sell, and each ERP store imports its own prices). Offered: `IMPORT_ITEM_FAMILIES`, `IMPORT_ITEM_SUBFAMILIES`, `IMPORT_ITEMS`, `IMPORT_ITEM_BARCODES`, `IMPORT_LOCATIONS` (needed to choose the reference location), `SYNC_ERP_DELETIONS`, and `IMPORT_CUSTOMERS` (import only, disabled as seeded: the head office Customers page can show the ERP customers; nothing goes back to the ERP).

**Jobs on a head office whose catalogue only comes from the ERP** (ERP catalogue, step 3; `isErpCatalogueOnly`): only
`SYNC_CATALOGUE` is offered (release 2.2; the four catalogue imports before, `IMPORT_CATALOGUE` since 3.1.1, refused here)
(`HeadOfficeErpJobs.OFFERED_WHEN_CATALOGUE_ONLY`). Every other job (the exports, the price import, `IMPORT_LOCATIONS`,
`IMPORT_CUSTOMERS`, `SYNC_ERP_DELETIONS`) is treated like the exports above: switched off at each start with no next run,
left out of `GET admin/erp/jobs`, 404 `{"error":"This ERP job does not run on a head office"}` on run, enable, update and
statistics by id, refused by the runner with the warning. The set is chosen once by mode (`HeadOfficeErpJobs.refusedTypes()`,
read by `HeadOfficeErpGuard`); a head office whose ERP owns all three, or without an ERP, keeps `NOT_ON_HEAD_OFFICE`. The
static `NOT_ON_HEAD_OFFICE` and `isRefused` are unchanged. Tests: `HeadOfficeErpTest` (`refusedSetByMode`,
`catalogueOnlySwitchedOffAtStart`, `catalogueOnlyRunnerRefuses`, `catalogueOnlyApi`).

**ERP reference location** (`ErpReferenceLocationService`, `ErpReferenceLocationAPI`, `@ConditionalOnInstallation(HEAD_OFFICE_WITH_ERP)`: head office with `application.standalone=false`; 404 elsewhere). The import needs `DEFAULT_LOCATION` and, for the price filter, the location marked default; choosing the reference location is the store's "set as default" (`LocationService.setAsDefault`), without the store's Locations page. `RESPONSIBILITY_CENTER` (general setup) is read only by the exports, which never run here: not written.

| Request | Answer |
|---|---|
| `GET /admin/headoffice/erp/reference-location` | `{locationCode, name, responsibilityCenter, locations: [{locationCode, name, responsibilityCenter}]}`: the current choice (`DEFAULT_LOCATION`, null when none; name and responsibility center null when that code is not among the imported locations) and the imported locations by code |
| `PUT /admin/headoffice/erp/reference-location` | Body `{"locationCode": "MAG01"}` (trimmed, any case): 200 with the view above; 400 `{"error":"locationCode is required"}` or `{"error":"Unknown ERP location 'X': choose one of the locations imported from the ERP (job IMPORT_LOCATIONS)"}` |

Order at a new head office with an ERP: enable and run `IMPORT_LOCATIONS`, choose the reference location, then enable the item imports (families, sub-families, items, barcodes).

**Pages** (permissions now, routes and menu with the frontend prompt; seeded on every head office ADMIN like the others, the frontend shows the pages only when `GET /config` says `standalone: false`):

| Page | Permission (= route name `admin-headoffice-...`) | API |
|---|---|---|
| ERP jobs (store page as a twin) | `read:admin-headoffice-erp-jobs` | `admin/erp/jobs` (guarded as above) |
| ERP communications log (store page as a twin) | `read:admin-headoffice-erp-communications` | `admin/erp/communications` |
| ERP reference location (new page) | `read:admin-headoffice-erp-reference-location` | `admin/headoffice/erp/reference-location` |

**NAV**: only the test instance of `configs/dev/store-test-nav.properties` may be called from this PC, and only with GET; never the production NAV of `configs/dev/store-a-erp.properties` and `configs/customers/erp-prod.properties`. Reaching the test instance needs the VPN (closing prompt of step 3).

### Start the pair on this PC (test level L2)

| Instance | Backend | Frontend |
|---|---|---|
| Store | any store machine file (e.g. `configs/dev/store-a.properties`), port 444 | `npm run serve` (`.env.development.local` → 444) |
| Head office | machine file `configs/dev/headoffice.properties`, port 888 (set in the machine file) | `npm run serve:headoffice` → http://localhost:8081 (`.env.headoffice` → 888) |

- In Eclipse / STS: a launch configuration of your own per instance (the shared `eclipse/dev-*.launch` left the
  repository on 2026-10-11) starts `HeadOfficeApplication` (project `zsretail-headoffice`) or `StoreApplication`
  (project `zsretail-store`) with the instance's machine file
  (`-Dzsretail.machine-file="${project_loc:zsretail-parent}/configs/dev/<name>.properties"`). Without an outside file
  each application starts as its own type. The devenv scripts start the L2 instances themselves (CLAUDE.md, "Dev
  environment for L2"), each with the WAR of its application.
- 888 and 8081 were also the ports of the franchise customer profile (removed at step 9).

### Rehearsal environment (step 9)
A head office and two stores of a franchise network on new empty databases, beside the L2 instances (other ports and
databases; the L2 databases are never touched), from the latest artifact: `devenv\rehearsal.ps1 -Action setup | start | stop |
status | set-key | reset`.

| Instance | Port | Database | Type | Store code |
|---|---|---|---|---|
| `reh-headoffice` | 889 | `pos_rehearsal_ho` | `headoffice` | — |
| `reh-store-1` | 557 | `pos_rehearsal_s1` | `store` + network lines | `STORE-1` |
| `reh-store-2` | 558 | `pos_rehearsal_s2` | `store` + network lines | `STORE-2` |

- Machine files `configs/rehearsal/`, logs `C:\zsretail-rehearsal\<name>\backend.log`. Logins as on a new database.
- The stores are not registered at the head office: create them on its Stores page with their codes, then
  `-Action set-key -Store store-1 -Key <key>` writes the key into the store's machine file and restarts it (until then the
  head office refuses the store, 401). A store started from Eclipse is not restarted: the script writes the key and says to
  restart it there.
- `reset` stops, drops the three `pos_rehearsal_*` databases (refused for any other name), puts the keys back to none and
  sets up again. Refused while an instance started from Eclipse is up.
- **From Eclipse**: a launch configuration of your own per instance (the shared `eclipse/rehearsal-*.launch` left the
  repository on 2026-10-11). Java
  Application `HeadOfficeApplication` (project `zsretail-headoffice`) or `StoreApplication` (project `zsretail-store`) on
  the JRE `jdk-21.0.10`, with `-Dzsretail.machine-file="${project_loc:zsretail-parent}/configs/rehearsal/<name>.properties"`
  (`zsretail-parent`: the workspace name of the backend folder): same machine files, ports, databases and logs as the
  script, from the projects' classes instead of the artifact. Head office first, then the stores. An instance is up when
  its console shows `Tomcat started on port(s): 889` (557, 558) and `Started HeadOfficeApplication` (`StoreApplication`), or when
  `http://localhost:889/zsretail/api/config` answers. The scripts see such an instance (it answers without a devenv pid):
  `start` skips it, `stop` names it, `status` shows it. The databases must exist (`-Action setup` once, or kept from an
  earlier setup).
- Frontends: `$env:VUE_APP_API_BASE_URL='http://127.0.0.1:889/zsretail/api/'; npx vue-cli-service serve --port 8091 --mode headoffice`
  for the head office; 557 / 558 on ports 8092 / 8093, without `--mode`, for the stores. CORS is open to any origin.
- To make the store call the head office: "Connect a store" above.

### New head office database: manual steps
1. In SQL Server, create the empty database: `CREATE DATABASE pos_headoffice`. Hibernate creates the tables (`ddl-auto=update`); it does not create the database.
2. Start the backend with `headoffice-dev`. `AppVersionGuard` skips the check on an empty `APP_VERSION`; `ZZDataInitializer` seeds the data above. No `db/<version>/update.sql` script is needed on a new database.
3. Start `npm run serve:headoffice` and log in as `admin` (default password set in `ZZDataInitializer.initUsers`).
4. Upload the license on the License page: until then every API except login, `/config`, `/company-info` and the license pages answers 402. The license is bound to the machine, not to the database, so this PC's license file works.
5. Check `GET http://localhost:888/zsretail/api/config`: `"nodeType":"HEAD_OFFICE"`, all owners `LOCAL`, `"salesUpstreams":[]`.

### Tests (L1)
- `ApplicationModeOwnershipTest`: head office rows (standalone and ERP flags), the startup checks, `isHeadOffice()`. Task 1.4: a store with `headoffice.url` and a key is accepted on the 4 profiles; refused on a head office, without a key, with an interval below 1 or not a number; without the URL the other `headoffice.*` keys are not checked. Task 1.5: `headoffice.offline-after-seconds` on a head office (below 1 or not a number refused, not checked on a store); `isHeadOfficeLinked()`.
- `AppConfigAPITest`: `headoffice-dev` row, old `/config` fields unchanged. Task 1.5: `headOfficeLinked` true only with a non-blank `headoffice.url`, last in the key order.
- `CashierSessionHeadOfficeTest`: `openSession` and a new-session `save()` refused on a head office; existing session saved; the 4 store profiles open sessions as today.
- `JWTAuthenticationFilterTest`: cashier refused on a head office; admin and a user without AppRole accepted; a cashier login on the 4 store profiles answers exactly as before.
- `ZZDataInitializerUsersTest`: a head office seeds `admin` only, and so does a store since 3.12.0 (`sign-in.md`, "The factory passwords"). The "empty user table" guard in `init()` is not covered.
- `ZZDataInitializerRolesTest`: covers the 4 store profiles and the head office.
  - New head office database: ADMIN gets today's permissions plus the 23 head office ones (17, plus tickets, sessions and returns in task 2.5, plus the three ERP pages in task 3.4), each role saved once. `HEAD_OFFICE_ADMIN_PERMISSIONS` equals the test's copy of the frontend list, without `read:admin-headoffice`.
  - Existing head office ADMIN: it receives the missing permissions once and keeps its others (also `read:admin-headoffice`); the next start saves nothing; RESPONSIBLE and POS_USER are untouched.
  - Stores: the 4 profiles seed exactly today's roles. With and without `headoffice.url`, an existing role is never saved or changed.
  - Task 1.5: with `headoffice.url`, ADMIN also gets `read:admin-holink-status` on the 4 profiles; a head office never does.
- `StoreServiceTest`: key generated and stored only as a hash; key check (good, bad, inactive store, unknown code, missing key) and its reason from `check` (an inactive store with a wrong key is `WRONG_KEY`); regenerate; code trimmed, uppercase, unique and final; `lastContact`, `appVersion` and the hash never written by the client (service and JSON); delete refused after a contact.
- `OnHeadOfficeConditionTest`: `StoreService`, `StoreAPI`, `StoreApiKeyFilter`, `HeadOfficePingAPI` and `HeadOfficeHeartbeatAPI` are registered on a head office (any case and spacing of `node.type`) and not on a store; an unknown value fails like at startup. The `/ho/**` chain is registered on both, with an optional filter, a head-office-only servlet registration and order 0. Uses a bare bean registry, no context started.
- `StoreApiKeyFilterTest`: good key (store principal, authority `HO_STORE`); wrong key, missing headers (none, one, blank: no store lookup), unknown store, inactive store: the same 401 and body, one WARN line with reason, code, remote address and path, never the key; control characters kept out of the log; paths outside `/ho/**` untouched even with a valid key; a user JWT alone refused, and dropped when a valid store key comes with it. Real `StoreService` over an in-memory repository, log captured with a Logback `ListAppender`.
- `HeadOfficePingAPITest`: code and server time format, the store not changed, the JSON has only `storeCode` and `serverTime`.
- `HeadOfficeHeartbeatAPITest` (task 1.4): `lastContact` and `appVersion` written by id through the two-column update; hash, code, name, kind, active and `updatedAt` unchanged; the detached principal (changed in memory) never saved; `lastContact` and `serverTime` the same instant; version trimmed, blank, empty, null or no body gives null, longer than 255 cut. Real `StoreService` over an in-memory repository.
- `OnHeadOfficeLinkConditionTest` (task 1.4): no URL, empty or blank URL gives false, a URL gives true; `HeadOfficeClient`, `HeadOfficeLinkStatus`, `HeartbeatJob`, `HeadOfficeLinkAPI` (1.5), `LinkJobScheduler`, `LinkJobService` and `LinkExchangeLog` (2.6) registered only with a URL and all carry the annotation. Bare bean registry.
- `HeadOfficeClientTest` (task 1.4): every line of the state table (200; 401; 402; 403, 404, 500, 503, 204, 302; HTML, broken JSON, empty body; connection refused, unknown host, timeout; `DEFAULT_LOCATION` null, empty, blank and unreadable with no call); both headers and the body on every call, the key trimmed; the store code read at each call; trailing slashes; the 5 s / 10 s timeouts of the own `RestTemplate`. Transport: Spring's `MockRestServiceServer` on a plain `RestTemplate`, so its own error handling is exercised.
- `HeartbeatJobTest` (task 1.4; was `HeadOfficeHeartbeatSchedulerTest`, a job since 2.6): code, first delay 15 s, default frequency; `PENDING` at start; a failure keeps the last success and its head office time; one INFO line and one exchange log row per state change (4 rows for 7 heartbeats: `SUCCESS` or `ERROR` with `<state>: <message>`, `UP`, 0 records), DEBUG and no row otherwise; run result `SUCCESS` `ONLINE` or `ERROR` with the state.
- `StoreStatusTest` (task 1.5): INACTIVE (also with a recent contact), NEVER, ONLINE up to and including the threshold, OFFLINE 1 ms after it, a contact in the future ONLINE, another threshold applied; the list item JSON is the store's JSON plus `status` and `secondsSinceContact`, never the hash; read by id.
- `HeadOfficeLinkAPITest` (task 1.5): `GET status` has exactly the 8 fields and never the key (also after a refusal); `POST check` before the thread is started makes no call; after it, the heartbeat runs on `ho-link-1` and the answer is the new state (ONLINE, then REFUSED with the last success kept); `DEFAULT_LOCATION` empty gives NOT_CONFIGURED and a null store code.
- `ApplicationModeOwnershipTest` (task 2.1): `headoffice.sales-push.from-date` accepted as `yyyy-MM-dd` (trimmed) or blank, refused otherwise with the key in the message, not checked without `headoffice.url`.
- `OnHeadOfficeSalesPushConditionTest` (task 2.1): false without the URL, and with the URL when the upstreams do not include the head office (standalone and ERP flags without `sales.upstream`, `ERP`, empty, franchise admin); true with an explicit `HEAD_OFFICE` (any case, alone or with `ERP`) and on franchise customer flags (derived); the sales copy beans registered only then, all carrying the annotation. Bare bean registry.
- `SalesCopyFinderTest` (task 2.1): the finished statuses of each type; a new finished ticket gives one `PENDING` row (number, date, no attempt); a ticket changed after it was sent is `PENDING` again (attempts and error reset, accepted hash kept, same row); parked and cancelled tickets are not found, a parked ticket completed later is; from-date ignores the day before and keeps the day itself, for every type; without it the whole history; a cycle with nothing new reads no document and touches no tracking row; the 30 s settle delay; a sent ticket cancelled later is found again; an `ERROR` row that changes is `PENDING` with attempts 0, a `PENDING` one is not rewritten; 1001 tickets read 500 per cycle, each once, with equal change times across page boundaries; returns and sessions (an `OPENED` session is read but not tracked); one failing type is reported, the others are searched and its cursor does not move. The store documents are an in-memory list read with the rules of the JPQL query; the query itself is checked at L2.
- `SalesCopyMapperTest` (task 2.2): every field of the ticket copy (header, promotion, customer, cashier, session, loyalty, invoice), lines and payments in store order whatever the input order, no ERP field; a walk-in ticket (no customer, member, promotion, cashier, lines or payments) and a member with only a first name; the return copy with its voucher (not its later use) and a simple return; the session copy with cashier, verifier and count lines (cash without a payment method), and a `CLOSED` session; in every copy no field named `id` or `...Id` and none of the entity ids; JSON dates as ISO strings, read back equal, a `storeCode` or `id` in the body ignored even by a strict mapper.
- `SalesCopyReceiverTest` (task 2.3): a repeated push creates one row with its lines and payments once; a changed ticket replaces its row's header, lines and payments (same row, first reception kept); two stores with the same sales number keep two rows and a push replaces only the sender's; in one batch, a missing number, a line without item code, an empty document, a payment without method and a missing date are each rejected with their reason, in order, while the others are saved, one transaction per document; a document refused by the database is rejected with the cause and the next ones are saved; the row references the store by id, never the principal object; empty and null batches; the reason cut to 500 characters; returns and sessions (repeat, replace, two stores, `TERMINATED` replacing `CLOSED` with its count lines). In-memory repositories and a counting transaction stub.
- `SalesCopyFinderTest` (step 2, item 1): a sent session reopened later (`OPENED`, closing date cleared) is found again; a ticket cancelled before it was finished is read at each change but never tracked.
- `SalesCopyRoundTripTest` (step 2, item 1): the real search and push talk through `MockRestServiceServer` to the real `SalesCopyReceiver`, all over in-memory tables. A ticket sent as `COMPLETED`, then cancelled, is sent again and the head office row becomes `CANCELLED` (one row, lines replaced); a parked ticket cancelled before being finished is never tracked nor sent; the next cycle sends nothing.
- `HeadOfficeSalesAPITest` (task 2.3): the three endpoints answer `{"results":[{documentNumber, accepted, message}]}`, one per document.
- `OnHeadOfficeConditionTest` (task 2.3): `SalesCopyReceiver` and `HeadOfficeSalesAPI` exist only on a head office; task 2.5: `ConsolidatedSalesService` and `ConsolidatedSalesAPI` too.
- `ConsolidatedSalesServiceTest` (task 2.5): ticket filters by store (unknown store: nothing), dates (a whole day, or from a time), number (contains, any case), status (`all` = any), session; newest first; store code and name on every row; paging (defaults, page 2 of 25, answer keys and order, size bounds, page below 0 refused); parsing (absent filters become non-null bounds, end of day at 23:59:59.9999999, bad date refused with its name); ticket row and detail with the store's field names, counts, lines and payments in order, 404; session totals from its own store only (finished tickets, simple and voucher returns), the store page's differences, count lines; return row with the returned ticket of the same store or only its number, voucher, lines; store options; home cards (finished tickets of today only, completed returns of today, zeros when empty). In-memory lists; the stubs apply the rules of the JPQL queries, which were translated with Hibernate during the task and are checked at L2.
- `ZZDataInitializerRolesTest` (task 2.5): the head office list now has 20 permissions (tickets, sessions, returns added).
- `QueryParameterBindingTest` (step 2): every JPQL `@Query` of `HoTicketRepository`, `HoReturnRepository`, `HoSessionRepository`, `LinkExchangeRepository` and `SalesCopyRepository` is parsed by Hibernate (SQL Server dialect, no database) and a value of each declared parameter type is checked against the type Hibernate infers, with the validator JPA applies at `setParameter`. Added after L2 found `(:storeId = 0 or ...)` typing the parameter Integer (the list answered 500 for a store filter); the queries use `0L`.
- `SalesPushServiceTest` (task 2.4): retry after a rejection (`ERROR` with the reason and one attempt, then `SENT` with two attempts and the accepted hash at the next cycle, then no request); head office unreachable, 401, 402, 503 and an HTML answer leave every tracking row exactly as it was (pending, rejected and changed rows), stop the cycle after one request and do not speed up the next one; one rejected document in a batch does not stop the others, and a document missing from the answer is `ERROR`; a copy equal to the accepted one is `SENT` without a request, a changed one is sent; a deleted document and a read failure are `ERROR` with an attempt while the rest is sent; batches of `batch-size`, oldest first, rejected after never tried, 2 per type per cycle with the types in turn, a rejected document not resent in the same cycle, a full batch speeding up the next cycle until caught up; rejected-only batches do not; the 20 s cycle bound; the hash (equal after a JSON round trip, different when a line changes); the counts. Real `HeadOfficeClient` over `MockRestServiceServer`, in-memory `hol_` tables.
- `SalesPushJobTest` (task 2.4; was `SalesPushSchedulerTest`, a job since 2.6): code, first delay 20 s, default frequency from the settings; a cycle that throws gives a WARN line and an `ERROR` run, no exception, no exchange row. The timing moved to `LinkJobSchedulerTest`.
- `HeadOfficeClientTest` (task 2.4): the push POSTs a JSON array (dates as ISO strings) to `/ho/sales/tickets`, `/returns`, `/sessions` with both headers and reads one result per document; 401, 402, 500, connection refused, an HTML answer, `{"results":null}` and an empty `DEFAULT_LOCATION` (no request) are not delivered and give no result. The heartbeat cases are unchanged on the shared `post` method.
- `HeadOfficeLinkAPITest` (task 2.4): the 11 fields in order; counts null without the push; with it the count per status (0 when none), and null when the count fails while the link fields are still answered.
- `ApplicationModeOwnershipTest` (task 2.4): an explicit `HEAD_OFFICE` upstream (alone or with `ERP`, any case) without `headoffice.url` is refused on standalone and ERP flags; `ERP`, empty, or with the URL accepted; the franchise customer profile (derived `HEAD_OFFICE`) still starts without the URL; a head office keeps its own message; `batch-size` 1 to 1000 and `interval-seconds` at least 1, not checked without the URL. Two step-0 tests that set `sales.upstream=HEAD_OFFICE` now also set the URL and key.
- `OnHeadOfficeSalesPushConditionTest` (task 2.4): `SalesPushService` and `SalesPushJob` added to the sales copy beans.
- `LinkJobSchedulerTest` (task 2.6): first run at the job's first delay, then its default frequency after the end of the previous run; a frequency saved from the page is used by the next run (and saved in `hol_job`; `null` back to the default; the other job unchanged); a run with more to do brings the next one 5 s later, then the frequency again; each run recorded (start, result, message, duration) in memory and `hol_job`; the log purged once at the first run, not at the second; a job that throws is an `ERROR` run with a WARN line and the usual next run; start: one thread `ho-link-1`, no run at once, one INFO line with the jobs; run now refused before the start, then on `ho-link-1` and recorded; after a run now with more to do the next run 5 s later, without, one frequency later (the other jobs untouched); reschedule after a change (next run one new frequency from now); views in order with the limits; jobs found by code without regard to case.
- `LinkJobServiceTest` (task 2.6): default frequency, a saved one read back at start, `null` resets; limits 10 s to 86,400 s (nothing saved outside); database down: defaults used, a run remembered in memory without throwing, a change refused, the table read once it can be.
- `LinkExchangeLogTest` (step 5): a failure repeated 5 cycles is one row (records kept), a new reason one more, another job its own episode; a run that works writes one `SUCCESS` row (0 records, the direction of the failure), then nothing; a later failure is written again; a batch row ends the episode without an extra row; a `WARNING` run counts as working. `SharedLoyaltyRoundTripTest` (step 5): head office stopped for 3 cycles of push and pull: one `ERROR` row each; back: their batch rows; stopped again: written again.
- `LinkExchangeLogTest` (task 2.6): a row's fields, the error cut to 1000, a write failure swallowed; purge of rows older than 30 days at the first call, not again within a day, a failure swallowed; the log page by job, result (`all`), dates (a day, from a time), newest first, paged, keys in order; a bad result or date refused.
- `SalesPushServiceTest` (task 2.6): with the push as a job over an in-memory log: a cycle with nothing to send writes no row (`nothing to send`); one row per batch that sent something (2 batches: records, `WARNING` with `T-2: <reason>`, then `SUCCESS`); not delivered gives one `ERROR` row with the state and message, a failed search one `ERROR` row with 0 records; a log that cannot be written does not break the push (documents `SENT`, run `SUCCESS`).
- `HeadOfficeLinkAPITest` (task 2.6): `GET jobs` (only the heartbeat without the push, fields in order); `PUT jobs/{code}/interval` saves (status shows it), `null` resets, 400 below 10 or not a number (nothing changed), 404 for a job this store does not have; `POST jobs/{code}/run` runs on `ho-link-1` and answers the job after the run (one exchange row on `PENDING -> ONLINE`), 404 unknown; `GET log` answers the page, 400 on a bad result or date.
- `ApplicationModeOwnershipTest` (task 2.6): `headoffice.log-retention-days` below 1 or not a whole number refused, `1` and ` 90 ` accepted, not checked without the URL.
- `ApplicationModeOwnershipTest` (task 3.1): an explicit `ownership.promotions=HEAD_OFFICE` (any case) without `headoffice.url` (absent or blank) refused on standalone and ERP flags; `LOCAL` without, `HEAD_OFFICE` with the URL accepted; the 4 profiles unchanged; a head office keeps its message; `headoffice.pull.interval-seconds` checked only with the URL. `explicitOwnerOverridesOneDomain` now sets the URL.
- `OnHeadOfficePullConditionTest` (task 3.1): no pull without the URL, with every domain local (standalone, ERP), with sales copies only, on a head office; pull with the URL and promotions owned by the head office (any case); `isOwnedByHeadOffice` per domain; `CopiesDownPuller` and `CopiesDownJob` registered only then and carry the annotation. Bare bean registry.
- `OnHeadOfficeConditionTest` (task 3.1): `CopiesDownFeed` and `HeadOfficeDownAPI` exist only on a head office.
- `CopiesDownFeedTest` (task 3.1): the cursor is the change number (blank first, sent back, a clock or a negative value refused, an absent cursor starts again); a change committed during a pull comes with the next one; a change numbered above the committed number is not read until it is committed; targets (every store, also a store created later; a list; a store outside the list receives nothing, not even a removal; an edit for another store brings nothing); targets changed (taken off: removal; added: record; back to all; from all to a list: removal for the others); deletions; pages (limit, `more`, cursor of the last code, last page at the horizon); a cursor above the horizon; limits and unknown domains; one change row per (code, store); the startup backfill. In-memory tables that apply the JPQL rules.
- `CopiesDownPullerTest` (task 3.1): the cursor saved exactly as received (`41`, then an opaque `v2:opaque/+=`) and read back unchanged by the head office (strict encoding); the same page applied twice changes nothing, also after a cursor that could not be saved; 401, 402, 503, connection refused, HTML, another domain and no cursor change nothing (no apply, cursor unchanged, one `ERROR` row) while the retries still run; `more` pulls the next page in the same cycle, 10 pages then the next cycle soon; a page that cannot be applied leaves the cursor; handler problems give `WARNING` with the first problem; local records set inactive give one row with how many; the job's code, first delay, frequency, no handler, a cycle that throws. Real `HeadOfficeClient` over `MockRestServiceServer`.
- `QueryParameterBindingTest` (task 3.1): `HoDownChangeRepository` and `HoDownSequenceRepository` added.
- `PromotionAPIGuardTest` (task 3.2): promotions owned by the head office: create, edit, deactivate and delete answer 409 for a local, a `LOCAL` and a `HEAD_OFFICE` promotion, nothing written, reads allowed; promotions local (rule fix): a promotion that came from the head office is edited, deactivated, written by a create with its id, locked once used and deleted like a local one, its origin kept; local promotions as before (create, edit, deactivate, usage lock, delete refusal, delete), the origin never read from JSON and kept on update; `isPromotionsOwnedByHeadOffice` only with the URL and the owner.
- `HoPromotionServiceTest` (task 3.3): real `PromotionService`, `HoPromotionService` and `CopiesDownFeed` over in-memory tables. Every store by default (and a store created later), an edit and a deactivation reach them; a list reaches only its stores and a store outside it receives nothing, also when the promotion is created with its list; targets changed (removal for the store taken off, record for the store added, same targets record nothing); deleted (removal for its stores, nothing for the others, target rows gone); code changed (old code removed, new one sent); the payload by codes (sorted group items, benefit item, no field named `id` or `...Id`, no item id); target requests (empty list, no body, unknown store, unknown promotion refused, nothing written; get with the stores sorted, list, create without targets = every store); usage count from the consolidated tickets and lines, the lock follows it; the startup backfill with an existing list.
- `PromotionDownHandlerTest` (task 3.3): copies built from head office promotions (other ids) through JSON. Every scope (ITEM, ITEM_FAMILY, ITEM_SUBFAMILY, ITEM_GROUP, ALL_ITEMS, CART, a cross-product benefit item) resolved to the store's records with every field and `origin=HEAD_OFFICE`; the same copy twice writes nothing, a changed one updates the same row; the normalisation kept (stray targets cleared) and the usage lock skipped; a local code not saved and reported; removal (unused deleted, used deactivated, local and unknown codes left alone, already inactive unchanged, targeted again updated and active); missing targets not saved and reported, a partial group saved with its items; local promotions set inactive once; unreadable records reported while the next ones are applied.
- `OnHeadOfficeConditionTest`, `OnHeadOfficePullConditionTest` (task 3.3): `HoPromotionService` and `HoPromotionTargetAPI` on a head office only; `PromotionDownHandler` only with promotions owned by the head office (another domain owned: the job exists, not this handler).
- `QueryParameterBindingTest` (task 3.3): `PromotionRepository` added (its JPQL queries; the native `countUsages` is skipped) and the two count queries of `HoTicketRepository`.
- `PromotionAllItemsScopeTest`: unchanged and green (its `PromotionService` has no head office hooks).
- `PromotionDownHandlerTest` (task 3.5): an item missing gives `WAITING` with the reason, a retry with the same outcome writes nothing, the item added: the next retry applies it with the store's item, an applied record is not retried; family, sub-family and benefit item missing give `WAITING`; a promotion the store has, now pointing to a missing item, becomes inactive (rest unchanged), the same answer again writes nothing, and it is active again once the item exists; ITEM_GROUP with no item `WAITING`, with some `APPLIED` and the missing codes as information; a code clash `ERROR` retried and applied once the local promotion is gone; the same answer twice writes no tracking row; a removal deletes the rows; the records of this cycle's pull are not retried in the same cycle.
- `DownRecordLogTest` (task 3.5): a row written only when something changed; reception time moves only with a new copy, status time only with a new status; a retry keeps the copy; texts cut to 1000; rows to retry by code; counts with every status; removal; a bad status refused.
- `HeadOfficeLinkAPITest` (task 3.5, paged 2026-10-08): `received` is the 12th and last field, null without a pull; with it the counts per domain; `GET received/{domain}`: only `ERROR` then `WAITING` by code (never `APPLIED`), its fields and answer shape, a second page, the status filter, 400 for a bad status and for `APPLIED`, 404 for a domain not pulled and on a store without pull. `DownRecordLogTest.listToCheck`: order, paging, defaults and maximum, counts, no payload. `DownRecordToCheckQueryTest`: the real query on Hibernate over H2, sorted and paged by the database, the payload never selected.
- `OnHeadOfficePullConditionTest`, `QueryParameterBindingTest` (task 3.5): `DownRecordLog` among the pull beans; `DownRecordRepository` added.
- `HeadOfficeHeartbeatAPITest` (task 3.6): owners and upstreams saved in the same update as the contact, read leniently (any case and spaces, an owner the domain does not allow and an unreadable value give null, an unknown domain key and unknown upstreams dropped, upstreams in enum order once); the JSON `ownership` and `salesUpstreams`, the columns hidden, nothing read back from a client; an empty list is `[]`; a heartbeat without the fields (older store, no body) makes the store unknown, also after a report; round trip from the real store client (`MockRestServiceServer`): the body carries what `GET /config` gives, a client without the mode sends the version only, byte for byte as before.
- `ConsolidatedSalesServiceTest`, `HoPromotionServiceTest` (task 3.6): `ownership` last in the store options; in the targets view, a store owning its promotions is accepted and shown, a store without a report is null.
- `HeadOfficeErpTest` (task 3.4): at each start the exports and the price import are disabled with no next run (the two exports seeded enabled, one enabled by hand later), imports untouched, the next start writes nothing, a database without ERP jobs is fine; through Spring AOP on test subclasses of the ERP runner and controller: the runner refuses each of the five jobs with a warning and runs the others; `GET admin/erp/jobs` leaves them out; run, enable, update and statistics of one of them answer 404 without reaching the controller; the others and an unknown id as before.
- `ErpReferenceLocationServiceTest` (task 3.4): none chosen (imported locations by code, blank setting = none); chosen by code in any case through the store's set-as-default, the view with name and responsibility center; blank and unknown codes refused, nothing changed; a `DEFAULT_LOCATION` not imported shows its code only.
- `HeadOfficeErpProfileTest` (task 3.4): the real `application-headoffice-dynamics-dev.properties` starts (head office, owners ERP, ERP, LOCAL, LOCAL, ERP, sales nowhere), same database and port as `headoffice-dev`, NAV settings equal to `dynamics-test` (the test instance), never the URL or host of `dynamics-dev` or `dynamics-prod`; the reference location beans only there; the export guard on both head office profiles, never on `dynamics-dev` or `standalone-dev`.
- `ZZDataInitializerRolesTest` (task 3.4): the head office list has 23 permissions (the three ERP pages added).
- `HoLoyaltyRegisterTest` (step 5): the member as held now, an alias card answering its surviving member, unknown and blank cards 404; an adjustment from a store refused without `canAdjustPoints` (nothing written), applied with it as an `ADJUSTED` row by `STORE:RS01 (cashier1)` with the reason, sent to every store, never below zero; delta 0, no reason, unknown card refused.
- `HoLoyaltyReportServiceTest` (step 5): an overspend listed once (the movement sent twice), newest first, with store code and name, card, member name, sale or return number, points asked and missing; the count and points; filters by store, text (name, sale number, return number), dates (from, a day), bad date and page refused, unknown store empty. `OnHeadOfficeConditionTest`, `QueryParameterBindingTest`, `ZZDataInitializerRolesTest`, `StoreServiceTest`, `HeadOfficeHeartbeatAPITest`: the report beans, its two queries, the 24th permission, `redeemRequiresOnline` (false by default, set and cleared, in the heartbeat answer as the 5th key).
- `HoLoyaltyRegisterTest` (step 4, head office side): cards `LYL-HO-000001` with their own sequence (a higher one followed, today's `LYL-000007` and a store's card ignored); the phone across the network at the head office (a store's card holds it); copies down to every store (the program with sorted tiers, then the member with function code and balance, no id); a program closed by a new one (old code removed, new one sent); the startup backfill (members and the active program, not a closed one); members up: new phone `CREATED` with the store's card, balance 0, `STORE:RS01`, the store's enrol date, known to another store; known phone `MERGED` (alias, surviving card and balance, no member row for the card; sent again: same answer, one alias); known card `EXISTS` with nothing written; rejected members with their reasons while the next is saved; movements: applied twice changes nothing (one ledger row, `already applied`), the same key from another store is another movement; a movement for an alias card goes to the surviving member; never below zero with the overspend in the row and the description; in order, each on its own (unknown card and unknown type rejected, the others applied); rights: a manual adjustment refused without `canAdjustPoints`, points given back after a return accepted, accepted with the right; an applied movement sends the member again with its balance; phone check (active card first, none, blank); member edit refused without `canEditMembers`, applied and sent with it, deactivation; phone unique across the network (409 text), 7 digits refused, unknown card, edit through an alias card. Real `LoyaltyService`, `HoLoyaltyService`, `HoLoyaltyReceiver` and `CopiesDownFeed` over in-memory tables (`support/InMemoryLoyalty`, `InMemoryDownTables`).
- Enrol switch (2026-10-04): `SharedLoyaltyRoundTripTest.strictEnrol` (head office stopped: 503 with the message and nothing created, earning and search go on; back: the enrol works; a 7-digit phone gets the 400 first), `LoyaltyAPINetworkTest` (the 503 body `{error}`), `StoreServiceTest` (off by default, set, kept when absent), `HeadOfficeHeartbeatAPITest` (6 keys, null read as false).
- `SharedLoyaltyRoundTripTest` (step 5): fresh balance online (the head office's 300 + our 20 not sent = 320, fresh, `refreshedAt`, the card fresh) and offline (this store's copy, fresh false with the reason, `canRedeem` true on a lenient store and false on a strict one; a card not sent yet: the unknown reason); strict store: spending refused with the message and nothing written, earning still works, allowed after a refresh, still at exactly 2 minutes, refused one second later, a refresh while offline does not help; lenient store (setting unknown, then false): spending with the head office stopped; adjustment from the store: 403 with the head office text without the right, with it applied there by `STORE:RS01 (cashier1)` and saved here with our movement not sent (160), no movement written here, card fresh, 503 when unreachable, equal after push and pull; returns: a sale spending 200 and earning 100, a partial then a full return: the head office balance and both totals equal the store's after each push, 300 at the end, no overspend, the six movements in order. Heartbeat setting kept through a failure.
- `LoyaltyAPINetworkTest` (step 5): an adjustment with the network bean goes through it (its 403 reaches the caller), delta 0 refused before the call.
- `SharedLoyaltyRoundTripTest` (step 4, store side end to end): the real store (`LoyaltyService` with `StoreLoyaltyHooks`, `StoreLoyaltyNetwork`, `LoyaltyPushService`, `CopiesDownPuller` with `LoyaltyDownHandler`, the real `HeadOfficeClient`) talks through `MockRestServiceServer` to the real head office (`HoLoyaltyReceiver`, `HoLoyaltyService`, `CopiesDownFeed`), each over its own in-memory tables with different ids; the head office can be stopped (connection refused) or lose an answer after applying it. Enrol online with a new phone (checked there, `LYL-RS01-000001` from `rs01`, sent by the job, created there; the next card `000002`); online with a known phone (today's message naming the network card, that member saved here with the store's own function, found by the search, no card created); offline (created here, a switched-off local card does not block the number, a second card for it refused here; the push while down changes nothing and writes an `ERROR` row; sent once back); upload then merge (local card deactivated, surviving card here at 300 + 100, our movement applied there to the surviving member in the same cycle, 400 after the pull); merge saved before our movement is applied (an answer lost: counted twice until sent again, applied once there, right after the next pull); a movement sent twice applied once (members first); a member rejected there: its movements wait, the others go; balance never backwards (another store's 30 + our 120 pulled before our push = 150; unchanged by the push; 150 after the pull; earned total too); never below zero (spent here and elsewhere: 0 there with an overspend of 80, 0 here); local members and program switched off at the first pull (kept, one `WARNING` row with 3, none at the next pull, their movements never sent, the head office program the active one); the program received is the only active one and earning uses it, a new program at the head office replaces it; member change refused without the right (403 with the head office text), applied there and here with it, deactivation; refusals when unreachable (503), for a local card (409), for a card not sent yet (409), for the phone of another network card (409 with the text); link page counts and lists (errors first, paging, bad kind or status refused); heartbeat rights kept through failures and older answers; the card sequence follows a higher card received, no store code 409.
- `LoyaltyAPINetworkTest` (step 4): with the network bean, program create, update, delete, deactivate and the manual adjustment answer 409 with nothing written; member edit, toggle and link pass the network refusal and its status; without it (loyalty `LOCAL`), `LYL-000001` with no origin, the program created and the adjustment applied as before.
- `OnHeadOfficePullConditionTest` (step 4): the 7 store loyalty beans exist only with the URL and `ownership.loyalty=HEAD_OFFICE` (each annotated with `LOYALTY`), the pull beans then too, not the promotions handler; none with loyalty local, without the URL, with promotions only, on a head office.
- `HeadOfficeLinkAPITest` (step 4): `loyalty` is the 13th and last field, null without shared loyalty. `QueryParameterBindingTest`: `LoyaltyMemberCopyRepository` and `LoyaltyMovementCopyRepository` JPQL bound.
- `LoyaltyCardNumbersTest` (step 4): prefixes, next number (other prefixes, today's format and a prefix that starts like another one ignored; past 999999), the LIKE escape; `LoyaltyLedger` signs, the zero floor and overspend, the totals.
- `ApplicationModeOwnershipTest` (step 4): an explicit `ownership.loyalty=HEAD_OFFICE` without the URL refused (standalone and ERP flags, blank URL), accepted with it; the 4 profiles keep loyalty `LOCAL`; `isLoyaltyOwnedByHeadOffice()`; a head office keeps its own message; `headoffice.loyalty-push.interval-seconds` checked only with the URL.
- `StoreServiceTest` (step 4): rights false by default, set on create and update, kept by a `PUT` without them, in the JSON; the code `HO` refused.
- `HeadOfficeHeartbeatAPITest` (step 4): the answer carries the rights (null row: false), read by an older store as the ping fields; `recordsContactById` now expects the four keys (intended change of the answer).
- `OnHeadOfficeConditionTest`, `QueryParameterBindingTest` (step 4): `HoLoyaltyService`, `HoLoyaltyReceiver`, `HeadOfficeLoyaltyAPI` on a head office only; `LoyaltyMemberRepository` and `LoyaltyProgramRepository` JPQL bound.
- `HoCatalogueServiceTest` (step 6): backfill of families, sub-families, items and barcodes for every store, by codes, one number each; no stock, cost, franchise, ERP or image field and no id; `TAX_STAMP` and its barcodes never sent; an item's save sends it and its barcodes, a barcode of an inactive item sent inactive; price per store (no list, a list with the item, a list without it, an empty list); a pack's active components sorted; code change refused for an item, family, sub-family, a barcode value change removes the old value, a code over 90 refused; a deleted item removed with its barcodes and its list lines; a data import of 1,203 codes recorded in chunks, blank and too long skipped; the next start adds nothing. `support/InMemoryCatalogue` holds the catalogue tables of one installation.
- `HoPriceListServiceTest` (step 6): a line created, changed, deleted reaches the stores on the list only with their price (same price: nothing); a list without a store sends nothing; a store's list change sends the old and new list's items to that store only; a used list cannot be deactivated or deleted, unused: deleted with its lines; code rules; lines all or none.
- `CopiesDownFeedTest` (step 6): the chunked backfill of 1,234 promotions (every store, lists, a store created later) and 777 loyalty records gives exactly the rows and numbers of one `recordChange` per record; the next start adds nothing; every code once in order through pages of 100.
- `StoreServiceTest`, `HeadOfficeHeartbeatAPITest`, `ZZDataInitializerRolesTest`, `QueryParameterBindingTest` (step 6): the two rights (false by default, kept when absent, in the heartbeat answer as the 7th and 8th keys), the list ignored by the generic `PUT` and refused without price lists; the 25th permission; `HoPriceListLineRepository`, `StoreRepository`, the item, family, sub-family, barcode and sales price repositories bound.
- `OnHeadOfficeCatalogueConditionTest` (step 6): store catalogue beans only on a store without an ERP, with the URL and an explicit `HEAD_OFFICE`; never on a franchise customer, with or without the URL (derived `HEAD_OFFICE`, the job without a catalogue handler as before); the startup refusals (no URL, franchise customer, franchise admin, ERP); head office catalogue and price lists only on a head office without an ERP.
- `CatalogueRoundTripTest` (step 6): the real head office feed to the real store handler and writer: created (codes resolved, origin, price, no stock); a local item of the same code taken over (stock, costs, image kept; other local items untouched); deactivated and deleted give inactive, never deleted, a local code untouched; a missing family waits and applies by itself; own price kept across a pull with the head office price beside, given back with one `WARNING` row when the right goes off; a barcode moved from a local item and an old `item.barcode` field cleared, one `WARNING` row, once; unchanged copies write nothing; price list; pack components.
- `StoreCatalogueGuardTest` (step 6): head office records consult-only; purchase right off (never received) and on (head office item in a purchase line refused, head office codes); rights saved and kept after a restart and through an older answer; own price rules; imports and sales prices; the status block and the startup count.
- `ItemAPICatalogueGuardTest` (step 6): the real `ItemAPI` with the guard (409 on edit, delete and pack flag of a head office item; create needs the right and a free code; own price endpoints) and without it (as before: own price 404, every item edited, own price and head office price kept on update).
- `HeartbeatJobTest` (step 6): the rights of an ONLINE answer saved, kept through a failure and an older answer. `AppConfigAPITest`: `catalogueFromHeadOffice` last, true only with the setting, false for a franchise customer with the URL. `HeadOfficeLinkAPITest`: `catalogue` is the 14th and last field. `ApplicationModeOwnershipTest`, `OnHeadOfficePullConditionTest`: an explicit catalogue `HEAD_OFFICE` is now checked (intended change).
- `ItemStockAdjustmentTest` (step 7A, decision 6): `adjust-stock` changes the quantity as before (one update) and writes one `ADJUSTMENT_IN` / `ADJUSTMENT_OUT` movement with the reason; refusals (delta 0 or missing, unknown item, ERP mode) write nothing.
- `HeadOfficeWarehouseTest` (task 7A.1): a purchase at a head office raises its stock with a `PURCHASE_RECEPTION` movement and the last costs, a stock adjustment writes its movement, neither records a CATALOGUE change; a head office with an ERP keeps its 403s (purchases, history, vendors, purchase invoices).
- `HoDeliveryServiceTest` (task 7A.2): drafts (lines numbered, snapshots, no number, no stock, nothing for the stores), every draft rule with its message, a store reporting another supply owner (409) or none (accepted), edit and delete of a draft and 409 once sent; validation (`BL-000001`, `SENT`, stock out once with one `DELIVERY_OUT` per line, one change row for its store only, a second validation 409 with nothing moved, the next number); stock not sufficient (409 listing each short item, all or nothing, no number used); `ALLOW_NEGATIVE_STOCK`; the copy by codes for its store only (C gets nothing, also when it asks for the code); the startup backfill; no CATALOGUE change; the list filters and paging. `support/InMemoryStock` (stock updates with the rules of the native queries, real `StockService` and `StockMovementService`), `headoffice/service/InMemoryDeliveries`.
- `SupplyRoundTripTest` (tasks 7A.3, 7A.4): the real head office and the real store B through `MockRestServiceServer` (`support/InMemoryReceivedDeliveries`): a BL reaches B only, lines resolved; B confirms 48 of 50 and B002 as sent (stock up once, two `DELIVERY_IN`), sent up, `RECEIVED` there with the quantities, the store's note and user, −2 shown, the head office stock unchanged by the reception; a second confirmation 409 with nothing moved; head office stopped (stock up at once, the confirmation `PENDING` with no attempt, one failure row for two cycles; back: `RECEIVED`); an answer lost after it was applied (sent again, accepted, nothing changes); an item not in B (its line waits, the confirmation goes up, the retry reports it, then its stock goes in once); a store's own item with the same code never used; more than sent (+2); reception rules; the head office receiver's rules (another store, unknown, no number, lines not matching, quantity missing, a line missing, same again accepted, other quantities rejected); the link counts and the list.
- `SupplyRoundTripTest` (task 7A.5): stock up: every item the first time (a null stock as 0, own items flagged, the store clock), then only the item that changed, nothing when nothing changed, a deleted item removed there and its row here; head office stopped: nothing marked, sent once back; the head office page (its items without the tax stamp, its stock and each store's, the stores with their last push, one store, search, an unknown store 400) and the stores' own items. `support/InMemoryNetworkStock`.
- `HoSupplyPriceServiceTest` (step 7B, part 1): PRICE_LIST mode (the supply list line, else the base price, else none, to the millime); PERCENT_OFF mode (the selling list line or base price minus the percentage, 409 without a percentage); base supply prices set, changed, deleted, all or none, the page without the tax stamp or services, never a change for a store; price list kinds (created, listed by kind, final, a supply line records nothing, assignment by kind both ways, a used supply list cannot be deleted); the store invoicing settings (create, update, kept when absent, blank cleared, limits); the lines of a supply list show the base supply price (null when none), a selling list the selling price. `support/InMemoryCatalogue` has `ho_item_supply_price`.
- `HoSupplyInvoiceServiceTest` (step 7B, part 2): grouped rhythm (preview writing nothing; two received BLs on the confirmed quantities at the supply price with each item's VAT, a line received 0 left out, totals to the millime, `FHO-2026-000001`, BLs `INVOICED`, buyer and seller copied, the `INV:` record for its store only, no id); every refusal with nothing written; a preview with an item without a supply price (its lines in place by BL, flagged, without a price, totals of the priced lines only, no flag in a priced line's JSON); rhythm `PER_BL` (invoiced at the confirmation; a missing price keeps the BL received with its reason and the confirmation accepted; then invoiced by hand; a store not invoiced untouched); the tax stamp off and on (`SUPPLY_INVOICE_TAX_STAMP_MILLIMES`, 1000 by default then 600, VAT 0; the till stamp setting not read); nothing received (409, also with the stamp and in the preview; left out of `/to-invoice`; `PER_BL` no invoice and no note); invoice dates (future and before the last invoice refused, the preview too); percentage mode; paid and unpaid, list filters, balances; one sequence per year. `headoffice/service/InMemoryInvoices`.
- `SupplyInvoiceRoundTripTest` (step 7B, part 3): the real head office and store B over the copies down: a per-BL invoice arrives once as a purchase invoice (vendor `HEAD_OFFICE` created once with the seller, origin `HEAD_OFFICE`, totals and lines copied, notes with the BL), the cost of the head office item (last costs, and the CMP of the BL received before), the BL numbered, pulled again from the start: nothing new; a second invoice with the tax stamp (the store's `TAX_STAMP` item, no cost); an item not here or only the store's own: a line without item, own cost kept, the tracking information; the head office vendor consult-only through `VendorAPI` (create with its code, update, delete, taking its code: 409; another vendor goes on); no purchase by hand on it (process-purchase, create, update, purchase invoice: 409; another vendor goes on). `OnHeadOfficeSupplyConditionTest`: `SupplyInvoiceWriter` and `SupplyVendorGuard` among the supply beans.
- `OnHeadOfficeSupplyConditionTest` (step 7A): the five store beans only on a store without an ERP, with the URL, the catalogue and an explicit supply from the head office; never with supply `LOCAL` or `ERP`, the catalogue alone, loyalty alone, the 4 profiles, a head office; never on a franchise customer, with or without the URL (its `FranchiseSupplyReceptionService` still registered); the startup refusals (no URL, franchise customer, franchise admin, ERP, no catalogue from the head office, a bad `headoffice.supply-push.interval-seconds` with the URL only); the receiver only on a head office without an ERP.
- `OnHeadOfficeCatalogueConditionTest`, `QueryParameterBindingTest`, `ZZDataInitializerRolesTest`, `AppConfigAPITest`, `HeadOfficeLinkAPITest` (step 7A): `HoDeliveryService`, `HoDeliveryAPI`, `HoNetworkStockService` and `HoNetworkStockAPI` on a head office without an ERP only; `HoDeliveryRepository`, `HoNumberSequenceRepository`, `ReceivedDeliveryRepository`, `StockCopyRepository`, `HoStoreStockRepository` bound (a `Boolean` sample added); 34 head office permissions, and a store whose goods come from the head office gets `read:admin-holink-deliveries` on a new database and at the next start of an existing one (only that one, saved once, then nothing); `/config` `supplyFromHeadOffice` last, true only with the setting, false for a franchise customer with the URL; the link status `supply` is the 15th and last field, null without the setting.
- Not covered by L1 (checked at L2 on the pair): the JPQL against SQL Server, the transaction timeouts, the real timer, the head office endpoints through the `/ho/**` chain. The JPQL and the entity mappings were translated with Hibernate (SQL Server 2012 dialect, no database) during the tasks.
- Frontend (task 1.5): eslint on the changed files; a Node script (not committed) for the route guard with and without the link, the `appConfig` mutation, getter and fetch (true, false, absent, failure), "x min ago" and the status badges, the wiring of the five points and the 75 i18n keys in en, fr and ar; a build with the eslint plugin skipped (the production build stops on four `console` statements that were already there before task 1.5, in `Home.vue`, `Login.vue` and `store/app-config/index.js`).
- Not covered by L1 (needs a started context): the chain wiring itself (store installation answers 401, a JWT is not read on `/ho/**`, other paths unchanged). Checked by the L2 table under "Store API". Also the real timer (first heartbeat after 15 s), timeouts on a real network and the bulk update on SQL Server: L2 table under "Connect a store".
- Frontend: no test runner; the guard, the home helper, the menu filter, the Network group and the Roles page filter are checked with a Node script during the task, and by L2.
- Frontend (task 1.6): eslint on the changed files and `npm run build` (the eslint plugin on), both clean. A Node script (not committed, 274 checks) loads the real router, with `.vue` files and the JWT module stubbed:
  - **Store:** the new router against the router of the previous commit. For 4 users × 16 configurations (standalone, pricing group, head office link, license) × 70 targets (4,480 navigations), the outcome is the same everywhere except the head office paths. `/headoffice/...` now goes home (a cashier then goes on to the POS) instead of the 404 page, and `/admin/headoffice/stores` is now the 404 page. Store route definitions and store menu entries are unchanged.
  - **Head office:** each store route goes to its twin or home, with params, query and hash kept. Common pages stay. Each head office route opens. Without the permission the user gets not-authorized. License blocked: the license screen, with the Licence twin still allowed. Not standalone: data import goes home. No cashier session check.
  - **Menu:** every route has one link, with the route's permission, in both menu shapes. The search entries, quick links and Roles groups are checked, and the frontend permission list equals the backend one.
  - **Also:** the i18n keys in en, fr and ar; the layout from `nodeType`, including a `/config` failure; the popup mixin (messages, skipped cases, listener removed); the wiring, with `LayoutVertical.vue` unchanged.

**L2 checks (task 1.6)** (the pair on this PC):

| Case | Head office (8081) | Store (8080) |
|---|---|---|
| Log in as admin | Menu on top: Home, Network, Catalogue, Customers & loyalty, Settings; home quick links to head office pages | Vertical menu exactly as before; no Network group |
| Each menu entry | Opens the page under `/headoffice/...` | — |
| Type a store URL, e.g. `/admin/customers?x=1`, `/pos/items`, `/admin/statistics` | `/headoffice/customers?x=1`; head office home; head office home | Store pages as before |
| Type `/headoffice/items` | Items without an ERP catalogue; Item cards (query kept, `search` as `q`) with one (Item cards step 3) | Store home |
| Type `/headoffice/nav-items?q=x` | Item cards searched on x (Item cards step 3) | Store home |
| Arabic | Menu mirrored, dropdowns open to the left | As before |
| Window below 1200 px | Burger opens the head office menu on the side | As before |
| Search bar | Only head office pages | As before |
| Roles page | Only the head office permissions, five groups | As before, no head office permission |
| An API error (e.g. save a duplicate) | Error popup shown | As before |
