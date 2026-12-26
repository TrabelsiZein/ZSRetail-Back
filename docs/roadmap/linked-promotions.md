# Topics 4 and 5 of 3.12.0: the amount per piece and the linked offers

Written 2026-12-25 on `feature/linked-promotions` (from `feature/progressive-promotion`). What is built is described in
`docs/modules/promotion.md` ("A fixed amount per piece", "Linked offers") and `docs/modules/badge-permissions.md` ("A return
without the gift"). This file keeps the decisions and what is left.

## The offers

| | Offer | State |
|---|---|---|
| 4a | the ticket reaches an amount: one piece of B free or at a percentage, once per ticket | back end built (2026-12-26) |
| 4b | for N pieces of A, one piece of B free or at a percentage; one piece of B per N of A, repeated | back end built |
| 4c | a fixed amount per piece | back end built |
| 5 | A + B gives C free, once per ticket | back end built |

## Zein's answers of 2026-12-25

- A cart of one item on several lines: its pieces are counted together (step 0, `docs/deploy-note.md`).
- Today's "buy A, get B" stays exactly as it is; the new offers have their own pass.
- A line held by an "N+M" or a progressive promotion is never the gift line: the gift goes to the cheapest piece of the other
  lines. Not for a typed discount: the gift does not jump; when the cheapest piece is on a line with a typed discount there is
  no gift, and the reason says the typed discount must be removed (else 1 % typed on the cheap piece makes the dear one free).
- A gift piece whose own promotion is better keeps it, and the offer is used: no jump.
- One rule for the returns: on a ticket that holds a gift, the return of any other line asks the responsible's badge while a
  gift is not returned; the same for an exchange. One new till right.
- No Excel import for the groups now.
- A piece is never both condition and gift of the same offer, but a group may be both. When groups overlap, the gift is the
  cheapest piece that leaves the condition complete.
- Nothing of 3.12.0 is delivered before all these offers are merged; the hold by version stays.

## What was decided while building (Zein's answers: point 1 no, corrected; points 2 to 7 accepted; point 8 corrected)

1. **A free gift takes no discount away from the other pieces of its line**: one discount per piece. 3 pieces at 100, a member
   at -20 %, one piece free: 160, on one line or on several; 2 pieces at 100 with their own 20 %, one free: 80. Today's "buy
   A, get B" follows the same rule since 2026-12-26 (it gave 200, and 240 for one piece of 3 at -50 % with their own 20 %).
2. **A gift at a percentage takes no discount away from the other pieces either**: 3 pieces at 100 with their own 20 %, one at
   -50 %: 80 + 80 + 50 = 210, on one line or on several, the same for a member's or a convention's price. The ticket's line has
   one amount under the offer, the sum of the two. (Built at 240 for a day, the bigger of the two in money: corrected by Zein,
   2026-12-26.) An amount taken once for the line stays whole on the other pieces.
3. **A line holds the gift of one offer**; a line with a "buy A, get B" is held too, as one with an "N+M".
4. **"The gift is returned"**: its ticket line wholly returned. For a gift at a percentage that is the whole line, its other
   pieces too.
5. **A line with a typed discount still buys** (it is counted in A), as it buys a "buy A, get B" today.
6. **The price call of one line** shows the gift only when it already reads the "buy A, get B": no query more. The cart pass
   sets the line.
7. **"A + B gives C" is a linked offer with a second list to buy** (parts `BUY_2`), not another kind of promotion: the same
   save, the same pass, the same answer. A and B are two different pieces.
8. **The right's script** gives `till:return-with-gift` to ADMIN and RESPONSIBLE the first time only; a right taken away
   stays away, and no start gives it back.

## 4a, decided while building (2026-12-26)

1. **The offers by amount come after the other linked offers**: every other gift is given, the amount is the one the ticket
   pays. Between two of them, the second is not given when its gift would take the first below its amount.
2. **The typed discount**: the POS sends `manualDiscountAmount`; without it the line counts for 0 (never a gift the save refuses).
3. **The cheapest piece** is chosen by the server's price, as for the other linked offers: a piece with a typed discount
   is ranked by its price without it, and gives no gift when it is the cheapest (`typedDiscount`).
4. **A discount on the whole ticket**, typed or by a promotion, is not taken off the amount.

## Left

- The front: the form of a linked offer, the till's messages (`linkedOffers`, `missingAmount` for 4a, and `manualDiscountAmount` to send), the badge for `RETURN_WITH_GIFT`.
