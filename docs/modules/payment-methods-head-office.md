# Payment methods managed from the head office (3.12.0, ZEN)

A head office sets the payment methods once; its stores receive the whole list and only consult it. A store without the
setting decides itself, exactly as before.

## The setting (a store)

`ownership.payment-methods=LOCAL | HEAD_OFFICE`. Missing or empty: `LOCAL`, and it never stops the start. `HEAD_OFFICE` needs
`headoffice.url`. On a head office: always `LOCAL`. The question for a bean: `Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE`; for the
code: `ApplicationModeService.isPaymentMethodsOwnedByHeadOffice()`; for the front: `GET /config`, `ownership.PAYMENT_METHODS`.

With `HEAD_OFFICE`, the store only consults:

| Call | Answer |
|---|---|
| `POST`, `PUT`, `DELETE /payment-method`, `PUT /payment-method/{id}/settings`, every write of `/payment-method/{id}/tickets` | 409 `{error, reason: "HEAD_OFFICE_DECIDES"}` (403 first without the right) |
| `PUT /general-setup/{id}` of `PLAFOND_ESPECE`, `AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE`, `ENABLE_CASH_DISCREPANCY_CHECK`, `RETURN_VOUCHER_VALIDITY_DAYS` with another value | 400 `{error, code: "PAYMENT_METHODS_HEAD_OFFICE", params: {setting}}` |

## The rules at the head office

`HoPaymentMethods` (the core API calls it through `PaymentMethodHeadOffice`; a store has no such bean). One transaction for a change
and everything that follows from it, one change at a time.

| Rule | Refusal |
|---|---|
| The cash and the return voucher are always active: a store cannot sell without them | 400 `ALWAYS_ACTIVE` |
| A method without a fixed type is known by its code in the stores: its code and behaviour never change. Delete it (never used) or switch it off, and create another | 400 `CODE_LOCKED`, `BEHAVIOUR_LOCKED` |
| A method whose code is in a ticket received is never deleted: switch it off | 409 `IN_USE` |
| The code of one of the 8 fixed methods changes once confirmed: `PUT /payment-method/{id}?confirmCodeChange=true` | 409 `CODE_CHANGE_UNCONFIRMED`, `details: {oldCode, newCode, conventions}` |

After a code change the conventions that name the old code name the new one, in the same transaction (`ConventionMethodCodes`), and
their stores receive them. The answer is the method with `conventionsChanged`, their number.

Rights: `read:admin-headoffice-payment-methods` (the page, the accepted tickets), `write:admin-payment-methods` (every change).

## The list for the stores

`HoPaymentMethodLists`: the domain `PAYMENT_METHODS` of the copies down (`docs/modules/head-office.md`), with **one record**, the whole
list (`PaymentMethodListDTO`): every method, its accepted tickets, the four settings of the cards. So "not in the list" is one simple
rule: switched off.

- **Nothing leaves before the validation.** A head office has the default methods from its first start. A user with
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

`missingCodes`: the codes of the tickets received that the list does not have, so a store would switch that method off. Quick on a large
database (`HoReceivedPaymentCodes`): the codes by index seeks, a count on the index for the missing ones only.

## Where the code is

| What | Where |
|---|---|
| The API and the rules, both applications | core: `PaymentMethodAPI`, `AcceptedTicketAPI`, `PaymentMethodService`, `AcceptedTicketService` |
| Is a method used? | `PaymentMethodUses`: `StorePaymentMethodUses` (payments, payment changes, session counts), `HoPaymentMethodUses` (the tickets received, by code) |
| The till's check of a scanned ticket | store: `ScannedTicketCheckAPI` |
