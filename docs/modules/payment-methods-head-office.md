# Payment methods managed from the head office (3.12.0, ZEN)

A head office sets the payment methods once; its stores receive the whole list and only consult it. A store without the
setting decides itself, exactly as before.

**The head office shows it by itself since 3.14.0; a store follows with one line** in its outside file:

| Where | Line | Without it |
|---|---|---|
| The head office | none; `paymentmethod.enabled=false` hides it | The page is shown; nothing is sent before the list is validated |
| Each store that must follow | `ownership.payment-methods=HEAD_OFFICE` | The store decides itself |

Then the users already signed in at the head office sign out and in again: a session keeps the rights, so the menu, it was opened with.
The order to follow: `docs/deploy-note.md`.

## The switch paymentmethod.enabled (a head office)

`true` or `false`; absent or blank: on since 3.14.0 (off before); another value: off with one WARN naming the key, never a refused start. A store never reads
it. The questions for a bean: `Installation.PAYMENT_METHOD` (the head office's own classes) and `PAYMENT_METHOD_PAGES` (core's
`PaymentMethodAPI` and `AcceptedTicketAPI`: every store, and a head office with the switch); for the code:
`ApplicationModeService.isPaymentMethodEnabled()`; for the front: `GET /config`, `paymentMethodEnabled` (getter
`appConfig/hoPaymentMethodsShown`).

Off, the head office is as it was before 3.12.0:

- no menu entry, no search entry, no page (its address typed by hand goes to the home), nothing of them on the Stores
  page and no call for it, no right of it on the Roles page nor given to ADMIN;
- `/payment-method/**` and `/admin/headoffice/payment-methods/**` answer 404;
- the heartbeat announces no version and the stores' pull of `PAYMENT_METHODS` answers 404. A store that says it follows is told
  `paymentMethodsOff: true`;
- nothing is deleted: the methods, the validation and the history stay in the tables. On again, the start announces the list if it changed,
  and the stores follow again.

**A store that follows while the head office has it off** keeps the methods it has, sells and closes with them, and asks for nothing. Its
page is read only and says why (state `HEAD_OFFICE_OFF`), its log has one WARN. To change its methods: switch the function on at the head
office, or write `LOCAL` again in the store's file.

## The setting (a store)

`ownership.payment-methods=LOCAL | HEAD_OFFICE`. Missing or empty: `LOCAL`, and it never stops the start. `HEAD_OFFICE` needs
`headoffice.url`. On a head office: always `LOCAL`. The question for a bean: `Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE`; for the
code: `ApplicationModeService.isPaymentMethodsOwnedByHeadOffice()`; for the front: `GET /config`, `ownership.PAYMENT_METHODS`.

With `HEAD_OFFICE`, the store only consults:

| Call | Answer |
|---|---|
| `POST`, `PUT`, `DELETE /payment-method`, `PUT /payment-method/{id}/settings`, every write of `/payment-method/{id}/tickets` | 409 `{error, reason: "HEAD_OFFICE_DECIDES"}` (403 first without the right) |
| `PUT /general-setup/{id}` of `PLAFOND_ESPECE`, `AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE`, `ENABLE_CASH_DISCREPANCY_CHECK`, `RETURN_VOUCHER_VALIDITY_DAYS` with another value | 400 `{error, code: "PAYMENT_METHODS_HEAD_OFFICE", params: {setting}}` |
| `POST /general-setup` that creates or writes over one of these four rows (by its code or its id), `DELETE /general-setup/{id}` of one | the same 400 |

The value a setting already has is accepted, also with spaces around it. On every installation General setup stores these four
settings without the spaces around their value (`GeneralSetupService.withoutSpaces`): `"true "` would read as false at the closing,
`"60 "` as no number of days.

## The rules at the head office

`HoPaymentMethods` (the core API calls it through `PaymentMethodHeadOffice`; a store has no such bean). One transaction for a change
and everything that follows from it, one change at a time.

| Rule | Refusal |
|---|---|
| The cash and the return voucher are always active: a store cannot sell without them | 400 `ALWAYS_ACTIVE` |
| **Once the list was validated**, a method without a fixed type keeps its behaviour. Switch it off, and create another. Before the first validation no store received anything: it can be corrected (as on a store: no payment, no accepted ticket). Its **code** may always change (3.14.0, "The old codes" below) | 400 `BEHAVIOUR_LOCKED` |
| **Once the list was validated**, a method without a fixed type is never deleted, used or not: it is switched off. Deleted and created again with the same code and another behaviour, a store that sold with it would refuse the list (`BEHAVIOUR_USED`) and every later one | 409 `DELETE_LOCKED` |
| Before the validation, a method whose code is in a ticket received is never deleted: switch it off | 409 `IN_USE` |
| A code changes once confirmed, of every method, before the validation and after it: `PUT /payment-method/{id}?confirmCodeChange=true` | 409 `CODE_CHANGE_UNCONFIRMED`, `details: {oldCode, newCode, conventions}`, and when there are some `olderStores`, `ownStores` |
| 3.14.0, **once the list was validated**: a code another method had before is never given to a method, new or existing. The method itself takes it back | 400 `OLD_CODE`, `details: {code, name}`: the name of the method that had it |

| The rows of the four settings are never created, written over nor deleted: no address creates or deletes a setting (3.12.0, `sign-in.md`). Their value changes on the method's card or by `PUT /general-setup/{id}`, which make a version and a line of history | 404 / 405 |

One order of locks for every change: the row of the domain in `ho_down_sequence` first, then the rows changed. A save of a method takes
it in `HoPaymentMethods.write`; a save of one of the four settings by General setup takes it before the row is written
(`GeneralSetupChangeListener.changing`), so the two never wait for each other.

After a code change the conventions that name the old code name the new one, in the same transaction (`ConventionMethodCodes`), and
their stores receive them. 3.14.0: they **keep the old code beside it** while an active store manages its own payment methods ("The old
codes" below). The answer is the method with `conventionsChanged`, their number.

### The old codes (3.14.0)

A store knows a method without a fixed type by its code only. So the head office keeps every code such a method had
(`payment_method.old_codes`, a JSON list, the oldest first; `PaymentMethodOldCodes`) and sends them with the list: each store finds its own
row and gives it the new code. The old codes of the 8 fixed methods are kept too, but never sent nor reserved: a store finds these methods by their type. They tell
what an old code left in a convention means.

- **The old code is always kept**, before the validation too: each store has its own `TICKET_RESTAURANT` from its first start, whatever the
  head office did before it validated.
- **It is reserved from the validation on** (`OLD_CODE`). Before, another method may take it, and the first one loses it.
- A method that takes its own old code back: that code is no old code any more, the one it leaves becomes one.
- Another writing of the same code (`tr` for `TR`) is the same code: nothing is kept.
- **At the head office an old code is still this method**: no "missing code" for it; a method whose old code is in a ticket received is used
  (`IN_USE`, `BEHAVIOUR_LOCKED`); the details of a session add what was paid and counted under the old code and under the new one,
  the scanned tickets included, on one line with the present code; the convention form does not offer it as a method of the stores (it shows
  it, marked, while an active store manages its own payment methods: `conventions.md`).

**The confirmation warns, it does not refuse** (`PaymentMethodStores`, from what the last heartbeats told; a store that never called is not named):

- `olderStores`: the active stores that follow the head office and are older than 3.14.0 (a method without a fixed type only). They do not know old
  codes: they create a second method and switch the first one off. Update them first. Updated later, such a store keeps its second method;
- `ownStores`, only when a convention follows the new code: the active stores that manage their own payment methods. They keep the old code, so
  **the conventions keep both codes** and accept the method everywhere. Said for information: there is nothing to do.

**Both codes in a convention** (`ConventionMethodCodes.follow`, `oldKept`), of a fixed method and of an added one, after as many changes as there are:

- only while an active store manages its own payment methods; otherwise the new code replaces the old one, as before;
- **never an old code that is now another method's** (two codes exchanged, a code taken later, a method created with it): the convention would
  accept that other method. The old code is then replaced by the present code of the method that had it, so the list is never left empty;
- a store that follows accepts the right method with both: it replaces the old code when it receives the list, or has no method of that code.

**Known limit.** A backup of the head office from before a code change, put back: the head office has the old code again and no memory of the
new one. The stores that received the new code do not find it: they create a second method and switch the first one off. After such a
restore, keep the head office off the stores' network, change the code again to the same new code, and only then let the stores reach it.

Another one: the Excel file of the tickets (`list-exports.md`) has a column for each code found in the tickets, so an old code and the new one are two columns.

Rights: `read:admin-headoffice-payment-methods` (the page, the accepted tickets), `write:admin-payment-methods` (every change); given to
the head office's ADMIN at each start, unless `paymentmethod.enabled=false`.

## The list for the stores

`HoPaymentMethodLists`: the domain `PAYMENT_METHODS` of the copies down (`docs/modules/head-office.md`), with **one record**, the whole
list (`PaymentMethodListDTO`): every method, its accepted tickets, the four settings of the cards. So "not in the list" is one simple
rule: switched off. 3.14.0: a method without a fixed type has its `oldCodes`, the oldest first; the field is **absent when there is none**, so
the version of a list without old codes is the one of before, and a store older than 3.14.0 ignores it.

- **Nothing leaves before the validation.** A head office has the default methods from its first start (3.14.0: a new one also has
  `TICKET_RESTAURANT` and `CHEQUE_CADEAU`, switched off, with the usual issuers, exactly as a new store; an existing database gets nothing). A user with
  `write:admin-payment-methods` validates the list once: `POST /admin/headoffice/payment-methods/validate` (409 `REQUIRED_METHOD`
  without an active cash and return voucher). The row of `ho_payment_method_list` is that validation.
- **The version is computed from the content** (16 characters). Every change of a method, of an accepted ticket or of one of the four
  settings (on the card or in General setup) makes a new one, in the same transaction. The same list has the same version; a list put
  back by a restored backup has its own. The start computes it again.
- **The announcement**: `paymentMethodsVersion` in the heartbeat's answer, only for a store that reports `PAYMENT_METHODS` owned by
  `HEAD_OFFICE`. Another store, or an older one: no field, no query.

`GET /admin/headoffice/payment-methods/state` (`read:admin-headoffice-payment-methods`):

```json
{"validated": true, "validatedAt": "...", "validatedBy": "...", "version": "...", "changedAt": "...",
 "settings": {"PLAFOND_ESPECE": "3000", "...": "..."},
 "missingCodes": [{"code": "ENCAISS-ESPECE", "name": "Espèces", "payments": 844, "lastDate": "..."}]}
```

`validated` also says whether the behaviour of a method without a fixed type is locked: `false`, it can be corrected.

`missingCodes`: the codes of the tickets received that the list does not have, so a store would switch that method off. Quick on a large
database (`HoReceivedPaymentCodes`): the codes by index seeks, a count on the index for the missing ones only. An old code of a method is in the list (3.14.0).

`switchedOff` (3.14.0), **before the validation only**, the same rows: the methods the list has switched off and the tickets received use, with
their payments (the old codes' included). Their stores will switch them off too: a new head office has `TICKET_RESTAURANT` switched off,
so its code is no longer "missing".

## What the store does

`PaymentMethodsDownHandler` (when) and `PaymentMethodListWriter` (what). Only on a store with `HEAD_OFFICE`: another one has none of
these beans, asks nothing more and queries nothing more.

**When.** At each heartbeat (3 minutes) the head office tells its version. The store asks for the list when this version is **another
one** than the version applied since its start, not only a higher one, so a restored backup of the head office is followed. Nothing is
remembered across a restart: each start asks once, so a store that was `LOCAL` for a while gets the head office's list back. Nothing new:
no request. The till never waits for the head office: it reads the store's own tables, as before.

**What.** The whole list in one transaction, or nothing of it:

| Case | What the store does |
|---|---|
| Same type (the 8 fixed methods), another code | The same row gets the new code: past payments stay linked, the conventions of the store follow |
| A method without a type | Found by its code, whatever the case |
| A method without a type whose code is not here, 3.14.0 | Found by one of its old codes, the last one first: the same row gets the new code. Past payments and accepted tickets stay linked, the conventions of the store follow. However many changes the store missed. Only a row without a type that no other method of the list has |
| The store has a method with the new code and another one with an old code | The one with the new code is the method of the list; the other one is switched off, its payments stay |
| Two codes exchanged | Works |
| A method not in the list | Switched off, never deleted. A payment already started finishes; the closing and the ticket Z still show it. **Its accepted tickets stay exactly as they are**: the store finds them again the day it is `LOCAL`. One still active there never takes a barcode from the head office's own ticket (`TicketBarcodeParser`: an active method first) |
| A method **switched off in the list**, used here with another behaviour | Accepted: the row keeps the store's behaviour and is switched off (no `BEHAVIOUR_USED`: nobody pays with it any more). Switched on again at the head office: refused again |
| A method of the list, one of its accepted tickets not in the list | The ticket is switched off, used or not, **never deleted** |
| A method of the list that is an amount there, scanned tickets here, never used | It becomes an amount, its tickets are switched off. `LOCAL` again, the page gives it back its scanned tickets (`PaymentMethodService.behaviourLocked`: tickets kept under an amount lock nothing) |
| The four settings | Written when they differ |
| Nothing differs | Nothing written |

Refused whole, the store keeps its own list and goes on selling:

| Reason | Details | What to do |
|---|---|---|
| `CODE_OTHER_TYPE` | `code, storeName, storeType, headOfficeType` (a type empty: a method added by hand) | A method the store added has the code of a fixed method of the head office: give that fixed method another code at the head office (confirmed); or make the store `LOCAL`, correct its method, set `HEAD_OFFICE` again |
| `BEHAVIOUR_USED` | `code, storeBehaviour, headOfficeBehaviour` | A method already used takes amounts here and scanned tickets there. At the head office: switch the method off and create another one with another code (a behaviour never changes); or correct the store as above |
| `REQUIRED_METHOD` | `type` | An active cash and an active return voucher at the head office |
| `DUPLICATE` | `code` | Correct the list |
| `UNREADABLE` | `value` | The store is older than its head office: update it |

A refused version is asked again by the copies down (30 minutes) or "Run now", and at once when the head office changes its list.

**The trace of what a list replaced.** A list that changes something on the store leaves, once:

- one event `PAYMENT_METHODS_RECEIVED` (Alert, subject "Modes de paiement", no user: the head office's list) in the "Journal des
  événements", written after the list's commit; its new value is the version, its details one line per thing replaced, in French,
  cut at the column's length;
- one INFO line in the store's log, the same lines in English.

Each line says before and after (`PaymentMethodListTrace`): a method's code, name, active or not, send to the ERP, loyalty points,
order and behaviour (`CLIENT_ESPECES (Espèces) : code CLIENT_ESPECES → ESP, ordre 0 → 3`); "autres réglages modifiés" for its other
values (reference, due date, title number...); a method switched off because the list does not have it; a method created; the
accepted tickets written and switched off (counts); each of the four settings; the number of conventions that follow the new
codes. A list that changes nothing (the same list asked again after a restart) leaves no event and no line; a refused list changes
nothing, its reason is in the state.

**A technical error is not a refusal.** The store's database could not write the list (a deadlock, a timeout, a constraint): nothing is
written, the store keeps its own list and asks again **at each heartbeat**. Until it works:

- the store's page and the head office say `ERROR` with the reason `TECHNICAL_ERROR` and `details: {kind, cause, error}`: `kind` is
  `DEADLOCK`, `TIMEOUT`, `CONSTRAINT` or `OTHER`, `cause` the exception's class, `error` its text on one line, 200 characters at most;
- the store's log has **one** ERROR line with the stack trace while the kind and the cause stay the same (a debug line for each
  further try), and one INFO line when a list is handled again; the communications log has its one row, as before;
- it is kept in memory only: gone at the next list applied or refused, and at a restart (which asks for the list again).

`GET /payment-method/head-office-state` (a store with `HEAD_OFFICE` only; any user):
`{state, version, receivedAt, reason, details}`, with `state` one of `RECEIVED`, `WAITING` (not received yet), `REFUSED` (then `reason` and
`details`), `ERROR` (a technical error: `TECHNICAL_ERROR` and its details), `HEAD_OFFICE_NOT_READY` (the list is not validated, or the
head office is older), `HEAD_OFFICE_OFF` (the head office does not manage them: `paymentmethod.enabled=false` there, or no such line before 3.14.0).

## The state of each store, at the head office

A store with the setting tells it in its own heartbeat (`paymentMethods: {version, refusedVersion, reason, details, codes}`), saved in the same
update of `ho_store` as before: no more call, no more query. `GET /admin/headoffice/payment-methods/stores` (the right of the Stores
page, or of the payment methods): `[{storeId, code, state, reason, details}]`.

| `state` | Meaning |
|---|---|
| `NOT_FOLLOWING` | The store decides its payment methods itself |
| `NOT_VALIDATED` | It waits, but nobody validated the list at the head office |
| `RECEIVED` | It has the present list |
| `WAITING` | It does not have the present list yet (a few minutes after a change; a few seconds after its start) |
| `REFUSED` | It cannot apply the present list and keeps its own: `reason` and `details` of the table above |
| `ERROR` | Its database could not write the present list; it keeps its own and tries again at each heartbeat: `reason` `TECHNICAL_ERROR`, `details` `{kind, cause, error}`. Told in the refusal's columns of `ho_store`: no new column |
| `TOO_OLD` | Its version is before 3.12.0 |
| `UNKNOWN` | It never called the head office |

A store that stopped calling keeps its last state: read it with the page's own "last contact".

### The codes of the fixed methods: which store changes which code

A store keeps its row of a fixed method (cash, card, cheque, return voucher...) and gives it **the head office's code**. That code
is the one the store then sends to the ERP at each closing (and prints on its ticket Z): when the store's code was another one,
the ERP must know the new one. The head office's page says it **before the validation and after it**.

- **The store tells its codes.** A store that follows adds `codes: {type: code}` to the report of its heartbeat (its fixed
  methods, as they are now: one read of its few payment methods, `PaymentMethodListWriter.fixedCodes`). A store that decides
  itself sends what it sent before: nothing of its payment methods.
- **The head office keeps them** in `ho_store.payment_method_codes` (nvarchar 2000, JSON `{"now": {type: code}, "before":
  {type: {code, at}}}`), in the same update as the contact: when a code told differs from the one told before, the one before is
  kept with the date (`StorePaymentMethodCodes.merged`). A heartbeat that tells none keeps what was known.
- **The page reads them.** `GET /admin/headoffice/payment-methods/state` adds `storeCodes`: `[{storeId, store, storeName, type,
  name, storeCode, headOfficeCode, state, changedAt, active}]` (`active`, 3.14.0: whether the head office has that method switched on), one row per store that follows and per fixed method of the list whose
  code is another one at that store (`WILL_CHANGE`: replaced when the store applies the list) or was another one before the list
  (`CHANGED`, with the date the head office saw it); and `storesNotTelling`: the stores that follow and did not tell their codes
  yet (no heartbeat since they follow).
- **"The stores will switch these methods off"** (`missingCodes`) stays for the codes no store has as a fixed method: a missing
  code that is a `storeCode` of `storeCodes` is shown there, as replaced, not as switched off; unless the head office has that method
  switched off (`active` false).

Limits, on purpose: a store that does not follow tells nothing, so its codes are compared **by hand before it is connected**
(`docs/deploy-note.md`); a store connected after the validation tells its codes in the heartbeat that also brings the list: the
page shows its codes as `CHANGED` a few minutes later, not before.

## The history

`GET /admin/headoffice/payment-methods/history?page=0&size=50` (`read:admin-headoffice-payment-methods`; at most 200 a page), the last
change first: `{total, page, size, people, rows: [{id, changedAt, changedBy, action, methodCode, methodName, subject, changes: [{field, old, new}]}]}`.

3.13.0, its filters, done by the server with the pages (`ChangeFilter`, the same class for the histories of the sellers and of the users of
the stores): `from` and `to` (YYYY-MM-DD, both days included), `action`, `by` (who did it, as written), `text` (a part of the method's code
or name, of the ticket's or the setting's code; any case, `%` and `_` are letters). An unknown action gives no row; a day that cannot be read
is no filter. `people`: everybody who appears in the whole history, whatever the filters. The page (`PaymentMethodHistory.vue`, shared by
the three histories) is the lists' own card "Filtres" and footer (`AdminListPage` `embedded`): 10 changes a page, a change with all its
fields on one page, one call for each page, size or filter (a search: once the typing stops).

- `action`: `VALIDATED`, `METHOD_CREATED`, `METHOD_CHANGED`, `METHOD_DELETED`, `TICKET_CREATED`, `TICKET_CHANGED`, `TICKET_DELETED`
  (`subject`: the ticket's code), `SETTING_CHANGED` (`subject`: the setting's code).
- `field`: the field's name in the API (`code`, `name`, `active`, `layout.barcodeLength`...). `old` or `new` absent: empty.

`HoPaymentMethodHistory` compares the whole list before and after the change, in its transaction (table `ho_payment_method_change`). A
save that changes nothing writes nothing. A change made by a script on the tables is not in it.

## The screens (front)

One page for three cases, `PaymentMethodsManagement.vue` and `PaymentMethodTickets.vue`; the words in `libs/ho-payment-methods.js`, the
texts in `admin.hoPaymentMethods`; at a head office unless `paymentmethod.enabled=false` (`hoPaymentMethodsShown`: the menu and the
search by `meta.paymentMethods`, the routes by `byPaymentMethods`, the Stores page); `tools/ho-payment-methods-check.mjs` draws every case and compares the names with this back end.

- **Head office**: Paramètres › Modes de paiement (`/headoffice/settings/payment-methods`). The state at the top
  (`HeadOfficeListState.vue`): not validated, with the missing codes, the used methods switched off here (marked "désactivé ici") and "Valider
  la liste", or validated. What is locked is disabled with its reason; a code never is (3.14.0). A new code is sent once without
  `confirmCodeChange`; the 409's details make the question, the stores to look at in red. Tab "Historique"
  (`PaymentMethodHistory.vue`), read when it is opened. Without `write:admin-payment-methods`: consulted only.
  After the review:
  - **the codes replaced in the stores**, in the state's panel **before the validation and after it** (`codeRows`): store, method,
    old code (the store's), new code (the head office's), and "à la validation" / "dès que le magasin reçoit la liste" / "remplacé
    le ..."; the sentence above says that the store sends the new code to the ERP at each closing; the stores that follow and
    did not tell their codes yet are named. The table "Les magasins désactiveront ces modes" keeps only the codes no store has
    as a fixed method (`switchedOffCodes`), with a note for the stores whose codes are not known. The confirmation of the
    validation lists the codes to be replaced (the first 8, then how many more);
  - **the delete button of an added method**, once the list is validated: no question, no call, the sentence of `DELETE_LOCKED`
    ("désactivez-le").
- **A store that follows** (`appConfig/paymentMethodsFromHeadOffice`): consulted only, one message (`StoreListMessage.vue`); a
  technical error has its own (`store.ERROR`: the kind, one line of the text, "réessaie toutes les 3 minutes").
- **A store that decides itself**: the page of before, no call more.
- **Stores page**, only when one store at least follows; one call beside the list, again at the page's silent refresh only then. No
  column: the badge "Paiements" in "Géré par le headoffice" for a store that follows; under the status the orange badge "Paiements non
  reçus" (`listNotReceived`: `WAITING`, `REFUSED`, `ERROR`, `NOT_VALIDATED`), its state and the reason in the tooltip; the state and the
  reason of a refusal or a technical error in the details (eye button, `StoreStateCell.vue`). No date: the API gives none.
- **Elsewhere**: the Journal des événements of a store names the event `PAYMENT_METHODS_RECEIVED` ("Modes de paiement reçus du
  headoffice"); the final closing shows its new refusal by its text (`serverErrors.FINAL_CLOSING_METHOD_UNKNOWN`),
  with no change in its screen.

## Where the code is

| What | Where |
|---|---|
| The API and the rules, both applications | core: `PaymentMethodAPI`, `AcceptedTicketAPI`, `PaymentMethodService`, `AcceptedTicketService` |
| Is a method used? | `PaymentMethodUses`: `StorePaymentMethodUses` (payments, payment changes, session counts), `HoPaymentMethodUses` (the tickets received, by code) |
| The old codes (3.14.0) | core: `PaymentMethodOldCodes`, `PaymentMethodListDTO.Method.oldCodes`; headoffice: `HoPaymentMethods.keepOldCodes`, `checkNotAnOldCode`, `PaymentMethodStores`, `ConsolidatedSalesService.presentCodes`; store: `PaymentMethodListWriter.byOldCode`. Column: `db/3.14.0/update.sql`, section `payment-method-old-codes` |
| The till's check of a scanned ticket | store: `ScannedTicketCheckAPI` |
| The four settings in General setup (spaces, the rows at a head office, the lock's order) | core: `GeneralSetupService.updateFromAdmin`, `PaymentMethodSettingRefusal`; headoffice: `HoPaymentMethods.changing` |
| What a list replaced at a store (the event, the log line) | store: `PaymentMethodListTrace`, `PaymentMethodListWriter.apply`, `PaymentMethodsDownHandler.traced`; core: `AdminEvents.paymentMethodsReceived` |
| The switch of the head office | core: `NodeOwnership.isPaymentMethodSet`, `Installation.PAYMENT_METHOD`, `PAYMENT_METHOD_PAGES`; store: `PaymentMethodsDownHandler.announced` (off) |
| A technical error at a store | store: `PaymentMethodsDownHandler.failed`, `worksAgain`; headoffice: `StorePaymentMethodsState.State.ERROR` |
| The codes of the stores' fixed methods | store: `PaymentMethodListWriter.fixedCodes`; headoffice: `StorePaymentMethodCodes`, `ho_store.payment_method_codes` |
| Every bean of a head office and of a store that follows, created together | tests: `WholeContext` (core), `HeadOfficeContextTest`, `StoreContextTest` |
