# Payment methods managed from the head office (3.12.0, ZEN)

A head office sets the payment methods once; its stores receive the whole list and only consult it. A store without the
setting decides itself, exactly as before.

## Where the code is

| What | Where |
|---|---|
| The API and the rules, both applications | core: `PaymentMethodAPI`, `AcceptedTicketAPI`, `PaymentMethodService`, `AcceptedTicketService` |
| Is a method used? | `PaymentMethodUses`: `StorePaymentMethodUses` (payments, payment changes, session counts), `HoPaymentMethodUses` (the tickets received, by code) |
| The till's check of a scanned ticket | store: `ScannedTicketCheckAPI` |
