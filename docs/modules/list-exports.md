# The Excel files of the headoffice lists (3.14.0)

A button "Exporter Excel" on a list of the headoffice: the file holds **every row of the page's filters**, not the page shown,
with the store always in the first two columns.

| List | Address | Right | State |
|---|---|---|---|
| Returns | `GET /admin/headoffice/returns/export` | `read:admin-headoffice-returns` | step 1, built |
| Tickets ("Tickets", "Tickets avec lignes") | | | step 2 |
| "Tickets avec lignes" of a store | | | step 3 |
| Network vouchers | | | step 4 |
| Sessions | | | step 5 |
| Store orders, Loyalty transactions, ERP invoices | | | step 6 |

## Rules

- **The back end gives the rows, the browser writes the file.** One request with the list's filters and no page, answered `{rows}`;
  the file is written by `libs/excel-export.js`, as the store's Tickets history.
- **50,000 rows in one file at most** (`core.utils.ExportLimit.MAX_ROWS`), counted before anything is read. Above it **no file**: 409
  `{error, code: EXPORT_TOO_MANY_ROWS, params: {total, max}}`, and the page says how many rows the filters give. A file cut without a
  word would be read as the whole list. Written in about 10 s in Node on a development PC; the page does not answer meanwhile.
- **The right is the page's**, no new one. `HoListExportAPI` checks it itself: 403 `RIGHT_MISSING`. The addresses also have their line in
  `api-rights.txt`, in their own block, so `ApiRightsGuard` stands in front of them: a read is guarded **only when it has a line there**,
  every other read passes as before. `ApiRightsListTest` fails on a line whose address is gone.
- **What the page hides is not in the file.** The stores' copies hold no cost.
- A code or a number of a document is text in the file (its zeros stay), an amount a number to the millime, a date an Excel date.

## The returns

`HoReturnsExport`: a count, the returns in one query with the list's own filters (`HoReturnRepository.LIST_FILTERS`, shared with the
list), then the dates of their original tickets by blocks of 1,000 numbers.

- Columns: store code and name, n°, date, type, status, amount, original ticket and its date, voucher (n°, amount, expiry), cashier,
  session, new ticket of an exchange, amount given up by the customer, notes. An optional column only when a row fills it.
- **"Magasin du ticket d'origine"** only when a ticket of another store was returned: two stores may have the same ticket number, and the
  date is then that store's ticket's.
- The date of the original ticket is empty when its copy has not arrived.

## Adding a list

1. Back end: a service that calls `ExportLimit.check` with the count before it reads, with the filters of the list; an address in
   `HoListExportAPI` with the page's right; its line in the block of `api-rights.txt`.
2. Front: its columns in `libs/list-exports.js`, their labels in `admin.listExports.cols`, the mixin `libs/list-export-mixin.js`
   (`exportList`, `exporting`) and `<excel-export-button>` in the page's `extra-actions`: disabled with a spinner while the file is prepared.

Tests: `HoReturnsExportTest` (H2, the real queries), `ApiRightsGuardTest`, `ApiRightsListTest`; front `tools/list-exports-check.mjs`.
