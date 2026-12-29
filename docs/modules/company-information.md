# Company Information

**Status**: ✅ Complete

**Overview:**
- Dedicated `company_information` DB table (singleton — always exactly one row, `id=1`) storing all company/store profile data used on printed documents.
- Replaces the previously hardcoded `receiptBranding.js` static file.
- Admin-only PUT endpoint; public GET endpoint (loaded at startup alongside `GET /config`).
- 3.13.0: a head office may send nine of its fields to its stores (`store-company-info.md`); `PUT /company-info` writes only the `fields` named
  when the page names them.

### Database — New Table

**`company_information`** (singleton, id=1 always):
- `company_name`, `logo_base64` (TEXT/LOB — base64 data-URL), `matricule_fiscal`
- `address`, `city`, `postal_code`, `country`
- `phone`, `fax`, `email`, `website`
- `bank_name`, `bank_account`, `rib`
- `invoice_footer_note`
- Standard audit fields from `_BaseEntity`

### Backend — New Files
- **`model/CompanyInformation.java`** — Entity extending `_BaseEntity`
- **`dto/CompanyInformationDTO.java`** — flat DTO (all fields as Strings)
- **`repository/CompanyInformationRepository.java`** — standard JpaRepository
- **`service/CompanyInformationService.java`** — `get()`, `update()`, `ensureExists()`. Always operates on `id=1`; `ensureExists()` called by `ZZDataInitializer` on startup.
- **`controller/CompanyInformationAPI.java`** — `GET /company-info` (public) + `PUT /company-info` (since 3.1.2 behind the page's permission, 403 otherwise: `write:admin-company-information` on a store, `read:admin-headoffice-company-information` on a head office; ADMIN gets them at every start)
- **`db/migration/013_add_company_information.sql`** — creates table + inserts default row

### Backend — Modified Files
- **`SecurityConfig.java`** — Added `/company-info` to `permitAll()` list
- **`ZZDataInitializer.java`** — Injects `CompanyInformationService`, calls `companyInformationService.ensureExists()` on startup

### Frontend — New Files
- **`src/views/admin/CompanyInformation.vue`** — Admin page with 6 sections (Identity, Logo, Address, Contact, Banking, Documents). Logo upload: drag & drop or click, 2 MB limit, stores as base64. Save button calls `PUT /company-info` and refreshes the Vuex store. Reset button reverts to last loaded state. Since 3.1.2 both show only to a user who may save (`libs/company-information.js`, the server's rule), as does the link of the "information empty" warning on the dashboard and General Setup: a responsible reads the warning and no longer fills in the company name. The licence card it held moved to its own page in 2.3.0 (`licensing.md`). On a head office whose stores' invoices come from the ERP (`headoffice.supply.source=ERP`) the page is hidden (menu, guard, Roles page: `meta.ownSupply`); a head office that makes its own invoices keeps it (`HoSupplyInvoiceService` reads the seller from it); a store always has it.

### Frontend — Modified Files
- **`src/store/app-config/index.js`** — Added `companyInfo` state object, `UPDATE_COMPANY_INFO` mutation, `companyInfo` getter, `fetchCompanyInfo` action (`GET /company-info`)
- **`src/main.js`** — Calls `store.dispatch('appConfig/fetchCompanyInfo')` at startup (after `fetchAppConfig`)
- **`src/components/ReceiptTemplate.vue`** — Replaced `receiptBranding.js` import with `mapGetters({ companyInfo: 'appConfig/companyInfo' })`. Computed properties `storeName`, `storeLogoUrl`, `receiptAddress`, `receiptPhone`, `receiptEmail`, `receiptMatriculeFiscal`, `receiptFooterNote` now read from store. Header shows address/phone/email/MF below company name. Footer company info block is now dynamic (was hardcoded). Removed `receiptBranding.js` dependency entirely.
- **`src/navigation/vertical/index.js`** — Added `admin.companyInformationMenu` entry (`BriefcaseIcon`) under Administration group (3.2.0: in the user dropdown, `navigation/vertical/user-menu.js`)
- **`src/router/index.js`** — Added route `/admin/company-information`, behind `read:admin-company-information` since 3.1.2 (`meta.resource`; before, open by URL to any logged user)
- **`src/views/Login.vue`** — Added `admin-company-information` read+write abilities to ADMIN role
- **`src/libs/i18n/locales/en.json` / `fr.json` / `ar.json`** — Added `admin.companyInformationMenu` and `admin.companyInformation.*` keys (title, subtitle, save, sections, all field labels/placeholders/hints, success/error messages)

### Key Design Decisions
- **Single-row enforcement**: Service always uses `SINGLETON_ID = 1L`; no POST/DELETE endpoints; row seeded on first startup
- **Logo as base64**: Stored as a `TEXT`/`@Lob` column; no filesystem or separate image endpoint needed; works directly as `<img :src="...">` in Vue
- **Public GET**: Loaded without auth at startup so company info is available even before login
- **Immediate store refresh after save**: After a successful PUT, `fetchCompanyInfo` is dispatched so all open print templates see updated data without page reload

## Sale ticket (2.2.2)

**Retired.** Since 3.5.0 these settings are the ticket templates' (`modules/ticket-templates.md`; the 3.5.0 script
carried them), and `db/3.6.0/update.sql` drops the five columns. The table below is the history of 2.2.2 to 3.4.0.

Block "Sale ticket" of the Company Information page, five nullable columns of `company_information` (null = the ticket of
2.2.1; added by `db/2.2.2/update.sql`, as Hibernate would at the first start; `varchar` like the other text columns, so
Arabic text is not kept, as for the invoice footer note). Each store has its own; nothing travels to or from the head office.

| Field (column) | Default (null) | Sale ticket / duplicate | Return voucher | Warranty |
|---|---|---|---|---|
| Print the address (`receipt_print_address`) | off | address, postal code and city, country under the company name | same | same |
| Ticket footer text (`receipt_footer_text`) | the invoice footer note | printed instead of the invoice footer note, centred, line breaks kept | same | same |
| Thank-you line (`receipt_thank_you_text`) | "Merci pour votre achat !" | printed | (has its own text) | (has its own text) |
| Show the thank-you line (`receipt_show_thank_you`) | on | shown / hidden | — | — |
| Show the "ZS Retail" label (`receipt_show_software_label`) | on | shown / hidden | same | same |

Invoices keep the invoice footer note. In `ReceiptTemplate.vue` the address, the label and the thank-you line are lists
of 0 or 1 line rendered with `v-for`, so a field left empty renders nothing at all (no `v-if` comment): with the five
fields empty the HTML of a sale ticket, a duplicate, a return voucher and a warranty is the one of 2.2.1 (compared in the
browser, 2026-10-10: identical apart from the barcode's random element id, which differs between any two renders). The
page writes a switch only when it is moved, so opening and saving the page keeps null.

## Ticket templates (3.5.0)

Step 6: the five ticket fields above (the address, the thank-you switch and text, the ZS Retail label, the footer text)
left the page, the entity, the DTO and the service (part 2): "Modèles de tickets" holds them, and the upgrade carried a
store's values into its templates (`db/3.5.0/update.sql`, `ticket-templates.md`, "The carry at the upgrade"). Their
columns stay one release as source data, then are dropped. The invoice footer note is for the A4 invoices only (its hint
says so): changing it no longer changes the tickets. The identity (name, MF, address, contact, logo) and `invoiceFooterNote` (the A4 invoices) stay here.
