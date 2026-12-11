# Stock in all locations (3.6.0)

On an ERP store, a user who selects an item opens a small popup that shows the item's stock in **every location of the
ERP**, read live when the popup opens. Nothing is synced or stored. First customer: ParaFendri (Business Central).

Branch: `feature/location-stock` in both repos, cut from `release/3.6.0`, with `release/3.6.0` merged in after the
transfer reception (both features together: `transferreception.enabled` and `locationstock.enabled` are independent).

## The switch

`locationstock.enabled` (a store's outside file):

| Value | Effect |
|---|---|
| absent, blank, `false` | off: no Stock button, `GET /location-stock/{itemId}` answers 404 `LOCATION_STOCK_OFF` |
| `true` | on, only with a connector that has `ErpAbility.LOCATION_STOCK` (`parafendri`; 3.7.0: `zen` on a ZEN own store) |
| anything else | the startup stops, naming the key |

- `true` on a head office stops the startup (a head office has no till).
- `true` with no connector, or with `emtop` or `happyness`, stops the startup, naming the connector to choose (`zen`
  has the ability since 3.7.0, step Z1; on its franchise head office the key stops the start as on any head office).
- It needs only the connector's ability, not `ownership.supply=ERP`: reading the stock does not depend on who supplies
  the store.
- The store type file (`store/src/main/resources/application-store.properties`) says `false`. Reference:
  `docs/config/reference-store.properties`.
- Code: `NodeOwnership.LOCATION_STOCK_KEY`, `NodeOwnership.isLocationStockSet`, checked at the start by
  `ApplicationModeService` (`isLocationStockEnabled()`); the startup summary says "stock by location on".
- The front reads it in `GET /config` as `locationStockEnabled` (false on a head office and when the field is missing).

## The connector (erp-api)

- `ErpAbility.LOCATION_STOCK`.
- `ErpConnector.fetchLocationStock(String itemNo)` → `List<ErpLocationStockDTO>` (`locationCode`, `inventory`,
  `lastModified`). The default throws `ErpNotSupportedException`: every connector but ParaFendri is untouched.
- `ErpCallFailure` (erp-api): an interface a connector's exception implements to say why its call failed
  (`ErpFailure.NOT_REACHABLE`, `NO_ANSWER`, `REFUSED`), so the store tells the two failures apart without naming the
  connector. `ParafendriReadException` implements it.
- 3.7.0: both connectors read the page **`storeStockLevels`** (stock per store, BC extension 1.0.0.4 for ZEN;
  ParaFendri to be confirmed by Sayf), no longer `stockLevels` (stock per point de stock), same filter and fields. The
  stores marked "magasin ZS Retail" only: depots drop out of the popup; a store absent from the answer has stock 0. No
  fallback: a BC without the page answers 404 and the popup shows "ERP refused". `erp-sync.md`, "ZEN own stores: one
  reference point de stock".
- ParaFendri: the page `storeStockLevels` (before 3.7.0 `stockLevels`) of the custom API
  `api/sat/zsretail/v1.0/companies(<id>)/`, GET `storeStockLevels?$filter=itemNo eq 'X'`. Details in `erp-sync.md`,
  "ParaFendri's connector".
- ZEN own store (3.7.0, step Z8): the same page, filtered on the item and its variant, `itemNo eq 'X' and
  variantCode eq 'V'` cut from the item code `X~V` (`ZenMapper.itemParts`; no `~`: `itemNo` only), a row of another
  variant left out. Details in `erp-sync.md`, "ZEN own stores, steps Z8 and Z9".

## The endpoint (store)

`GET /location-stock/{itemId}` (package `com.digithink.zsretail.store.locationstock`: `LocationStockAPI`,
`LocationStockService`, `LocationStockDTO`, `LocationStockException`).

- **Rights**: a logged user, no permission of its own (a read, as the stock on the till's tiles). Cashiers and admins
  alike. Nothing in `ZZDataInitializer`.
- **The item**: by its id. The number sent to the ERP is the item's code (`item_code`; for a ParaFendri item it is
  BC's `itemNo`), else its `erp_external_id`.
- **Read**: `ErpSynchronizationManager.readLocationStock(itemNo)`, inside `ErpQuickCalls.run` (ParaFendri: 5 s to
  connect, 30 s to answer; no setting of its own).
- **Answer** (200):

```json
{
  "itemId": 7, "itemCode": "ITM001", "itemName": "…", "readAt": "2026-12-03T10:15:02",
  "rows": [
    { "locationCode": "PV-GREMDA", "locationName": "PV Gremda", "inventory": 12, "own": true },
    { "locationCode": "DEPOT", "locationName": null, "inventory": 250, "own": false }
  ]
}
```

  - `locationName` comes from the store's `location` table (the locations import), matched by code, case ignored; null
    when the store does not know the location (the front shows the code).
  - `own`: the location is General Setup `DEFAULT_LOCATION` (case ignored). No `DEFAULT_LOCATION`: no row is marked.
  - Order: the store's own location first, then the others by code. Every row of the ERP is kept, zero and negative
    quantities included; a null quantity stays null (unknown, never 0).
- **Refusals** (`{error, code, params}`, the front shows `serverErrors.<code>`):

| Status | Code | When |
|---|---|---|
| 404 | `LOCATION_STOCK_OFF` | `locationstock.enabled` not true |
| 404 | `ITEM_NOT_FOUND` | no item of that id |
| 409 | `LOCATION_STOCK_PACK` | a pack (no stock of its own) |
| 409 | `LOCATION_STOCK_NO_ITEM_NO` | the item has neither a code nor an ERP id |
| 503 | `LOCATION_STOCK_ERP_UNREACHABLE` | the ERP not reached, or no answer in time |
| 502 | `LOCATION_STOCK_ERP_REFUSED` | the ERP answered with an error (`params.message`: the connector's text) |

## The communications log

Operation `READ_LOCATION_STOCK`. **Errors only**: a successful read writes nothing (the till may ask often); a failed
read writes its HTTP calls as `ERROR`, as any other read (`ErpSynchronizationManager.executePullOperation`, its
`errorsOnly` flag). The General Setup tracking level still applies to what is written.

## Tests

- `ParafendriLocationStockTest` (connectors/parafendri): the sample `storeStockLevels.json` (six locations), the
  filter and a quote doubled, a blank item number (no call), the rows left out, a refusal (REFUSED, the HTTP status)
  and no answer (NOT_REACHABLE); 3.7.0: the page missing (404) refused with one GET, twice (nothing remembered).
  `ZenStoreStockTransfersTest.storeStockLevelsMissing` (connectors/zen): the same for ZEN. The ability in `ParafendriCatalogueSourceTest.declared`.
- `ErpCallTraceTest.locationStockErrorsOnly` (core): a success writes no row, a failure writes `READ_LOCATION_STOCK`
  `ERROR`.
- `AppConfigAPITest.locationStockEnabled` (core): off by default, blank, false, head office; `true` refused in core (no
  connector there).
- `LocationStockServiceTest` (store): the order, the names, the own row, no `DEFAULT_LOCATION`, the refusals before
  any call, 503 against 502, a connector without the ability, the short timeouts, the API's status and body.
- `LocationStockKeyTest` (network-tests): values, refusals (another value, a head office, each connector without the
  ability, no connector), the ParaFendri store file off until the line is added. `ErpAbilitiesTest`,
  `ReferenceConfigFilesTest` (a store module), `ConfigurationKeysProofTest` (the record: "keys 127", with
  `transferreception.enabled`).

## Switching it on (a ParaFendri store)

Add to the store's outside file, then restart:

```properties
locationstock.enabled=true
```

The locations' names come from the locations import (`IMPORT_LOCATIONS`, the Emplacements page); without it the popup
shows the codes.

## Front end (ZSRetail-Front)

- **The switch**: `GET /config locationStockEnabled` → store `appConfig` state `locationStockEnabled`, getter
  `appConfig/locationStockEnabled` (false when the field is missing: an older back end, a head office).
- **The rules** (`src/libs/location-stock.js`, pure, checked by `tools/location-stock-check.mjs`):
  `locationStockShown(item, enabled)` (the switch on, an item with an id, not a pack), `orderedRows` (own first, then
  by code), `locationStockTotal` (the known quantities; a null quantity is left out, never 0; null when none is
  known), `locationLabel` (the name, else the code), `quantityClass` (negative red, zero and unknown grey),
  `readTime` (HH:mm:ss of `readAt`).
- **The popup** `src/components/stock/LocationStockModal.vue` (shared): open while its `item` prop
  (`{ id, itemCode, name }`) is set, emits `hidden`. It reads `GET location-stock/{id}` at each opening and each
  Refresh (an older answer is dropped), never caches. Content: the item's code and name; a table Location /
  Quantity, the store's own row first, tinted, with the badge "Ce magasin", the code under the name when the store
  knows the name; a Total line; the footer "Lu à HH:mm:ss", Refresh, Close. A refusal shows its text
  (`serverErrors.<code>`, translated by the API client's interceptor) with Retry; an empty answer says the ERP gives
  no stock for the item.
- **The till** (`src/views/pos/ItemSelection.vue`): a map-pin button on each cart line, before Discount (tooltip
  "Stock dans les autres emplacements"); the popup shows the line's code and label. A cart line is never a pack (a
  pack explodes into its components).
- **The Articles card** (`src/components/admin/items/StoreItemCard.vue`): "Stock par emplacement" in the card's
  actions, after the item's actions (shown even when the item has none); the popup opens over the card. Not on a
  pack. On a ParaFendri store the card has no Stock tab (the stock is the ERP's): this button is where it is seen.
- **Texts** (fr, en, ar): `locationStock.*` (title, openCard, openTill, location, quantity, ownStore, total, readAt,
  refresh, retry, loading, empty, failed) and `serverErrors.LOCATION_STOCK_OFF`, `ITEM_NOT_FOUND`,
  `LOCATION_STOCK_PACK`, `LOCATION_STOCK_NO_ITEM_NO`, `LOCATION_STOCK_ERP_UNREACHABLE`, `LOCATION_STOCK_ERP_REFUSED`
  (`{message}`: the connector's text).
- **Rights**: none of its own; the till's button for every cashier with a session, the card's for whoever opens
  Articles (`read:admin-item-management`).
