# Stock in all locations (3.6.0)

On an ERP store, a user who selects an item opens a small popup that shows the item's stock in **every location of the
ERP**, read live when the popup opens. Nothing is synced or stored. First customer: ParaFendri (Business Central).

Branch: `feature/location-stock`, cut from `release/3.6.0` (back end done; the front end comes in the second prompt).

## The switch

`locationstock.enabled` (a store's outside file):

| Value | Effect |
|---|---|
| absent, blank, `false` | off: no Stock button, `GET /location-stock/{itemId}` answers 404 `LOCATION_STOCK_OFF` |
| `true` | on, only with a connector that has `ErpAbility.LOCATION_STOCK` (today `parafendri`) |
| anything else | the startup stops, naming the key |

- `true` on a head office stops the startup (a head office has no till).
- `true` with no connector, or with `emtop`, `zen` or `happyness`, stops the startup, naming the connector to choose.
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
- ParaFendri: the page `stockLevels` of the custom API `api/sat/zsretail/v1.0/companies(<id>)/`, GET
  `stockLevels?$filter=itemNo eq 'X'`. Details in `erp-sync.md`, "ParaFendri's connector".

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

- `ParafendriLocationStockTest` (connectors/parafendri): the sample `stockLevels.json` (six locations), the filter and
  a quote doubled, a blank item number (no call), the rows left out, a refusal (REFUSED, the HTTP status) and no answer
  (NOT_REACHABLE). The ability in `ParafendriCatalogueSourceTest.declared`.
- `ErpCallTraceTest.locationStockErrorsOnly` (core): a success writes no row, a failure writes `READ_LOCATION_STOCK`
  `ERROR`.
- `AppConfigAPITest.locationStockEnabled` (core): off by default, blank, false, head office; `true` refused in core (no
  connector there).
- `LocationStockServiceTest` (store): the order, the names, the own row, no `DEFAULT_LOCATION`, the refusals before
  any call, 503 against 502, a connector without the ability, the short timeouts, the API's status and body.
- `LocationStockKeyTest` (network-tests): values, refusals (another value, a head office, each connector without the
  ability, no connector), the ParaFendri store file off until the line is added. `ErpAbilitiesTest`,
  `ReferenceConfigFilesTest` (a store module), `ConfigurationKeysProofTest` (the record: "keys 126").

## Switching it on (a ParaFendri store)

Add to the store's outside file, then restart:

```properties
locationstock.enabled=true
```

The locations' names come from the locations import (`IMPORT_LOCATIONS`, the Emplacements page); without it the popup
shows the codes.

## Front end

The shared popup, the till's cart-line button and the Articles card button: the second prompt (ZSRetail-Front,
`feature/location-stock`).
