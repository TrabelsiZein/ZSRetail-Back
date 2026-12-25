# Topics 4 and 5 of 3.12.0: the amount per piece and the linked offers

Written 2026-12-25 on `feature/linked-promotions` (from `feature/progressive-promotion`). What is built is described in
`docs/modules/promotion.md` ("A fixed amount per piece", "Linked offers") and `docs/modules/badge-permissions.md` ("A return
without the gift"). This file keeps the decisions and what is left.

## The offers

| | Offer | State |
|---|---|---|
| 4a | not handed yet | waits for Zein; what its build needs: `linked-promotions-4a.md` |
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

## What was decided while building (to confirm)

1. **The line that receives a gift is at its public price** for its other pieces, as a line given a free piece by "buy A,
   get B". 3 pieces at 100, a member at -20 %, one piece free: 200 (the gift, the two others at 100), not 160. The line's
   price without the offer is 240: the gift is kept. With a member at -40 % (180) the line keeps the member's price and the
   offer is used.
2. **A gift at a percentage is one amount for the line under the offer**: the line's own promotion on its other pieces is in
   the amount and is no longer named on the ticket line. A free gift keeps the line's promotion on the paid pieces.
3. **A line holds the gift of one offer**; a line with a "buy A, get B" is held too, as one with an "N+M".
4. **"The gift is returned"**: its ticket line wholly returned. For a gift at a percentage that is the whole line, its other
   pieces too.
5. **A line with a typed discount still buys** (it is counted in A), as it buys a "buy A, get B" today.
6. **The price call of one line** shows the gift only when it already reads the "buy A, get B": no query more. The cart pass
   sets the line.
7. **"A + B gives C" is a linked offer with a second list to buy** (parts `BUY_2`), not another kind of promotion: the same
   save, the same pass, the same answer. A and B are two different pieces.
8. **The right's script** gives `till:return-with-gift` back to ADMIN and RESPONSIBLE each time it is run.

## Left

- The front: the form of a linked offer, the till's messages (`linkedOffers`), the badge for `RETURN_WITH_GIFT`.
- The list's filter "by article" and the admin page "the promotions of an item" do not list a linked offer.
- The form's example (`POST /promotion/example`) does not know a linked offer.
- 4a.
