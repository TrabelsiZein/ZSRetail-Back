# Offer 4a: what the next session needs

**Built on 2026-12-26**: `docs/modules/promotion.md` "Linked offers", decisions in `linked-promotions.md`. This page is kept as the
note written before; where they differ (the typed discount, the order of the offers) the module's page is right.

Written 2026-12-25 on `feature/linked-promotions`, after 4b, 4c and 5 (`docs/roadmap/linked-promotions.md`,
`docs/modules/promotion.md` "Linked offers"). Nothing of 4a is built. Zein hands the request: wait for it, then read this.

## The offer, as asked on 2026-12-25

The ticket reaches an amount: a discount on the cheapest piece of group B, free or a percentage, one piece per ticket.
The amount is the server's own sum of the line results **without the gift piece and without the stamp**. With 200 DT, B free:

- 120 + 90 and B 30: 210.
- 120 + 60 and B 30: 210, no gift (180 without the piece).
- 175 and B 30 and B 20: 205 (the 20 is the gift, 175 + 30 reach 200).

Message of the plan when a piece of B is there and the amount is short: "Encore 20,000 pour <offre>".

## Where it goes

A 4a offer is a linked offer (scope `LINKED`, type `LINKED_OFFER`) **without a `BUY` row, with `minimumAmount`** (the column
exists, used by the ticket promotions) and its `GIFT` rows. No new table, no new query: it comes with the others in
`findActiveCrossProductPromotions`. `needs312`, the copy to the stores, the lock after use, the sale save
(`MemberSaleCheck`), the return right `RETURN_WITH_GIFT` and the popup already work on "is linked".

| File | What to change |
|---|---|
| core `PromotionLinkedRule` | today `BUY` is asked (`PROMOTION_LINKED_PART`, `part: BUY`): accept none when `minimumAmount` > 0, refuse both together and `BUY_2` with an amount; `clean` must keep `minimumAmount` for this kind only; one helper `byAmount(Promotion)` beside `pair` |
| store `PromotionGifts` | `Offer.byAmount()`; in `give`, the condition of the loop (beside `pair` and `more`); `lineAlone` (a cart of one line of B with two pieces or more may reach the amount) |
| store `LinkedOfferDTO` | one field for what is missing (`missingAmount`), set when a piece of B is in the cart and the amount is short |
| store `PromotionExplanation` | a reason "amount not reached" with what is missing (`Reason` in `PromotionCalculationService`), on a line of B |
| core `AdminEvents`, `PromotionCopyDTO`, store `PromotionDownHandler` | check that `minimumAmount` of a linked offer is described and copied (it is a plain column: READ, not run) |
| docs | `promotion.md` "Linked offers", `linked-promotions.md`, `CHANGELOG.md`; no DB script |

## The pass

`PromotionGifts.give(lines, found, prices, reads)` runs after every line has its price; offers by priority then the oldest.
For a 4a offer: candidates = the pieces of B on lines that are not held (`taken`), the cheapest first by what the piece pays
without the offer (`PromotionFreeOffers.paid(line, answer)` / pieces, then the rank `CartLine.index`). The gift is given when
**the sum of `paid` over every line, minus that piece, reaches the amount**. A dearer piece never helps (it takes more out of
the sum), so only the cheapest candidate is tried; if its line has a typed discount: no gift, `typedDiscount`, as 4b.

## Tests to write (the same proofs as 4b and 5)

- `PromotionLinkedAmountEngineTest`: the three amounts above, the limit exactly reached, a held line, a typed discount, the
  gift's own promotion better (`keptOwnPrice`), with a 4b and a 5 offer in the same cart, the queries (none more).
- `PromotionLinkedDrawnCartsTest`: one offer in four by amount in the draw, the independent calculator, any order of lines.
- `PromotionLinkedRuleTest`, `PromotionLinkedSaleTest` (the ticket priced again), `PromotionCartSpeedTest.linkedOffers`.
- The recorder: `PromotionDrawnAnswersRecorder` against the reference, the same bytes and the same query counts.

## Traps

1. **Never the till's total.** `cartPromotion(cartTotal, ...)` reads the total the till sends, before the lines are priced.
   4a must sum the server's own `prices`; decide with Zein whether the amount is read before or after the ticket promotion
   (advised: before, else the two depend on each other).
2. **Other offers' gifts change the sum.** A 4b or 5 gift given earlier in the pass lowers the amount; a 4a offer of higher
   priority is not judged again after a later gift. Fix the order (advised: the 4a offers last) and say it in the doc.
3. **The line with a typed discount**: the server knows the flag (`manualDiscount`), not the amount typed. Its part of the sum
   is the server's price of the line. To decide: count it so, or leave such a line out of the sum.
4. **Decimal quantities** (vrac) count in the amount and are never a gift (whole pieces only, as today).
5. **A one-line cart** goes through `lineAlone`; the price call of a line shows a gift only when it already reads the offers
   (no query more): keep both rules.
6. **Returns**: every line is a condition, the rule by ticket already covers it. An exchange is priced as a new ticket.
7. **The stamp** is not in the cart pass (READ): nothing to take out there; check the invoice path before saying so.
8. **Speed proofs need the charger in**: on battery this machine runs the suite in 38 minutes instead of 14 and the 150 ms
   tests may fail.
