# Frontend Notes

- **3.13.0, a list inside a tab: `AdminListPage` with `embedded`**, not a table and a pagination of its own. It gives the lists' card
  "Filtres" (slot `filters`, `active-filters-count`, `clear-filters`) and footer ("Lignes par page", "Affichage a–b sur N", the page
  numbers), without the banner and without a second margin. Used by the tab Rôles, the tabs Magasins of "Utilisateurs des magasins" and of
  the Sellers page, and the three histories of the headoffice (`PaymentMethodHistory.vue`, filtered and paged by the server). A list's
  `perPage` is one of the footer's sizes (5, 10, 20, 50, 100): another value leaves "Lignes par page" empty (the users of the stores, the
  sellers and the lines of an inventory count had 25: 10 now).
- **3.13.0, the landing page: one rule** (`src/navigation/landing-rule.js`, read by `getHomeRouteForLoggedInUser` of
  `src/auth/utils.js`). The page a signed-in person arrives on, for the login, every redirect of the router's guard, the
  button of the page "Accès non autorisé", the logo and every link to the home ("/" and the home's name go through the
  guard):
  1. the till for a cashier role and in till mode (a store only), as before;
  2. else the home page when the person holds its right: `read:home` on a store, `read:admin-headoffice-home` on a
     headoffice. The store's route `home` asks `read:home` since 3.13.0 (it opened without it); the seeded roles
     ADMIN and RESPONSIBLE hold it, POS_USER is a cashier role and never lands there;
  3. else the first page of the menu, in the menu's order, that the person may open and that this installation shows:
     the menu's own filters (`shownStoreMenuRoutes`, then the settings pages of the user dropdown,
     `shownStoreUserMenuRoutes`; `headOfficeMenu()` on a headoffice), then the router's own answer for the page's right;
  4. else no page: `misc-not-authorized`, which then says that the role gives no page and to ask an administrator
     (`notAuthorized.noPage`), with "Se déconnecter" (during a "Gestion" visit: "Retour à la caisse", never a logout).
  Before, a headoffice user without the home right landed on the refusal page, whose button led back to it. During a
  "Gestion" visit the person is the visitor: without the home right the visit opens their first page, in the layout
  that has the strip and "Retour à la caisse".
  **No redirect loop**: the guard never sends a person to the page it is refusing (`notALoop`: the refusal page
  instead, which redirects nowhere), in the global guard and in the head office routes' own guards.
  `tools/router-guard-check.mjs` runs the real router: the home right or not, one page, no page, a store and a
  headoffice, a cashier role, till mode, a visit, a first page hidden by the configuration; every move fails after 25
  redirects; and for every page of every menu (3 kinds of store, 3 of headoffice), a role with that page alone lands on
  a page that opens.
  Known and left as it is: about forty store routes still ask no right themselves (`tickets-history`,
  `admin-customers`, ...): the menu hides them, an address typed by hand opens them.
- `ReceiptTemplate.vue`, `Payment.vue`, `ReturnProducts.vue`: unified barcode generation using `JsBarcode`; async print flows.
- Admin views: Returns, Locations, General Setup (with guarded editing), Item Families, Item Subfamilies; consistent pagination UI (per-page selector + "Showing X–Y of Z").
- Navigation (`src/navigation/vertical/index.js`) cleaned to avoid duplicate keys; new menu entries added for recent admin pages.
- ERP Jobs view now shows a compact table (no checkpoint columns) with row-click modal that surfaces full job details plus a modal "Run Now" button (with progress indicator) instead of inline buttons.
- New `ErpCommunications.vue` admin page lists ERP communication logs with search, status/operation filters, date range picker, pagination, and a detail modal for payloads.
- Item Barcodes admin view switched to a paginated table (server-driven search/filter/per-page) with expandable barcode details, mirroring the Locations view layout and offering "Has Barcode" filter options.
- POS cashier experience: `ItemSelection.vue` now tuned for kiosk usage—alphabetically sorted families/subfamilies, compact responsive cards, two-row max action panel, on-screen keyboard, and TND-only pricing with VAT-inclusive formatting throughout the cart.
- **Line-Level Discounts**: `ItemSelection.vue` now supports applying discounts to individual cart items. Users can apply discounts as a percentage or fixed amount via a modal dialog. Discounts are applied to totals including VAT, and all calculations (subtotal, tax, total) account for discounts correctly. Discount percentage is formatted to 3 decimal places (e.g., "78.463%"). Discount badge and chip display in cart items.
- **Internationalization (i18n)**: Comprehensive translation support added for all POS pages. All hardcoded strings replaced with translation keys using Vue i18n. Supported languages: English (en), Arabic (ar), French (fr). Translation files located in `src/libs/i18n/locales/`. RTL support for Arabic with proper styling adjustments. Language switcher added to login page. All pages fully translated including: Login, Open Session, Item Selection, Payment, Return Products, Customer Management, Tickets History, Returns Management, Item Barcodes, Item Families, Item Subfamilies, Session History.
- **2.2.2, POS grid**: `ItemSelection.vue` reads its families and sub-families from the POS endpoints (`/item-family/pos`, `/item-sub-family/pos/by-family/{id}`), which leave out the empty ones when the store settings "Hide empty families / sub-families in the POS screen" are on; a family's items without sub-family get one extra tile, or the family opens directly on them when it has no sub-family tile. See `modules/general-setup.md`, "POS screen: empty families and sub-families".
- **3.1.0, Till levels** (ZEN, step 2, 2026-10-22): the grid of `ItemSelection.vue` is one list of levels from
  `GET /config` (`appConfig/itemCategories`, `itemSections`): `[category] family subFamily [section]` → items
  (`src/libs/till-levels.js`, `LEVELS`: each level's calls, icon, labels, order, picture kind; `levelsFor`). State: `trail`
  (the tile opened at each level, the breadcrumb), `tiles` (the open level's), `items`, `currentView` (`tiles` /
  `items`), `opensOnItems`, `levelCache` (tiles per depth and parent), `itemCache`; methods `loadLevel`, `showChildren`,
  `openTile`, `openTrailAt` (a chip; the chip of a tile of items does nothing), `navigateBack` (pops the trail),
  `openSearchHit`. **Fall-through** at every level, one tile at the end only when it holds something: "Sans catégorie"
  (opens the familles of no catégorie, `GET /item-family/pos?withoutCategory=true`), "Sans famille"
  (`/item/pos/without-family?category=`), "Sans sous-famille" (2.2.2), "Sans section" (`/item/pos/without-section/{id}`);
  a tile whose only tile is its items' fall-through opens straight on them (2.2.2's family rule, now for a catégorie
  without famille and a sous-famille without section too). Orders: catégories as the families (display order, then
  name), sections as the sub-families (name). **Search**: groups Catégories, Familles, Sous-familles, Sections, Articles
  (the two new ones only with their level); a level hit shows the names above it ("Vêtements › Homme › Chemise",
  `hitPlace`: the server's `path` less the hit; without it a sub-family's family, as before) and opens where it lives
  from its path (`stepsByLevel`: a famille of no catégorie under "Sans catégorie"; a level above is the tile of its list
  when read, else the path's step). **Without both flags** (EMTOP, Happyness) the levels are `[family, subFamily]` with
  the calls, orders, tiles, breadcrumb and search of 2.2.2 / 3.1.0 (`tools/till-levels-check.mjs` compares the orders with
  the old code). Back end: `modules/head-office.md`, "Till levels catégorie and section".
- **3.1.0, Classification column** (2026-10-23): every items page shows the item's levels in one "Classification"
  column, in hierarchy order catégorie › famille › sous-famille › section, the empty levels left out, each level by its
  name with its code as tooltip (the code alone without a name): Items (store, and head office without ERP), ERP items,
  Item cards and the item card's band, Barcodes, Print labels, and the Sections page's path (Items by point de stock: retired in 3.1.1).
  One helper, `src/libs/item-classification.js` (`classificationSteps` reads the list DTOs' flat fields and the item
  entity's `itemFamily` / `itemSubFamily`; `loadLevelNames` reads `/item-category` and `/item-section` once for the rows
  that carry only the codes, only when `appConfig/itemCategories` / `itemSections` are on), and one cell,
  `components/admin/ItemClassification.vue`. **Filters** (Item cards, Network stock): catégorie, famille, sous-famille,
  section in that order; catégorie and section only with the level (`levelFilters`: the `/config` flag, as the menus, and
  choices on the page); a catégorie narrows the families, a family the sub-families (none before a family, as before), the
  nearest chosen level the sections (`narrowedOptions`, the choices' `parentCode` / `parentId`); a parent changed clears
  what no longer fits (`fittingChoices`). The other pages keep their family / sub-family filters (their APIs filter on no
  catégorie or section). **Item form**: Classification block Type, [Catégorie], Famille, Sous-famille, [Section], the two
  new ones read only and only with their level (no longer in the Variant block); the same in the details of Items by
  point de stock; the item card's Details tab lists the four levels in order. The item's free-text field `category` is
  labelled "Catégorie (texte libre)" (form, point de stock details, data import) so it is not taken for the level.
  **Without catégories and sections** (EMTOP, Happyness): famille › sous-famille with the names of before, the same
  filters, no extra call. Checked by `tools/item-classification-check.mjs`.
- **3.1.0, free pieces only when scanned** (decision of 2026-10-12, `modules/promotion.md`): a cart line's quantity is all
  its pieces, the free ones of a "buy N get M" included; `freeQuantity` comes from the back end, `paidQuantity`
  (`libs/quantity.js`) counts the amounts and the payment's line quantity (paid pieces, the free ones as
  `freeQuantity`, as before). "N free" badge, struck full price, "N free (included)", hint "N more piece(s) free"; a
  cross-product's free pieces go on Y's own line (no line added, a hint when Y is missing); a recalled pending or table
  ticket asks each line's price again (`libs/free-pieces.js`); the split bill refuses a line with free pieces.
- **3.1.0, POS search over the whole catalogue** (2026-10-13): the search box of `ItemSelection.vue` no longer filters
  the tiles on screen (families, sub-families or the open sub-family's items). From 2 characters (a watcher on
  `searchQuery`, so the on-screen keyboard counts too), 250 ms after the last keystroke, it asks `GET /item/pos/search?q=`
  and the grid shows, whatever level is open, the families found, then the sub-families found (their family's name
  under the tile), then the items, each with its place ("Family › Sub-family", `itemPlace`); a family opens as from
  the families, a sub-family opens on its items with its family in the breadcrumb (`openSearchHit` since the till levels;
  Back: that family), an item goes to the cart as a grid item; an answer to an older text is dropped (`searchSeq`). The letters
  matching the search are coloured in names and codes (`libs/search-text.js`, `highlightParts`: every word, accents and
  case ignored as the server compares; plain text spans, never HTML). Each group of the results has a full-row header
  with its count ("Families (1)", `pos.itemSelection.search.groups`). Every tile that opens (family, sub-family, items
  without sub-family), in the grid and in the results, shows a folder icon, a chevron in its corner (mirrored in Arabic)
  and a light purple tint, so a cashier never takes it for an item (which shows its price). While searching, the
  breadcrumb is dimmed and a "🔍 text ✕" chip follows it (a click clears the search).
- **3.13.0, the back end does not answer** (`libs/server-page.js`): when `GET /config` fails at a start or a sign-in, `appConfig/serverAnswered`
  is false and the router sends a signed-in user to `/server-unreachable?to=<page>`, before every other rule; "Réessayer" reads the
  configuration again and loads that page. The licence page is for a licence the server itself says missing or expired.
- **3.13.0, the variants grouped by article** (`POS_GROUP_VARIANTS`, off by default): one tile per article and a window of its variants;
  off, the same tiles and requests as below. `modules/pos-variants.md`.
- **3.1.0, item tiles** (grid and search alike): the name is read first (larger, bold, up to 3 lines, since similar
  items differ at the end of their names; the full name as the tile's tooltip), no blank line kept under a short name,
  the price at the bottom (prices line up in a row). Without a picture, a small grey package mark instead of the large
  blue icon; with "Show images in the POS" off, no picture place at all. Compact view: 3 lines too. Tiles are never
  narrower than 140 px on a till screen (fewer columns at 1024 or 800 px, names read in full; phones keep 120 px). An
  item already in the cart shows its quantity in the tile's corner ("×2", `cartQuantities`). A name with its variant
  ("name — size / colour / choice", `hasVariantLabel`) takes up to 6 lines: the variants of an item differ at the end.
  A tile in clearance (ZEN, `clearanceShown`): the struck public price and the "Soldé" badge on a line of their own
  (they wrap, the badge cut with "…" if need be), the price sold under them; all inside the tile at 140 and 120 px.
- **3.1.0, payment page (`Payment.vue`), fixes**: the payments typed are kept while the cashier picks a customer (the
  Customer button opens another page): `savePaymentDraft` puts them in the store (`pos.paymentDraft`), and
  `restorePaymentDraft` takes them back once when the page opens again on the same cart (items and quantities; a
  customer's prices may change the amounts), else cash as before. A payment card left blank (a method tapped by mistake:
  no amount, nothing typed) is ignored (`filledPaymentCards`), neither blocking "Process payment" nor sent. While
  "Process payment" is greyed, its tooltip says why (`paymentBlockedReason`: no payment, "x TND still to pay",
  change without cash, or "Method: field is missing", `cardProblem` holding the former rules). On a small till the
  customer's name ends in "…" (≤1024 px). Payment
  methods: a total only when the method holds an amount, shorter rows, the cash limit line only when there is a limit,
  and a "more below" arrow while methods are hidden under the list (a tap scrolls). The method highlighted follows the
  selected card (also after a card is removed). Texts: "Cash limit", "Discount on the whole ticket" (fr "Remise sur
  tout le ticket"), the English labels of the cheque fields (they were French with broken accents), the amount's
  placeholder in the store's decimals (`amountDecimals`).
- **3.1.0, payment page, faster for the cashier**: the details header shows the number needed now, large
  (`balanceDisplay`: "To pay" in red, "Change" in green, or "Paid"); a "Ticket (n)" button (ticket row) opens the recap of
  what is being paid (each line, its paid pieces, the free ones apart, its amount, the ticket total), read only. Each
  line's amounts come from one method, `lineAmountsInclVat`, also used by "Process payment" and "Save as pending" (the
  same lines as before, moved). "Exact amount" (last row of the keypad, `addExactCash`) adds what is left to pay to the
  cash received, on the cash card (created when there is none); banknote buttons (+10, +20, +50) were tried and dropped
  (Zein, 2026-10-13). A new card of any other method than cash and return voucher starts with what is left to pay
  (`prefilled`): the first keypad key replaces it, and on a keyboard it is selected so typing replaces it. The keypad
  is the card terminal's (3 columns, 1 2 3 on top; the keys were already in that order, 4 columns read 1 2 3 4), with
  C (clears the field being typed: the amount, or a cheque's number) and "Exact amount" on its last row.
  "Total after discount" only when a discount lowered the ticket (`hasTicketReduction`). The top bar's remaining amount
  is green at 0 (half a millime of float noise showed 0.000 in red).
- **3.1.0, payment page layout** (decided with Zein, 2026-10-13): the screen follows the sale. Top bar: Back and "Save as
  pending" (the two ways out without paying, away from "Process payment"), the totals on the right. The ticket row (the
  former promo code row): the customer as a chip (a tap opens the customer page; the payments typed are kept), the
  loyalty member, Discount, the split bill (table ticket), the promo code, "Ticket (n)" at the end. Under it, the
  methods, the payment cards (the amount typed in large) and the keypad: a full-height column right of the cards from
  1200 px (keys filling it), under them on a smaller till, with "Process payment" at its end (under the keys on a wide
  till, a tall button right of them on a small one; keys kept ~68 px wide or more). No bottom bar any more. The two
  headers (payment methods, payment details) are the same height, their lines meeting. The keypad looks like a card
  terminal's: white keys with a slight bottom edge on a light panel (they sink when pressed), the special keys tinted
  (delete amber with its icon, C red, "Exact amount" green), "Process payment" the one solid colour. On a wide till the
  balance is the keypad's screen, above its keys ("To pay" / "Change" / "Paid", large), instead of the details header;
  the keys follow the screen's height (64 px at 720, 74 at 768, 90 from ~850) so everything fits the column.
- **3.1.0, pending tickets window** (`ItemSelection.vue`, decided with Zein, 2026-10-13): a compact list, newest first,
  one scroll (the window's), no footer: per ticket its number, time and "x min ago", table or customer (not the
  passenger customer), "n article(s): the first two names", the total including VAT in large, "Continue", and apart
  (gap, separator, outlined) the ✕ that cancels it. A tap opens its lines at prices including VAT, as the till shows
  them (`pendingLineInclVat`, `pendingUnitInclVat`; until 3.0 the lines showed prices excluding VAT). A search over
  number, customer, table, article name or code and total ("160" finds 160.000; `matchesWords` of
  `libs/search-text.js`), with the count. "Delete" is "Cancel ticket" everywhere, since it is: the ticket becomes
  CANCELLED and stays in the history (confirmation: "Keep" / "Cancel ticket"). After "Continue", a chip in the cart
  header ("Pending ticket HS…", the number only on a small till) while it is worked on (`pos.pendingTicketNumber`,
  cleared with `pendingTicketId`; none on a table ticket, which has its own sign). The "Pending tickets" button is
  greyed while none waits (not hidden: the other buttons keep their places; 3.9.1: hidden then where the store turned the
  pending tickets off, `modules/pending-tickets.md`); the tickets are per cashier session, so
  the count is never stale. 3.1.1: "Continue" reads back the ticket's header discount (the "Remise" row) only when it is
  not the cart's offer: holding a ticket, the server saves that offer as its header discount (`discountSource`
  PROMOTION, sent by `/sales-header/pending-sales`), and the cart pass works it out again in the "Promo" row; it was
  shown twice (counted once in the Total and at the payment, which rebuilds its summary).
- **3.1.0, close session window** (`ItemSelection.vue`, decided with Zein, 2026-10-13): pending tickets are said first
  (a banner with "See the pending tickets"; "Close session" greyed meanwhile), not after the counting. Every active
  method is a row with its amount (`fillCloseCountLines`, `closeCountMethods`: the payment page's order). No "Fond de
  caisse" row any more (a row without method, counted as cash by the server, not listed on the closing ticket): the
  cash row is the whole drawer, and says so under it with the float declared at opening ("Tout le tiroir, fond de
  caisse de 20.000 TND compris", `openingFloat` from the current session, `cashMethodId`: the `CLIENT_ESPECES` method;
  not shown at 0). The window closes by Cancel only: no closing on a click beside it, on Escape, no header cross (asked
  by Zein: a stray click lost the counting). The cashier fills what was
  counted (Tab goes down the rows), a filled row is tinted; only the rows with an amount are sent (`countedLines`), none
  negative to close (3.1.0 asked at least one; since 3.6.0 every amount at 0 closes after a confirmation, "Tous les
  montants comptés sont à 0. Clôturer la session quand même ?", the button enabled once the rows are there, the cash
  row sent at 0, `closeRequestLines`; the server checks the difference as for any count). The rows are made before the window shows (methods loaded on the button), the
  cursor in the first (`autofocus`). The total counted is in the footer, left of the buttons; notes on one line; 640
  px, fits a 768 px till without scrolling. The amounts the POS expects are never shown (blind count; the server
  compares, the cash difference check). The request is the same (one line per method counted). A first version (a
  cash line and "+ method" buttons) was dropped for this one.
  **EMTOP's "typing in the close session window writes nothing, until it is closed and opened again"**: the cash
  difference popup, closed over the window, could stay in the page as an invisible layer on top (its closing never
  finished: "transitioning", `display: block`, z-index 1041), taking the cashier's clicks; seen with
  `elementFromPoint` on the amount field. The popup is now rendered with `v-if` (removed from the page as soon as it
  closes), so no layer can stay, whatever the transition; tested: 5 runs, the "force close" path (badge cancelled),
  and real typing after "Close" of the popup. The exact trigger stays unproven (intermittent; a background browser tab
  also stops transitions, which muddied the tests).
- **3.1.0, returns screen** (`ReturnProducts.vue`, decided with Zein, 2026-10-13): one screen on a 1366 x 768 or 1024 x
  768 till (it was 2.2 screens tall). No ticket yet: a white card in the middle of the screen with the ticket field,
  large and focused, and the three steps (scan, quantities, process). A ticket loaded: one top row, title, ticket field
  (a scan, then Enter; after a load or a refusal its text is selected, so the next scan replaces it), back. The ticket on one line of chips (number, date, customer,
  cashier, discount, total). The lines on the left, the return panel on the right, always in view (sticky): the type
  as two buttons (return voucher, the default; cash refund only with simple returns enabled), pieces returned, the
  amounts (goods, ticket discount, points share only when one of them lowers the refund), the voucher amount or the
  cash to refund, "Process the return". Under 992 px the panel is under the lines, compact and pinned to the bottom of
  the screen. The table: left / sold in one column, the price incl. VAT (and the line's discount; no HT nor VAT
  lines), the quantity with - / + / "All" (still typed, decimals as the store allows; empty at load, "0" as
  placeholder), the refund ("—" while nothing returned); "Return all" above, and "Clear" beside it (every quantity
  emptied). A refused quantity is said in a few
  words under its box (the whole sentence in the tooltip and the toast). The RFID button reads "RFID", as on the till.
  Fixes: a badge scanned for a return was kept for every later return made without leaving the screen (now one badge
  per return); the screen stayed filled 2 s after a return with its button active (a second click sent it again):
  emptied at once, then back to the till (Zein, 2026-10-13; after the voucher's print window is written, its receipt
  being built by this screen); the return was sent with the field's number, not the ticket loaded; the server's English refusals
  (ticket not found, too old, not completed, simple return off, quantity above what is left) are said in the screen's
  language (`serverErrorText`).
- **3.1.0, the till's top rows**: the barcode field and the search share the row equally (one row down to 800 px, the
  RFID button between them). Back, the breadcrumb, the search chip and the view toggle stay on one line: long names end
  in "…" (`chip-text`) and, under 1200 px, the toggle shows its icon only (its name as tooltip). The grid view
  (compact or comfort) is remembered by the browser of each till (`localStorage` key `zsretail.pos.compactView`;
  storage blocked: not remembered). **Enter in the search box** adds the item of the whole barcode or code typed (the
  server's `exactId`), else the only item found, then clears the box and keeps the focus there for the next code;
  several items and none exact: nothing. Enter waits for the last keystroke's watcher and asks the server when the
  results on screen answer an older text (`searchAnsweredFor`), so a scanner's fast Enter is never lost. Under 2 characters, the
  X button, Esc or any navigation (which clears the box): the level that was open. More than 30 matches: the first 30
  and "type more words" (`pos.itemSelection.search.more`). One placeholder for every level
  (`searchPlaceholders.catalogue`; the per-level ones are gone). Server side: `backend.md`.
- **3.1.1, the scan field keeps the focus** (`ItemSelection.vue`, 2026-10-31): the scan field is where the focus lives on
  the till. A press on anything but a field the cashier types in (a button, a tile, a chip, a ticket line, an empty
  place, a toast) never takes the focus (a document `mousedown` listener, capture phase, `preventDefault`; the click
  still runs) and gives it back to the scan field (`onTillMouseDown`). The focus leaves it only for a field typed in
  (search, quantity, promo code: `isTypingField`) or a popup, and comes back when that field is left for nowhere
  (`onTillFocusOut`: Enter in a quantity box, a field turned disabled), when a popup closes (`bv::modal::hidden`), when
  the scan field is free again after a lookup (watcher on `barcodeScanning`) and after a promo code is accepted (a
  refused one stays in its box). Before: after a tap on "+" the next scan was lost and the scanner's Enter pressed "+"
  again. Left as they were: the search box's Enter (a scan there still adds the exact item and keeps the focus there),
  the on-screen keyboard and its toggle (`.floating-keyboard`, `.keyboard-btn-col`), and the refocus after a scan, an
  RFID read and a held ticket taken back.
- **3.1.1, the collapsible catalogue** (`ItemSelection.vue`, 2026-10-31, layout only: the ticket lines and the totals
  unchanged). A top row over the whole width, in both states: the catalogue's button (`.catalogue-toggle`, a `GridIcon`
  for the tiles, light while hidden, solid primary while shown, `.catalogue-toggle--on`; `tabindex="-1"`, and
  `onTillMouseDown` keeps the focus off it), then the
  scan field, the RFID button, the search and the keyboard button (the same fields, moved out of the catalogue). Under
  it `.pos-content` is one CSS grid with named areas. **Catalogue shown** (as before, 2/3 and 1/3): the ticker
  (`info`) and the catalogue (`catalogue`: the path and the tiles) over the action bar (`actions`) on the left, the
  ticket (`lines`) over its totals (`summary`) on the right, the totals beside the action bar. **Catalogue hidden**
  (`.pos-content--ticket`; the catalogue kept mounted with `v-show`, so its levels, cache and in-cart badges stay): the
  ticket on the left over the whole height, a right rail as wide as the ticket column of before, filled from top to
  bottom (asked by Zein: no free place, no margins): one quiet line in place of the ticker, one row on every till
  (`.till-info`, `tillInfo`: the client, the session, the session's ticket count as a pill, the cashier; small, each
  one's label as its tooltip; a narrow rail cuts the values with "…", the client first, the count never; the client in
  primary bold when the ticket has a customer of its own, `customerChosen`), the totals taking the free height (larger;
  in the rail only, above the total: "Vous économisez" `ticketSavings`, on each line its reference, the struck public
  price of a clearance else the full price of all its pieces, less what it costs after its discount, then the cart's
  offer, shown only when the lines save something (`ticketLineSavings`: the offer alone is its "Promo" row already); "Points fidélité +n pts" `loyaltyPointsPreview` with a member on the ticket, the sale's rule in
  `@/libs/loyalty-points` on the total shown, before points spent at the payment; the program from `/loyalty/config`
  read once when a member is attached; the ticket count from `GET /cashier-session/current/ticket-count` read once when
  the screen opens catalogue hidden: it reopens after each payment;
  the detail rows share it, a dashed line under each; the total last on a light green band, its amount at 2rem), the
  action buttons three a row (a shorter last row stretched: loyalty and admin shown or not, never a hole), Paiement last
  over the whole width under the total; their heights follow the screen's (`clamp` on `vh`: 48 to 58 px, Paiement 56 to
  70 px), so a 730 px high window shows the totals without a scroll. The ticker shows only with the catalogue. Under 768 px the grid is off and the boxes stack as before (ticker, catalogue, action bar,
  ticket, totals). Measured with two-row lines: 1366 x 768, 6 lines shown and 9 hidden (7 before); 1024 x 768, 5 and 9
  (6 before); the top row costs one line when the catalogue is shown. **Which state**: the till's choice
  (`localStorage` `zsretail.pos.catalogueOpen`, written by the icon), else General Setup `POS_CATALOGUE_VISIBLE`
  (`appConfig.posCatalogueVisible`, default no); table management always shows it and hides the icon
  (`catalogueToggleShown`). See `modules/general-setup.md`.
- **3.1.1, one-row ticket lines** (`ItemSelection.vue`, 2026-10-31, catalogue hidden only, 768 px and wider; the open
  view keeps its two-row lines). The ticket is wide there: each line is one row of about 45 px (70 to 90 before): its
  number in the scan order (`cart.length - index`, `.cart-item-number`), the name and its badges, the unit price with
  VAT (`.cart-item-unit`, the public price struck on a clearance; no column under 1200 px), the quantity (32 px buttons),
  the line total (one 120 px column, so the columns stay aligned; a discount: the full amount small above), % and
  remove. The header and the controls lend their parts to the line's grid (`display: contents`): no handler moved, a
  tap on the name still opens the prices. A second row only when there is something to say: the line's offer
  (`.cart-item-offer`, `showPromotionRow`), the prices opened, the free pieces still to scan. The newest line (on top)
  carries a violet bar (`.cart-item--latest`) instead of opening its prices: in this view a scan opens no line (the
  `cart.length` watcher and the mount); alternate rows shaded. Measured: 1366 x 730, 14 lines (7 with two-row lines);
  1024 x 768, 14 (6 before 3.1.1).
- **2.2.2, step 4**: the till's quantity box is a text box in both modes; with "Allow decimal quantities" off a decimal ("0,2", "0.5") is refused with a message and the box shows the line's quantity again (a number box read "0,2" as 2). General Setup: on a store linked to a head office, `DEFAULT_LOCATION` is labelled "Store code" with a help text (`SetupField` prop `help`). `public/index.html`: `translate="no"` and `<meta name="google" content="notranslate">`.
- **3.4.0, event log step 4**: `logEvent(code, fields)` (`src/services/eventLog.js`) queues a till event in localStorage (`src/libs/event-queue.js`: one key per event, the browser's install and its own numbers, cap 5,000 dropping Step then Notable, never an Alert) and a silent sender (own axios instance, every 5 s, 50 at a time, Alerts first) posts them to `POST /event-log/batch`; nothing when `eventLogEnabled` is off. The gestures call it from step 5. Proof: `node tools/event-queue-check.mjs`. `docs/modules/event-log.md`, "Step 4".
- **3.4.0, event log step 5**: one call beside each till gesture (`src/services/tillEvents.js`: cart lines, quantities, deletions, emptying, discounts, a pending ticket taken back, reprints, X / Z and session tickets, logouts), the cart's ID kept by the pos store (`src/libs/till-cart.js`, sent as `cartId`), a cart left at a logout and a cart lost on a reload. `logEvent` writes after the gesture. Proof: `node tools/till-cart-check.mjs`. `docs/modules/event-log.md`, "Step 5".
- **3.6.0, dates in the screen's language** (2026-11-28): a date field is `<date-field>` (`src/components/inputs/DateField.vue`,
  registered globally; `src/libs/date-field.js`), never `<b-form-input type="date">`, whose day / month order follows
  Chrome's language, not the screen's. A drop-in: `v-model` on 'yyyy-MM-dd' ('' for none), `input` then `change` on a day
  picked or cleared (never for a value the screen sets), `min` / `max` / `size` / `state` / `disabled` / `id`;
  `required` (always a day: no clear button), `placeholder`, `decade-nav` (ten-year jumps: a birth date). The calendar
  and the written day in fr / en-GB / ar-TN, dd/MM/yyyy. `tools/date-fields-check.mjs` fails on a browser date field
  outside its `NATIVE_LEFT` list (none) and on a `b-form-datepicker` used directly (only the unused `BcFormField.vue`).
  The day is typed (dd/mm/yyyy, Arabic digits read; a day that does not exist or out of min / max said under the field,
  nothing sent) or picked in the calendar (the field's button). `touch`: the POS variant (the payment screen's due date:
  44 px days; the screen's `data-*`, `@focus`, `@blur`, `@click` go to the text input, so the till keypad's path is
  unchanged). `clear-label`: the clear button's words.
- **3.6.0, conventions step 2, F1: "Réservée à" on the promotion form** (`PromotionsManagement.vue`,
  `libs/promotion-convention.js`; the rules: `modules/conventions.md`, "The front (step 2, part F1)"). The form is a
  modal of the Promotions page; another page opens it by address: `/admin/promotions?promotion=<id>` (that promotion)
  or `?promotion=new`, with `&convention=<id>` (a new one reserved to it, and the page goes back to that convention's
  Promotions tab once the form is closed; the address is cleared on arrival). The field follows
  `conventionFieldShown` (module on, conventions made here, not a head office); whatever it shows, `buildPayload`
  sends `conventionId` (`conventionIdToSend`): the API takes the whole promotion, so a field left out would make a
  reserved promotion public. A coded refusal of the page shows `data.error` (its sentence), not the answer object.
- **3.6.0, promotions "Dupliquer"** (`modules/promotion.md`, "Dupliquer"): the promotion form's empty state and its load
  from a promotion live in `libs/promotion-form.js` (`emptyPromotionForm`, `promotionFormOf`, `searchTextsOf`), used by
  the edit and by the duplicate (`duplicatePromotion` → `duplicateFormOf`). A new field of the form goes into
  `emptyPromotionForm` and `promotionFormOf`; `tools/promotions-check.mjs` fails otherwise, and fails if the duplicate
  drops it.
- **3.11.0, loyalty points used by amount** (`Payment.vue`, `libs/loyalty-amount.js`, `tools/loyalty-amount-check.mjs`;
  `modules/loyalty.md`): the cashier types the amount to take off; the points are rounded up to the whole point and the
  field shows what they really take off; balance, minimum and maximum in money and in points, "Tout utiliser" fills the
  maximum; the sale still sends points. At 100 % the points may pay the whole ticket (its stamp apart) and the sale goes
  with `payments: []`; a ticket that is no whole number of points takes one last point, the deduction limited to the
  ticket. Points above what the ticket allows after a change are said, to be removed.
- **3.11.0, cash counted by notes and coins** (`modules/cash-count.md`): the setting and the list in General setup
  ("Caisse et clôture", `CashDenominationsEditor.vue`, `libs/cash-count.js`, `appConfig` `cashCountInput` /
  `cashDenominations`); one grid `components/pos/CashCountGrid.vue` in the cashier's closing (`ItemSelection.vue`), the
  passation's counts (`DrawerCount.vue`, read from `GET /config` when it opens) and the responsible's clôture
  (`SessionDetailsModal.vue`); its total is the cash, its detail goes as `cashCountDetail`. The saved detail, read-only:
  `CashCountDetail.vue` in the session's details and in `SessionCashiers.vue`. Mode Total: the screens of before.
  `tools/cash-count-check.mjs`, `tools/final-closing-check.mjs`. The clôture of an empty drawer allows 0 (shown 0.000).
- **3.11.0, loyalty card numbers automatic** (`LoyaltyProgramManagement.vue` section "Cartes", `LoyaltyMembersManagement.vue`,
  the till's enrolment in `ItemSelection.vue`, `libs/loyalty-card-number.js`, `tools/loyalty-card-number-check.mjs`): with
  `cardNumberAutomatic` the card field is hidden in each creation and edit form and nothing is sent; each form reads
  `GET /loyalty/config` again when it opens; a refusal `LOYALTY_CARD_AUTOMATIC` is said and drops the field.
- **3.11.0, filters of the promotions list** (`PromotionsManagement.vue`, `libs/promotion-list-filters.js`,
  `tools/promotion-list-filters-check.mjs`; `modules/promotion.md`, "The filters of the list"): every filter is a
  parameter of `GET /promotion/paginated` (`search`, `type` apart from the search, `state`, `from` / `to`, `scope`,
  `convention`, `clearance`, `requiresCode`, `storeId` at a head office, `itemId` from the item lookup), never applied to
  the page loaded; each change goes back to the first page; an older answer never replaces a newer one.
- **3.11.0, other payment methods shown at the count** (`modules/cash-sessions.md`, "System amounts shown at the count";
  `libs/system-amounts.js`, `tools/system-amounts-check.mjs`): the method form's "Afficher le montant système au comptage"
  (`PaymentMethodsManagement.vue`, hidden on cash, `CASH_ALWAYS_BLIND` said); the cashier's closing prefills the ticked
  methods from `GET /cashier-session/current/system-amounts`, still editable, a prefilled row put to 0 sent at 0; cash
  never prefilled. At the passation the holder's own count shows them read-only (`DrawerCount.vue`), nothing sent.
- **3.11.0, the promotions of an item** (`modules/promotion.md`, "The promotions of an item"): read for one item on
  request only. One list, `components/promotions/ItemPromotionsList.vue` (status, reason and `beatenByCode` at a store,
  stores at a head office), the labels in `libs/item-promotions.js` (the 19 reasons, statuses and states in fr / en / ar;
  `UNEXPLAINED` shows "Non appliquée" alone); `tools/item-promotions-check.mjs`. Store item card (`StoreItemCard.vue`,
  `libs/item-card.js`): a "Promotions" tab, `GET /price-calculate/explain/{id}`; opened from a head office's Articles page
  the same tab lists them with their stores. Head office item card (`ItemCatalogueCard.vue`): a "Promotions" tab,
  `GET /admin/headoffice/promotions/of-item`, never "applied". Till (`ItemSelection.vue`): a tag button on each cart line
  and item tile (not on a pack), `components/pos/ItemPromotionsPopup.vue` read on the click with the price call's body
  (`POST /price-calculate/explain`): a cart line with its quantity, a tile with its cart line or one piece beside the cart.
- **3.12.0, settings sent to the stores** (`modules/store-settings.md`, "The screens"): the tabs and fields of General setup are one component
  (`general-setup/GeneralSetupTabs.vue`, declared in `libs/general-setup.js`) for a store's page and the head office's "Réglages des magasins"
  (`headoffice/StoresGeneralSetup.vue`). The till sends the fiscal stamp it shows (`libs/tax-stamp.js`), read when a ticket starts.
- **3.12.0, payment methods managed from the head office** (`modules/payment-methods-head-office.md`, "The screens"): one page for a head
  office, a store that follows it (consulted only) and a store that decides itself (as before); `AdminListPage` has a slot `top` under
  the banner and `list-shown` (false: another tab of the page is shown).
