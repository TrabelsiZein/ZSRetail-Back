# The Excel files of the lists (3.14.0)

A button "Exporter Excel" on a list of the headoffice: the file holds **every row of the page's filters**, not the page shown,
with the store always in the first two columns. The store's own Tickets page has the file "Tickets avec lignes" too.

| List | Address | Right | State |
|---|---|---|---|
| Returns | `GET /admin/headoffice/returns/export` | `read:admin-headoffice-returns` | step 1, built |
| Returns with lines | `GET /admin/headoffice/returns/lines/export` | the same | step 2, built |
| Tickets | `GET /admin/headoffice/tickets/export` | `read:admin-headoffice-tickets` | step 2, built |
| Tickets with lines | `GET /admin/headoffice/tickets/lines/export` | the same | step 2, built |
| Tickets with lines, of a store | `GET /sales-header/history/lines/export` | `read:tickets-history` | step 3, built |
| Network vouchers, and their uses | `GET /admin/headoffice/vouchers/export` | `read:admin-headoffice-vouchers` | step 4, built |
| Sessions | `GET /admin/headoffice/sessions/export` | `read:admin-headoffice-sessions` | step 5, built |
| Store orders, Loyalty transactions, ERP invoices | | | step 6 |

## Rules

- **The back end gives the rows, the browser writes the file.** One request with the list's filters and no page, answered `{rows}`;
  the file is written by `libs/excel-export.js`, as the store's Tickets history.
- **50,000 rows in one file at most** (`core.utils.ExportLimit.MAX_ROWS`), counted before anything is read. Above it **no file**: 409
  `{error, code: EXPORT_TOO_MANY_ROWS, params: {total, max}}`, and the page says how many rows the filters give. A file cut without a
  word would be read as the whole list. Written in 10 to 15 s in Node on a development PC; the page does not answer meanwhile.
- **The right is the page's**, no new one. `HoListExportAPI` checks it itself: 403 `RIGHT_MISSING`. The addresses also have their line in
  `api-rights.txt`, in their own block, so `ApiRightsGuard` stands in front of them: a read is guarded **only when it has a line there**,
  every other read passes as before. `ApiRightsListTest` fails on a line whose address is gone.
- **What the page hides is not in the file.** The stores' copies hold no cost; in a store the cost is sent only with the margins right.
- A code or a number of a document is text in the file (its zeros stay), an amount a number to the millime, a date an Excel date.

## The files with the lines

The button of Tickets and of Returns is a menu of two files: "Tickets" / "Tickets avec lignes", "Retours" / "Retours avec lignes".
A file with the lines has **one sheet, one row per item line, its document repeated on the left**.

- **The limit counts the item lines**, not the documents.
- **A document without lines has one row**, its item columns empty, and counts for one. The count of the rows is the count of the file.
- **A line of quantity 0** is a row like the others, quantity 0 and totals 0. The sale saves one beside the free line when every piece of
  a line is free: the file has the two rows, as the sheet "Lignes" of a store's export. It adds nothing to a sum. The printed receipt and
  the details popup (`articleLines`) leave the first one out.
- **The fiscal stamp is a line of its own** in the copies (`TAX_STAMP`), so a row of its own: there once, never repeated.
- **The document's own amounts are not repeated**: neither its total, payments, voucher nor its discount on the whole ticket. So the sum of
  the lines' totals is more than the ticket's total when the ticket has a discount of its own or paid with loyalty points; both are in "Tickets".
- The item's name is the line's, as the store sent it. The variant, the family and the sub-family are those of the headoffice's item with
  that code **today** (`ExportItemRow.fill`, by blocks of 1,000 codes): the copies do not carry them. Empty for a code it does not know.

## The tickets

`HoTicketsExport`, with the list's own filters (`HoTicketRepository.LIST_FILTERS`, and `CONVENTION_FILTER` before them when a convention is
chosen, for its index).

- "Tickets": store code and name, n°, date, status, cashier, session, customer, loyalty card, convention, HT, VAT, discount of the ticket,
  loyalty reduction, total, **one column per payment method** the tickets use, paid, change, points, invoice n°, return n° of an exchange,
  notes. Two payments of one method are added. A method is told by its code; two methods with one name have their code in the title.
- "Tickets avec lignes": store, n°, date, status, cashier, session, customer; item code, item and variant, family, sub-family, seller,
  quantity, unit prices, discount (%, amount, where it comes from, promotion), VAT, totals.
- **HT and VAT are the ticket's as the store sent them.** For a ticket with a discount of its own, HT + VAT is the total since 3.1.0, and the
  total before that discount on an older ticket.

## The tickets of a store

The button "Exporter Excel" of `TicketsHistory.vue` is a menu of two files, both with the list's own filters
(`SalesHeaderService.ticketsHistorySpec`, the POS machine, the convention).

- **"Tickets" is the file of before, unchanged** (3.1.2, `docs/admin-pages.md`): its two sheets Tickets and Lignes, the newest 20,000 tickets
  with a warning beyond. `GET /sales-header/history/export`.
- **"Tickets avec lignes"** (`TicketsHistoryExport.lines`, answered `{rows, withCost}`): the columns of the headoffice's file without the
  store, and at the end **the unit cost only with `read:admin-margins`**: without it the cost is not in the answer. `SalesHeaderAPI` checks
  the page's right itself: 403 `RIGHT_MISSING`.
- The rules of the files with the lines are the same: the limit counts the rows, a ticket without lines has one, the fiscal stamp and a line
  of quantity 0 are rows, the ticket's own amounts are not repeated. The variant and the families are the item's, by its id.
- A filter on a family keeps **the whole tickets** that hold one of its items, as the list: their other lines are in the file.
- Read: two counts (the lines; the tickets without any), the tickets in one query, their lines by blocks of 1,000 tickets, the sellers.

## The returns

`HoReturnsExport`: a count, the returns in one query with the list's own filters (`HoReturnRepository.LIST_FILTERS`, shared with the
list), then the dates of their original tickets by blocks of 1,000 numbers.

- Columns: store code and name, n°, date, type, status, amount, original ticket and its date, voucher (n°, amount, expiry), cashier,
  session, new ticket of an exchange, amount given up by the customer, notes. An optional column only when a row fills it.
- **"Magasin du ticket d'origine"** only when a ticket of another store was returned: two stores may have the same ticket number, and the
  date is then that store's ticket's.
- The date of the original ticket is empty when its copy has not arrived.
- "Retours avec lignes": the return (store, n°, date, type, status, original ticket and its store, cashier, session), then the item, its seller,
  quantity, unit prices, totals and the line's note. The copies of the returns carry no VAT rate nor discount by line.

## The sessions

`ConsolidatedSalesService.sessionsExport`: **the list's own rows** (`sessionRow`), for every session of its filters
(`HoSessionRepository.LIST_FILTERS`, shared with the list).

- Columns: store code and name, n°, cashier, status, opened, closed, opening cash, number and total of the sales, number and total of the
  returns, the cashier's count, the responsible's count, their two differences, finally closed by and on, notes (only when a row has one).
- **Each of them is on the page for the same user**, in the list or in the details a click opens. The list shows one difference (the
  responsible's, else the cashier's), the file both. What else the back end sends (date received, returns in cash) is not in the file.
- The amounts of a session not finally closed are in the file **as on the page**: the headoffice hides them from nobody (open point,
  `docs/roadmap/open-points.md`). If the page hides them one day, this address must too.
- A difference is empty when nothing is counted, and when the store did not send the expected values of its scanned tickets. It cannot be
  found again from the other columns alone: cash movements, returns in cash, scanned tickets and exchange credits are in it.
- Read: a count, the sessions, then **each total in one query for all of them** (sales, exchange credits, returns, scanned tickets), not by
  blocks: no index starts with the session number, so each block would read the whole tickets table again.

## The network's vouchers

One file, two sheets (`HoNetworkVouchers.export`): **the page's own rows**, each with its uses, for every voucher of the filters. The button
is on the tab "Bons" only, not on "Réservations non confirmées".

- "Bons": issuing store, voucher n°, return n°, date, expiry, amount, used outside the headoffice, on hold, confirmed, rest, status.
  "Abandonné par le client" and "Dépassé de" only when a row fills them.
- **"Utilisé hors headoffice"** is the page's "Utilisé": what the issuing store took without the headoffice. Empty, not 0, when the store has
  not told it (the page says "inconnu"); the rest then counts it as 0, as on the page.
- **"Abandonné par le client" is not written on the page**, which only takes it off the rest: without it the file's rest could not be found again.
- "Utilisations": one row per use, as the page shows them under a voucher: the voucher and its issuing store first (two stores may have the
  same number), then the store that took it, its ticket, the amount, the dates and the status. **The issuing store's own uses are there
  too** when they went through the headoffice: they are part of "Réservé" and "Confirmé".
- The limit counts each sheet on its own. Read: two counts, the vouchers in one query, their uses by blocks of 1,000 vouchers.

## Adding a list

1. Back end: a service that calls `ExportLimit.check` with the count before it reads, with the filters of the list; an address in
   `HoListExportAPI` with the page's right; its line in the block of `api-rights.txt`.
2. Front: its columns in `libs/list-exports.js`, their labels in `admin.listExports.cols`, the mixin `libs/list-export-mixin.js`
   (`exportList`, `exporting`) and `<excel-export-button>` in the page's `extra-actions` (`choices`: a menu of files): disabled with a spinner while the file is prepared.

Tests: `HoReturnsExportTest`, `HoTicketsExportTest`, `HoVouchersExportTest`, `HoSessionsExportTest`, `TicketsHistoryExportTest` (H2, the real queries), `TicketLinesExportAPITest`, `ApiRightsGuardTest`, `ApiRightsListTest`; front `tools/list-exports-check.mjs`.
