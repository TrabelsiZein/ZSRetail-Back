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

## Where the code is

| What | Where |
|---|---|
| The API and the rules, both applications | core: `PaymentMethodAPI`, `AcceptedTicketAPI`, `PaymentMethodService`, `AcceptedTicketService` |
| Is a method used? | `PaymentMethodUses`: `StorePaymentMethodUses` (payments, payment changes, session counts), `HoPaymentMethodUses` (the tickets received, by code) |
| The till's check of a scanned ticket | store: `ScannedTicketCheckAPI` |
