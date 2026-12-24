package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.BadgeScanLog;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.model.enumeration.GrantedBy;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.exception.TillRightRequiredException;
import com.digithink.zsretail.store.exception.TillRightRequiredException.Reason;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * Till authorisation, step D (3.1.0): the server's check of the till rights on the requests (TillRightsGuard), with the
 * real TillGrantService and BadgeService over in-memory grants and scan log. The matrix of a sale, a pending save and
 * completion, and a return: the role's right, a badge's grant (used once, of its action and session, not expired), the
 * discounts that need nothing, what a pending ticket held, and each refusal with its reason and line.
 */
class TillRightsGuardTest {

	private static final BadgePermission LINE = BadgePermission.APPLY_LINE_DISCOUNT;
	private static final BadgePermission TOTAL = BadgePermission.APPLY_TOTAL_DISCOUNT;
	private static final BadgePermission RETURN = BadgePermission.MAKE_RETURN;

	private InMemoryTillRights rights;
	private TillRightsGuard guard;
	private final CashierSession session = session(7L);
	private final UserAccount cashier = user("cashier", "POS_USER");
	private final UserAccount holder = user("chef", "CHEF_CAISSE", LINE, TOTAL, RETURN);
	private final UserAccount responsible = user("responsible", "RESPONSIBLE", LINE, TOTAL, RETURN);

	@BeforeEach
	void setUp() {
		rights = new InMemoryTillRights();
		guard = rights.guard;
	}

	private static CashierSession session(long id) {
		CashierSession session = new CashierSession();
		session.setId(id);
		session.setSessionNumber("SESSION" + id);
		return session;
	}

	private static UserAccount user(String login, String roleName, BadgePermission... held) {
		UserAccount user = new UserAccount();
		user.setUsername(login);
		user.setId((long) login.hashCode());
		AppRole role = new AppRole(roleName, roleName, "POS_USER".equals(roleName));
		role.setPermissions(new HashSet<>(Arrays.asList("read:cashier-interface")));
		for (BadgePermission action : held) {
			role.getPermissions().add(action.key());
		}
		user.setAppRole(role);
		return user;
	}

	private static ProcessSaleRequestDTO.SaleLineDTO line(long itemId, String source, Double percentage, Double amount) {
		ProcessSaleRequestDTO.SaleLineDTO line = new ProcessSaleRequestDTO.SaleLineDTO();
		line.setItemId(itemId);
		line.setDiscountSource(source);
		line.setDiscountPercentage(percentage);
		line.setDiscountAmount(amount);
		line.setQuantity(java.math.BigDecimal.ONE);
		line.setUnitPrice(20.0);
		return line;
	}

	private static ProcessSaleRequestDTO sale(ProcessSaleRequestDTO.SaleLineDTO... lines) {
		ProcessSaleRequestDTO request = new ProcessSaleRequestDTO();
		request.setLines(new ArrayList<>(Arrays.asList(lines)));
		return request;
	}

	private static ProcessSaleRequestDTO withHeader(ProcessSaleRequestDTO request, String source, Double percentage,
			Double amount) {
		request.setDiscountSource(source);
		request.setDiscountPercentage(percentage);
		request.setDiscountAmount(amount);
		return request;
	}

	private TillRightRequiredException refused(Runnable request) {
		return assertThrows(TillRightRequiredException.class, request::run);
	}

	private void checkSale(ProcessSaleRequestDTO request, UserAccount user) {
		guard.checkSale(request, user, session, null, "SALE T1");
	}

	// ─── Sales ─────────────────────────────────────────────────────

	@Test
	@DisplayName("Role holding the rights: manual line and header discounts pass, no grant; one ROLE row per action and request")
	void roleRightPasses() {
		ProcessSaleRequestDTO request = withHeader(sale(line(1, "MANUAL", 10.0, 2.0), line(2, "MANUAL", null, 1.5),
				line(3, null, null, null)), "MANUAL", 5.0, 3.0);

		assertDoesNotThrow(() -> checkSale(request, holder));

		assertEquals(2, rights.log.size(), "APPLY_LINE_DISCOUNT once (two lines), APPLY_TOTAL_DISCOUNT once");
		assertEquals(Arrays.asList(LINE, TOTAL), Arrays.asList(rights.log.get(0).getFunctionality(),
				rights.log.get(1).getFunctionality()));
		for (BadgeScanLog row : rights.log) {
			assertEquals(GrantedBy.ROLE, row.getGrantedBy());
			assertSame(holder, row.getScannedBy());
			assertSame(holder, row.getScannedUser());
			assertNull(row.getScannedBadgeCode());
			assertEquals(7L, row.getSessionId());
		}
		assertTrue(rights.grants.isEmpty());
	}

	@Test
	@DisplayName("Without the right and without a grant: 403 for the first manual line, its index; then for the header")
	void noRightNoGrant() {
		rights.promotion(50, true);
		ProcessSaleRequestDTO request = sale(promoted(1, 50L, 20.0), line(2, "MANUAL", 10.0, 1.0));
		TillRightRequiredException lineRefused = refused(() -> checkSale(request, cashier));
		assertEquals(LINE, lineRefused.getAction());
		assertEquals(Reason.NO_GRANT, lineRefused.getReason());
		assertEquals(Integer.valueOf(1), lineRefused.getLineIndex());
		assertEquals(1, lineRefused.body().get("lineIndex"));
		assertEquals("APPLY_LINE_DISCOUNT", lineRefused.body().get("action"));

		TillRightRequiredException headerRefused = refused(
				() -> checkSale(withHeader(sale(line(1, null, null, null)), "MANUAL", null, 5.0), cashier));
		assertEquals(TOTAL, headerRefused.getAction());
		assertNull(headerRefused.getLineIndex());
		assertTrue(rights.log.isEmpty());
	}

	@Test
	@DisplayName("3.12.0: a line said manual to the price calculation gets nothing at the sale: its discount asks the right, whatever the"
			+ " request adds (the flag, a promotion, a free piece)")
	void saidManualOpensNothing() throws Exception {
		rights.promotion(50, true);
		ProcessSaleRequestDTO.SaleLineDTO line = new com.fasterxml.jackson.databind.ObjectMapper()
				.configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
				.readValue("{\"itemId\":1,\"quantity\":1,\"unitPrice\":20,\"discountSource\":\"MANUAL\",\"manualDiscount\":true,"
						+ "\"discountPercentage\":10,\"discountAmount\":2,\"promotionId\":50,\"freeQuantity\":1}",
						ProcessSaleRequestDTO.SaleLineDTO.class);
		TillRightRequiredException refused = refused(() -> checkSale(sale(line), cashier));
		assertEquals(LINE, refused.getAction());
		assertEquals(Integer.valueOf(0), refused.getLineIndex());
		assertDoesNotThrow(() -> checkSale(sale(line), holder), "the role's right");
	}

	private static ProcessSaleRequestDTO.SaleLineDTO promoted(long itemId, Long promotionId, Double percentage) {
		ProcessSaleRequestDTO.SaleLineDTO line = line(itemId, "PROMOTION", percentage, 1.0);
		line.setPromotionId(promotionId);
		return line;
	}

	@Test
	@DisplayName("Sources the server verifies need nothing: an active promotion, the item's price list (not a larger percentage), a cart promotion; no discount at all needs nothing either")
	void verifiedSourcesNeedNothing() {
		rights.promotion(50, true);
		rights.promotion(60, true);
		rights.priceListDiscounts.put(2L, 5.0);
		rights.priceListDiscounts.put(3L, 8.0);
		ProcessSaleRequestDTO request = sale(promoted(1, 50L, 100.0), line(2, "SALES_DISCOUNT", 5.0, 1.0),
				line(3, "SALES_PRICE", 8.0, 0.5), line(4, null, null, null), line(5, "MANUAL", 0.0, 0.0),
				line(6, "FOO", null, null));
		withHeader(request, "PROMOTION", 10.0, 8.0).setPromotionId(60L);
		assertDoesNotThrow(() -> checkSale(request, cashier));
		assertTrue(rights.log.isEmpty());
	}

	@Test
	@DisplayName("A price list source is verified for the customer the till priced for: the request's, else the default customer (as POST /price-calculate)")
	void priceListCustomer() {
		com.digithink.zsretail.core.model.Customer passenger = new com.digithink.zsretail.core.model.Customer();
		rights.defaultCustomer = passenger;
		rights.priceListDiscounts.put(2L, 5.0);
		assertDoesNotThrow(() -> checkSale(sale(line(2, "SALES_DISCOUNT", 5.0, 1.0)), cashier));
		assertEquals(java.util.Collections.singletonList(passenger), rights.pricedFor, "no customer id: the default one");
	}

	@Test
	@DisplayName("A source missing, unknown or not verified counts as MANUAL: 403 NO_GRANT for the line, passes on the role's right or a grant")
	void unverifiedSourcesCountAsManual() {
		rights.promotion(51, false); // inactive
		rights.priceListDiscounts.put(12L, 5.0);
		Object[][] rows = {
				{ line(10, null, 10.0, 1.0), "no source" },
				{ line(10, "FOO", 10.0, 1.0), "an unknown source" },
				{ line(10, "", null, 1.0), "an empty source" },
				{ promoted(10, null, 10.0), "PROMOTION without a promotion" },
				{ promoted(10, 999L, 10.0), "PROMOTION of an unknown promotion" },
				{ promoted(10, 51L, 10.0), "PROMOTION of an inactive promotion" },
				{ line(11, "SALES_DISCOUNT", 5.0, 1.0), "SALES_DISCOUNT on an item without a price list discount" },
				{ line(12, "SALES_DISCOUNT", 7.0, 1.0), "SALES_DISCOUNT above the price list's 5%" },
				{ line(12, "SALES_PRICE", 9.0, 1.0), "SALES_PRICE above the price list's 5%" },
		};
		for (Object[] row : rows) {
			ProcessSaleRequestDTO.SaleLineDTO line = (ProcessSaleRequestDTO.SaleLineDTO) row[0];
			TillRightRequiredException refused = refused(() -> checkSale(sale(line), cashier));
			assertEquals(LINE, refused.getAction(), (String) row[1]);
			assertEquals(Reason.NO_GRANT, refused.getReason(), (String) row[1]);
			assertEquals(Integer.valueOf(0), refused.getLineIndex(), (String) row[1]);

			assertDoesNotThrow(() -> checkSale(sale(line), holder), (String) row[1] + ", role's right");
			line.setTillGrant(rights.grant(LINE, 7L, cashier, responsible));
			assertDoesNotThrow(() -> checkSale(sale(line), cashier), (String) row[1] + ", a grant");
		}
		// the header: a discount without a source, or a cart promotion that is not one, needs the total right
		ProcessSaleRequestDTO noSource = withHeader(sale(line(1, null, null, null)), null, null, 5.0);
		assertEquals(TOTAL, refused(() -> checkSale(noSource, cashier)).getAction());
		ProcessSaleRequestDTO fakeCart = withHeader(sale(line(1, null, null, null)), "PROMOTION", 10.0, 5.0);
		fakeCart.setPromotionId(999L);
		assertEquals(TOTAL, refused(() -> checkSale(fakeCart, cashier)).getAction());
	}

	@Test
	@DisplayName("A pending ticket of before (its lines stored without a source): recalled unchanged, its discounts count as MANUAL and pass on what it held; a larger one asks")
	void oldPendingWithoutSources() {
		rights.storedLines.add(stored(1, 10.0, 2.0)); // no source, as before this fix
		SalesHeader held = pending(null, null);
		assertDoesNotThrow(() -> guard.checkSale(sale(line(1, null, 10.0, 2.0)), cashier, session, held, "SALE P40"),
				"no re-ask for the discount it held");
		assertTrue(rights.log.isEmpty());
		assertEquals(LINE, refused(() -> guard.checkSale(sale(line(1, null, 12.0, 2.4)), cashier, session, held,
				"SALE P40")).getAction());
	}

	@Test
	@DisplayName("A badge's grant per discounted line and for the header: passes, each used once, BADGE rows with the owner and the session")
	void grantsPass() {
		ProcessSaleRequestDTO.SaleLineDTO first = line(1, "MANUAL", 10.0, 2.0);
		ProcessSaleRequestDTO.SaleLineDTO second = line(2, "MANUAL", null, 1.0);
		first.setTillGrant(rights.grant(LINE, 7L, cashier, responsible));
		second.setTillGrant(rights.grant(LINE, 7L, cashier, responsible));
		ProcessSaleRequestDTO request = withHeader(sale(first, second), "MANUAL", 5.0, 3.0);
		request.setTillGrant(rights.grant(TOTAL, 7L, cashier, responsible));

		assertDoesNotThrow(() -> checkSale(request, cashier));

		assertTrue(rights.grants.values().stream().allMatch(g -> g.getConsumedAt() != null && "SALE T1".equals(
				g.getConsumedByRef())));
		assertEquals(3, rights.log.size());
		for (BadgeScanLog row : rights.log) {
			assertEquals(GrantedBy.BADGE, row.getGrantedBy());
			assertSame(cashier, row.getScannedBy());
			assertSame(responsible, row.getScannedUser());
			assertEquals("B-responsible", row.getScannedBadgeCode());
			assertEquals(7L, row.getSessionId());
			assertTrue(row.getSuccess());
		}

		// the same tokens again: used
		TillRightRequiredException again = refused(() -> checkSale(request, cashier));
		assertEquals(Reason.GRANT_USED, again.getReason());
		assertEquals(Integer.valueOf(0), again.getLineIndex());
	}

	@Test
	@DisplayName("Grants that do not count: another action, another session, expired, unknown, used by another request first")
	void grantsRefused() {
		ProcessSaleRequestDTO.SaleLineDTO wrongAction = line(1, "MANUAL", 10.0, 2.0);
		wrongAction.setTillGrant(rights.grant(TOTAL, 7L, cashier, responsible));
		assertEquals(Reason.GRANT_OTHER_ACTION, refused(() -> checkSale(sale(wrongAction), cashier)).getReason());

		ProcessSaleRequestDTO.SaleLineDTO otherSession = line(1, "MANUAL", 10.0, 2.0);
		otherSession.setTillGrant(rights.grant(LINE, 8L, cashier, responsible));
		assertEquals(Reason.GRANT_OTHER_SESSION, refused(() -> checkSale(sale(otherSession), cashier)).getReason());
		assertEquals(Reason.GRANT_OTHER_SESSION, refused(() -> guard.checkSale(sale(otherSession), cashier, null, null,
				"SALE T1")).getReason(), "no open session: a grant never counts");

		ProcessSaleRequestDTO.SaleLineDTO expired = line(1, "MANUAL", 10.0, 2.0);
		expired.setTillGrant(rights.grant(LINE, 7L, cashier, responsible));
		rights.last().setExpiresAt(rights.last().getIssuedAt());
		assertEquals(Reason.GRANT_EXPIRED, refused(() -> checkSale(sale(expired), cashier)).getReason());

		ProcessSaleRequestDTO.SaleLineDTO unknown = line(1, "MANUAL", 10.0, 2.0);
		unknown.setTillGrant("not-a-token");
		assertEquals(Reason.GRANT_UNKNOWN, refused(() -> checkSale(sale(unknown), cashier)).getReason());

		ProcessSaleRequestDTO.SaleLineDTO raced = line(1, "MANUAL", 10.0, 2.0);
		raced.setTillGrant(rights.grant(LINE, 7L, cashier, responsible));
		rights.racesLost = 1;
		assertEquals(Reason.GRANT_USED, refused(() -> checkSale(sale(raced), cashier)).getReason());

		assertTrue(rights.log.isEmpty(), "no pass logged");
	}

	@Test
	@DisplayName("A role holding only the line right: its lines pass (ROLE), the header still needs a grant")
	void rightsAreSeparate() {
		UserAccount linesOnly = user("lines", "LINES_ONLY", LINE);
		ProcessSaleRequestDTO request = withHeader(sale(line(1, "MANUAL", 10.0, 2.0)), "MANUAL", 5.0, 3.0);
		TillRightRequiredException header = refused(() -> checkSale(request, linesOnly));
		assertEquals(TOTAL, header.getAction());
		request.setTillGrant(rights.grant(TOTAL, 7L, linesOnly, responsible));
		assertDoesNotThrow(() -> checkSale(request, linesOnly));
		assertEquals(Arrays.asList(GrantedBy.ROLE, GrantedBy.ROLE, GrantedBy.BADGE),
				Arrays.asList(rights.log.get(0).getGrantedBy(), rights.log.get(1).getGrantedBy(),
						rights.log.get(2).getGrantedBy()), "the refused request logged its ROLE pass, rolled back with it");
	}

	// ─── Pending tickets ───────────────────────────────────────────

	private static SalesLine stored(long itemId, Double percentage, Double amount) {
		Item item = new Item();
		item.setId(itemId);
		SalesLine line = new SalesLine();
		line.setItem(item);
		line.setDiscountPercentage(percentage);
		line.setDiscountAmount(amount);
		return line;
	}

	private static SalesHeader pending(Double percentage, Double amount) {
		SalesHeader header = new SalesHeader();
		header.setId(40L);
		header.setDiscountPercentage(percentage);
		header.setDiscountAmount(amount);
		return header;
	}

	@Test
	@DisplayName("Pending ticket saved again or completed: a discount it held passes (not a larger percentage, or not a larger amount); a new or larger one needs the right")
	void pendingCredit() {
		rights.storedLines.addAll(Arrays.asList(stored(1, 10.0, 2.0), stored(2, null, 1.5)));
		SalesHeader held = pending(5.0, 3.0);

		ProcessSaleRequestDTO same = withHeader(sale(line(1, "MANUAL", 10.0, 2.0), line(2, "MANUAL", null, 1.5)),
				"MANUAL", 5.0, 3.0);
		assertDoesNotThrow(() -> guard.checkSale(same, cashier, session, held, "SALE P40"));
		ProcessSaleRequestDTO moreItems = withHeader(sale(line(1, "MANUAL", 10.0, 4.0)), "MANUAL", 2.5, 3.0);
		moreItems.getLines().get(0).setQuantity(new java.math.BigDecimal("2"));
		assertDoesNotThrow(() -> guard.checkSale(moreItems, cashier, session, held, "SALE P40"),
				"same rate on more pieces; same amount on a larger total");
		assertTrue(rights.log.isEmpty(), "authorised and logged when the ticket was stored");

		TillRightRequiredException larger = refused(() -> guard.checkSale(sale(line(1, "MANUAL", 15.0, 3.0)), cashier,
				session, held, "SALE P40"));
		assertEquals(LINE, larger.getAction());
		TillRightRequiredException newLine = refused(() -> guard.checkSale(sale(line(3, "MANUAL", 5.0, 1.0)), cashier,
				session, held, "SALE P40"));
		assertEquals(Integer.valueOf(0), newLine.getLineIndex());
		TillRightRequiredException largerHeader = refused(() -> guard.checkSale(
				withHeader(sale(line(9, null, null, null)), "MANUAL", 8.0, 6.0), cashier, session, held, "SALE P40"));
		assertEquals(TOTAL, largerHeader.getAction());
		TillRightRequiredException newTicket = refused(() -> guard.checkSale(same, cashier, session, null, "SALE T2"));
		assertEquals(LINE, newTicket.getAction(), "a new ticket is credited nothing");
	}

	/** A price with VAT of 11.900 at 19 %. */
	private static ProcessSaleRequestDTO.SaleLineDTO priced(String source, String quantity, Double percentage, Double amount) {
		ProcessSaleRequestDTO.SaleLineDTO line = line(2, source, percentage, amount);
		line.setQuantity(new java.math.BigDecimal(quantity));
		line.setUnitPrice(10.0);
		line.setVatPercent(19);
		return line;
	}

	@Test
	@DisplayName("3.12.0, an amount under SALES_DISCOUNT or SALES_PRICE: not more than the percentage of the line, sent or, alone,"
			+ " listed, to the millime; every amount the till computes passes")
	void amountOfThePriceList() {
		rights.priceListDiscounts.put(2L, 20.0);
		for (String source : new String[] { "SALES_DISCOUNT", "SALES_PRICE" }) {
			for (Object[] row : new Object[][] { { "1", 20.0, 2.38 }, { "3", 20.0, 7.14 }, { "1", null, 2.38 }, { "3", null, 7.14 },
					{ "1", null, 2.3809 }, { "0.333", 20.0, 3.963 * 0.2 }, { "1", 10.0, 1.19 }, { "1", 20.0, null },
					{ "3", 20.0, 4.76 } /* on hold, a free piece */ }) {
				assertDoesNotThrow(() -> checkSale(sale(priced(source, (String) row[0], (Double) row[1], (Double) row[2])), cashier),
						Arrays.toString(row));
			}
			for (Object[] row : new Object[][] { { "1", 20.0, 2.382 }, { "1", 20.0, 11.9 }, { "3", 20.0, 7.142 }, { "1", null, 2.382 },
					{ "3", null, 7.142 }, { "1", 10.0, 2.38 }, { "0.333", 20.0, 0.795 } }) {
				assertEquals(LINE, refused(() -> checkSale(sale(priced(source, (String) row[0], (Double) row[1], (Double) row[2])),
						cashier)).getAction(), Arrays.toString(row));
			}
		}
		ProcessSaleRequestDTO.SaleLineDTO noPrice = priced("SALES_DISCOUNT", "1", 20.0, 2.38);
		noPrice.setUnitPrice(null);
		refused(() -> checkSale(sale(noPrice), cashier));
		java.util.Random random = new java.util.Random(5);
		for (int i = 0; i < 2000; i++) { // Payment.vue, lineAmountsInclVat
			boolean whole = random.nextBoolean();
			double quantity = whole ? 1 + random.nextInt(50) : (1 + random.nextInt(9000)) / 1000.0;
			double unit = random.nextInt(3_000_000) / 1190.0;
			double gross = whole ? unit * quantity * 1.19 : Math.round(unit * 1.19 * quantity * 1000) / 1000.0;
			ProcessSaleRequestDTO.SaleLineDTO line = priced("SALES_DISCOUNT", whole ? "" + (int) quantity : "" + quantity, 20.0,
					gross * 0.2);
			line.setUnitPrice(unit);
			assertDoesNotThrow(() -> checkSale(sale(line), cashier), line.toString());
		}
	}

	@Test
	@DisplayName("3.12.0, a held ticket: the percentage it held with a larger amount asks the right, any source; its amount alone not above"
			+ " the held one passes")
	void amountOfAHeldTicket() {
		rights.storedLines.add(stored(2, 10.0, 1.19));
		SalesHeader held = pending(null, null);
		for (String source : new String[] { "MANUAL", "SALES_DISCOUNT" }) {
			for (ProcessSaleRequestDTO.SaleLineDTO line : Arrays.asList(priced(source, "1", 10.0, 1.19), priced(source, "4", 10.0, 4.76),
					priced(source, "1", null, 1.19))) {
				assertDoesNotThrow(() -> guard.checkSale(sale(line), cashier, session, held, "SALE P40"), line.toString());
			}
			for (ProcessSaleRequestDTO.SaleLineDTO line : Arrays.asList(priced(source, "1", 10.0, 1.192), priced(source, "1", 10.0, 9.0),
					priced(source, "1", null, 1.192))) {
				assertEquals(LINE, refused(() -> guard.checkSale(sale(line), cashier, session, held, "SALE P40")).getAction(),
						line.toString());
			}
		}
	}

	// ─── Returns ───────────────────────────────────────────────────

	@Test
	@DisplayName("A return: the role's right (ROLE), a MAKE_RETURN grant (BADGE, once), else 403 MAKE_RETURN")
	void returns() {
		ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
		request.setTicketNumber("T1");
		assertDoesNotThrow(() -> guard.checkReturn(request, holder, session, "RETURN of T1"));
		assertEquals(GrantedBy.ROLE, rights.log.get(0).getGrantedBy());
		assertEquals(RETURN, rights.log.get(0).getFunctionality());

		TillRightRequiredException none = refused(() -> guard.checkReturn(request, cashier, session, "RETURN of T1"));
		assertEquals(RETURN, none.getAction());
		assertEquals(Reason.NO_GRANT, none.getReason());

		request.setTillGrant(rights.grant(RETURN, 7L, cashier, responsible));
		assertDoesNotThrow(() -> guard.checkReturn(request, cashier, session, "RETURN of T1"));
		assertEquals(GrantedBy.BADGE, rights.log.get(1).getGrantedBy());
		assertEquals("RETURN of T1", rights.last().getConsumedByRef());
		assertEquals(Reason.GRANT_USED, refused(() -> guard.checkReturn(request, cashier, session, "RETURN of T1"))
				.getReason());
	}

	private static UserAccount owner(long id, String username, BadgePermission... held) {
		com.digithink.zsretail.core.model.AppRole role = new com.digithink.zsretail.core.model.AppRole(username, username,
				false);
		role.setPermissions(new java.util.HashSet<>());
		for (BadgePermission right : held) {
			role.getPermissions().add(right.key());
		}
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(username);
		user.setActive(true);
		user.setAppRole(role);
		return user;
	}

	/** A return's two checks, as ReturnHeaderService makes them. */
	private void checkBoth(ProcessReturnRequestDTO request, BadgePermission type, UserAccount user) {
		guard.checkReturn(request, user, session, "RETURN of T1");
		guard.checkReturnType(request, type, user, session, "RETURN of T1");
	}

	@Test
	@DisplayName("3.9.1, a return's type: the role's right (ROLE); else its own grant, once (BADGE); MAKE_RETURN alone never"
			+ " opens it, and one type never opens the other")
	void returnTypes() {
		UserAccount returnsOnly = owner(40, "amira", RETURN);
		UserAccount cashToo = owner(41, "sami", RETURN, BadgePermission.CASH_REFUND);
		for (BadgePermission type : BadgePermission.RETURN_TYPES) {
			ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
			TillRightRequiredException none = refused(() -> checkBoth(request, type, returnsOnly));
			assertEquals(type, none.getAction());
			assertEquals(Reason.NO_GRANT, none.getReason());

			request.setTypeGrant(rights.grant(type, 7L, returnsOnly, responsible));
			rights.log.clear();
			assertDoesNotThrow(() -> checkBoth(request, type, returnsOnly));
			assertEquals(2, rights.log.size());
			assertEquals(GrantedBy.ROLE, rights.log.get(0).getGrantedBy(), "the return: the cashier's own right");
			assertEquals(GrantedBy.BADGE, rights.log.get(1).getGrantedBy());
			assertEquals(type, rights.log.get(1).getFunctionality());
			assertEquals(Reason.GRANT_USED, refused(() -> checkBoth(request, type, returnsOnly)).getReason());
		}
		assertDoesNotThrow(() -> checkBoth(new ProcessReturnRequestDTO(), BadgePermission.CASH_REFUND, cashToo));
		assertEquals(BadgePermission.ISSUE_RETURN_VOUCHER, refused(() -> checkBoth(new ProcessReturnRequestDTO(),
				BadgePermission.ISSUE_RETURN_VOUCHER, cashToo)).getAction());
	}

	@Test
	@DisplayName("3.9.1, one scan for one return: the badge used for MAKE_RETURN covers the type when its owner's role holds it"
			+ " (two BADGE rows, one grant); an owner without it: 403 of the type; never from the request itself")
	void oneScanForOneReturn() throws Exception {
		UserAccount nothing = owner(42, "cashier9");
		UserAccount full = owner(43, "karim", RETURN, BadgePermission.CASH_REFUND);
		UserAccount returnsOnly = owner(44, "lea", RETURN);
		ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
		request.setTillGrant(rights.grant(RETURN, 7L, nothing, full));
		int grants = rights.grants.size();
		rights.log.clear();
		assertDoesNotThrow(() -> checkBoth(request, BadgePermission.CASH_REFUND, nothing));
		assertEquals(grants, rights.grants.size());
		assertEquals(java.util.Arrays.asList(RETURN, BadgePermission.CASH_REFUND), rights.log.stream()
				.map(row -> row.getFunctionality()).collect(java.util.stream.Collectors.toList()));
		rights.log.forEach(row -> {
			assertEquals(GrantedBy.BADGE, row.getGrantedBy());
			assertEquals("karim", row.getScannedUser().getUsername());
		});

		ProcessReturnRequestDTO other = new ProcessReturnRequestDTO();
		other.setTillGrant(rights.grant(RETURN, 7L, nothing, returnsOnly));
		assertEquals(BadgePermission.CASH_REFUND,
				refused(() -> checkBoth(other, BadgePermission.CASH_REFUND, nothing)).getAction());

		// the same request object checked again by a role holding MAKE_RETURN: the earlier badge counts no more
		assertEquals(BadgePermission.CASH_REFUND,
				refused(() -> checkBoth(request, BadgePermission.CASH_REFUND, returnsOnly)).getAction());

		com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper()
				.configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
		org.junit.jupiter.api.Assertions.assertNull(json.readValue(
				"{\"ticketNumber\":\"T1\",\"returnGrantUsed\":{\"badgeCode\":\"X\"}}", ProcessReturnRequestDTO.class)
				.getReturnGrantUsed(), "set by the server only");
		assertFalse(json.writeValueAsString(request).contains("returnGrantUsed"));
	}

	// ─── Grants ────────────────────────────────────────────────────

	@Test
	@DisplayName("The grant of a scan: only for an action checked on its request and with a session; a random token, its SHA-256 kept; TILL_GRANT_MAX_MINUTES (240 when absent or not positive)")
	void issue() {
		assertNull(rights.grant(BadgePermission.CONSULT_CUSTOMER_LIST, 7L, cashier, responsible), "the customer list");
		assertNull(rights.grant(LINE, null, cashier, responsible), "no open session");

		String token = rights.grant(LINE, 7L, cashier, responsible);
		assertNotNull(token);
		assertEquals(43, token.length(), "32 bytes, base64url without padding");
		assertEquals(TillGrantService.hash(token), rights.last().getTokenHash());
		assertEquals(64, rights.last().getTokenHash().length());
		assertTrue(!rights.last().getTokenHash().contains(token));
		assertEquals(240, java.time.Duration.between(rights.last().getIssuedAt(), rights.last().getExpiresAt())
				.toMinutes());
		assertTrue(!token.equals(rights.grant(LINE, 7L, cashier, responsible)), "a new token per scan");

		rights.settings.put(TillGrantService.MAX_MINUTES, "30");
		rights.grant(LINE, 7L, cashier, responsible);
		assertEquals(30, java.time.Duration.between(rights.last().getIssuedAt(), rights.last().getExpiresAt())
				.toMinutes());
		for (String invalid : new String[] { "0", "-5", "abc", "" }) {
			rights.settings.put(TillGrantService.MAX_MINUTES, invalid);
			rights.grant(LINE, 7L, cashier, responsible);
			assertEquals(240, java.time.Duration.between(rights.last().getIssuedAt(), rights.last().getExpiresAt())
					.toMinutes(), invalid);
		}
		List<String> hashes = new ArrayList<>();
		rights.grants.values().forEach(g -> hashes.add(g.getTokenHash()));
		assertEquals(hashes.size(), new HashSet<>(hashes).size());
	}

	@Test
	@DisplayName("The comparison of a discount with the one held: a percentage with a percentage, else an amount with an amount")
	void notAbove() {
		assertTrue(TillRightsGuard.notAbove(10.0, 5.0, 10.0, 2.0));
		assertTrue(TillRightsGuard.notAbove(9.9995, null, 10.0, null));
		assertTrue(TillRightsGuard.notAbove(null, 2.0, null, 2.0));
		assertTrue(TillRightsGuard.notAbove(15.0, 1.0, 10.0, 2.0), "a larger rate on fewer pieces: not more money");
		assertTrue(!TillRightsGuard.notAbove(15.0, 3.0, 10.0, 2.0));
		assertTrue(!TillRightsGuard.notAbove(null, 2.5, null, 2.0));
		assertTrue(!TillRightsGuard.notAbove(10.0, null, null, null));
		assertTrue(TillRightsGuard.discounted(null, 0.01));
		assertTrue(TillRightsGuard.discounted(10.0, null));
		assertTrue(!TillRightsGuard.discounted(0.0005, null));
		assertTrue(!TillRightsGuard.discounted(null, null));
	}
}
