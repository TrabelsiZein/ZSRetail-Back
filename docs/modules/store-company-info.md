# Company information sent to the stores (3.13.0)

A head office sets the company information of its stores once, for every store: the page "Informations société des magasins". The same
logic and the same machinery as the settings (`store-settings.md`): **no lock**, the last change wins. Hidden without
`companyinfo.enabled=true` in the head office's outside file. A store has no line to write.

## The fields

`core.companyinfo.CompanyField`, read by both sides.

| Sent, each on its own | Always the store's, never sent, refused if received |
|---|---|
| `companyName`*, `logoBase64`, `matriculeFiscal`*, `website`, `country`, `bankName`, `bankAccount`, `rib`, `invoiceFooterNote` | `address`, `city`, `postalCode`, `phone`, `fax`, `email` |

\* never sent empty: a ticket and an invoice need them. Another field sent empty is emptied in the stores.

The head office's **own** company information (`company_information` of its database, its page "Informations société", hidden with
`headoffice.supply.source=NONE`) is another thing: neither read nor written here.

## The rules

1. Nothing is set at the beginning: nothing is sent. There is no "unset" afterwards.
2. Fields saved together are sent together, to every store, within a heartbeat (3 minutes); a field with the value it already has is
   not sent. The store writes them in one transaction, with one event.
3. The store may change a field again on its own page and keeps its value until the head office's next change of **this** field, or
   "send again".
4. A store that was offline receives the last value of each field it missed; a new store every value set.
5. A store older than 3.13.0 ignores it and shows `TOO_OLD`. (A store on the WAR of the tag `v3.13.0`, built before this function, says
   3.13.0: it stays at `NOT_TOLD`.)
6. The head office offline: nothing changes for the store.

**Characters**: the columns of a store are `varchar`; a value with characters outside the Western code page (Arabic) would print as
question marks. The head office refuses it (`CHARACTERS_NOT_KEPT`).

## The logo

2 MB at most, a data URL. Never in a heartbeat, in the list or in the states: those have its **mark**, the first 16 characters of its
SHA-256. The image travels alone in its record of the copies down, once per change; the page reads it by `GET /logo`, once per mark.

## The head office

Tables (`db/3.13.0/update.sql`, section `ho-company-info`): `ho_company_info` (code, value or mark, logo, revision, when, who) and
`ho_company_info_report` (what each store last told).

API `/admin/headoffice/store-company-info` (404 without the switch). Rights, given to ADMIN with the switch only:
`read:admin-headoffice-store-company-info`, `write:admin-headoffice-store-company-info` (it reads too). Refusals `{error, code, params}`.

| Call | Answer |
|---|---|
| `GET /` | the nine: `{code, maxLength, required, set, value, changedAt, changedBy, stores: {different, refused, waiting}}` |
| `GET /logo` | `{value}`: the image, `""` without one |
| `PUT /` `{values: {code: value}}` | all of them, or none when one is refused; answers the list. 400 `REQUIRED`, `TOO_LONG` `{max}`, `NOT_AN_IMAGE`, `CHARACTERS_NOT_KEPT` `{characters}`, 404 `UNKNOWN_FIELD`, each with `{field}`; 403 `FORBIDDEN` |
| `POST /{code}/send-again` | the value once more to every store. 409 `NOT_SET` |
| `GET /stores` | the states, as the settings (`store-settings.md`) |

`GET /config` `storeCompanyInfoEnabled`: whether to show the page.

## The store

Copies down `COMPANY_INFO`, `CompanyInfoDownHandler` on `SentValuesDownHandler` (shared with the settings: revisions, what it tells, when it
pulls). Its own domain, not more settings: a 3.12.0 store would have refused an unknown setting and never asked for it again after its
upgrade. Heartbeat fields `companyInfo`, both ways, only with the switch on.

Event `COMPANY_INFO_RECEIVED`, "Informations société reçues du headoffice", old value → new value (the logo: "nouvelle image").

`GET /company-info/head-office-values`: `{code: value}` for the fields that are not the last value received; the store's page shows
them under the field.

**A page opened before a change arrived.** The store's page used to send its fifteen fields: saving the phone put the old name back.
`PUT /company-info` takes `fields`, the names the user changed: only these are written. Without it (an older page), all of them as before.

## What prints the new values

The tickets, the vouchers, the A4 invoices and the tickets X and Z drawn in the browser read the company information the application
keeps, loaded when it opens. A POS page **already open** needs no F5: since 3.13.0 the POS screen reads it again when it opens, which it does
after each sale, 5 minutes at least after the last reading (a logo weighs up to 2 MB). A page left on another screen keeps the old values
until the POS screen opens or the page is reloaded. The store name of the X and Z made by the server is read at each one.

## The screens

- **Head office, Paramètres > "Informations société des magasins"** (`headoffice/StoresCompanyInformation.vue`, `libs/ho-store-company-info.js`).
- **Head office, Stores page**: a badge in "Géré par le headoffice"; the store's detail lists its fields.
- **Store, Informations société**: "Valeur du headoffice : …" under a field that is different. Nothing is locked.

Checks: `tools/store-company-info-check.mjs`.
