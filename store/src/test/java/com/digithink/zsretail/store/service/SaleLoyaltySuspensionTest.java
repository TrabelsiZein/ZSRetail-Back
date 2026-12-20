package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.exception.LoyaltyRedeemRefusal;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.InMemoryLoyalty;
import com.digithink.zsretail.store.controller.SalesHeaderAPI;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;

/**
 * 3.10.0, ZEN (docs/modules/loyalty.md, "Suspension of the use of points"), through the real sale save (SaleFixture), the
 * real LoyaltyService and the transactions its methods declare: a sale or a held ticket that uses points is refused and
 * rolled back, so a held ticket stays on hold; the same ticket without points passes and earns.
 */
class SaleLoyaltySuspensionTest {

	private static final LocalDate TODAY = LocalDate.now();

	private final InMemoryLoyalty db = new InMemoryLoyalty(500_000);
	/** "commit" or "rollback", one for each transaction ended. */
	private final List<String> ended = new ArrayList<>();
	private SaleFixture f;
	private SalesHeaderService sales;
	private LoyaltyProgram program;
	private LoyaltyMember member;
	private Item item;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		item = f.item("A", 100.0);
		program = db.program("FID", 1.0, true, null);
		member = db.member("LYL-000001", "SAMI", "BEN", null, true, null);
		member.setLoyaltyPoints(500);
		set(f.sales, SalesHeaderService.class, "loyaltyMemberRepository", db.memberRepository());
		set(f.sales, SalesHeaderService.class, "loyaltyService", db.loyaltyService(null));
		ProxyFactory proxy = new ProxyFactory(f.sales); // what Spring does with @Transactional
		proxy.setProxyTargetClass(true);
		proxy.addAdvice(new TransactionInterceptor(new RecordingTransactions(),
				new AnnotationTransactionAttributeSource()));
		sales = (SalesHeaderService) proxy.getProxy();
	}

	@Test
	@DisplayName("A sale that uses points: refused, rolled back; without points: accepted, points earned; the day after:"
			+ " points used again")
	void sale() throws Exception {
		suspend(TODAY, TODAY);
		LoyaltyRedeemRefusal refused = assertThrows(LoyaltyRedeemRefusal.class,
				() -> sales.processCompleteSale(request(100), f.cashier));
		assertEquals(LoyaltyRedeemRefusal.REDEMPTION_SUSPENDED, refused.getCode());
		assertEquals(List.of("rollback"), ended);
		assertEquals(500, member.getLoyaltyPoints());
		assertTrue(db.transactions.isEmpty());

		sales.processCompleteSale(request(0), f.cashier);
		assertEquals(600, member.getLoyaltyPoints(), "100 earned, none used");

		suspend(TODAY.minusDays(3), TODAY.minusDays(1));
		SalesHeader after = sales.processCompleteSale(request(100), f.cashier);
		assertEquals(100, after.getLoyaltyPointsRedeemed());
		assertEquals(1.0, after.getLoyaltyDeductionAmount());
		assertEquals(List.of("rollback", "commit", "commit"), ended);
	}

	@Test
	@DisplayName("A ticket put on hold before the suspension, paid with points during it: refused and rolled back (it stays"
			+ " on hold); paid without points: accepted, points earned")
	void heldTicket() throws Exception {
		SalesHeader held = sales.savePendingSale(request(0), f.cashier);
		assertEquals(TransactionStatus.PENDING, held.getStatus());
		suspend(TODAY, TODAY.plusDays(30));
		ended.clear();
		assertThrows(LoyaltyRedeemRefusal.class,
				() -> sales.completePendingSale(held.getId(), request(100), f.cashier));
		assertEquals(List.of("rollback"), ended, "the ticket in the database is the one put on hold");
		assertEquals(500, member.getLoyaltyPoints());

		held.setStatus(TransactionStatus.PENDING); // what the rollback gives back (these tables have none)
		SalesHeader paid = sales.completePendingSale(held.getId(), request(0), f.cashier);
		assertEquals(TransactionStatus.COMPLETED, paid.getStatus());
		assertEquals(600, member.getLoyaltyPoints(), "100 earned, none used");
		assertEquals(List.of("rollback", "commit"), ended);
	}

	@Test
	@DisplayName("The ticket of an exchange that uses points (the till never offers it, the API takes them): refused,"
			+ " rolled back; without points: accepted, points earned")
	void exchange() throws Exception {
		suspend(TODAY, TODAY);
		SalesHeader original = new SalesHeader();
		original.setCustomer(new Customer());
		ReturnHeader returned = new ReturnHeader();
		returned.setId(55L);
		returned.setOriginalSalesHeader(original);
		returned.setReturnVoucher(new ReturnVoucher());
		returned.getReturnVoucher().setVoucherNumber("VOU-1");
		LoyaltyRedeemRefusal refused = assertThrows(LoyaltyRedeemRefusal.class,
				() -> sales.processExchangeSale(request(100), f.cashier, returned));
		assertEquals(LoyaltyRedeemRefusal.REDEMPTION_SUSPENDED, refused.getCode());
		assertEquals(500, member.getLoyaltyPoints());

		assertEquals(55L, sales.processExchangeSale(request(0), f.cashier, returned).getExchangeReturnId());
		assertEquals(600, member.getLoyaltyPoints(), "100 earned, none used");
		assertEquals(List.of("rollback", "commit"), ended);
	}

	@Test
	@DisplayName("The till's answer, for a sale and for a held ticket: 400 {error, code, params}")
	void answers() throws Exception {
		SalesHeader held = sales.savePendingSale(request(0), f.cashier);
		suspend(TODAY, TODAY.plusDays(30));
		SalesHeaderAPI api = new SalesHeaderAPI();
		set(api, _BaseController.class, "service", sales);
		set(api, SalesHeaderAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return f.cashier;
			}
		});
		assertRefused(api.processSale(request(100)));
		assertRefused(api.completePendingSale(held.getId(), request(100)));
	}

	// ─── Fixtures ────────────────────────────────────────────────

	private static void assertRefused(ResponseEntity<?> answer) {
		assertEquals(400, answer.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals("LOYALTY_REDEMPTION_SUSPENDED", body.get("code"));
		assertEquals(Map.of("from", TODAY.toString(), "to", TODAY.plusDays(30).toString()), body.get("params"));
	}

	private void suspend(LocalDate from, LocalDate to) {
		program.setRedemptionSuspendedFrom(from);
		program.setRedemptionSuspendedTo(to);
	}

	/** One article at 100 TND with the member; the points as the till sends them: the total and the payment net of them. */
	private ProcessSaleRequestDTO request(int points) {
		ProcessSaleRequestDTO request = f.request(line(item, "1"));
		double total = 100.0 - points * 10 / 1000.0;
		request.setTotalAmount(total);
		request.setPaidAmount(total);
		request.getPayments().get(0).setAmount(total);
		request.setLoyaltyMemberId(member.getId());
		request.setLoyaltyPointsToRedeem(points);
		return request;
	}

	private final class RecordingTransactions extends AbstractPlatformTransactionManager {

		private static final long serialVersionUID = 1L;

		@Override
		protected Object doGetTransaction() {
			return new Object();
		}

		@Override
		protected void doBegin(Object transaction, TransactionDefinition definition) {
			// nothing to open
		}

		@Override
		protected void doCommit(DefaultTransactionStatus status) {
			ended.add("commit");
		}

		@Override
		protected void doRollback(DefaultTransactionStatus status) {
			ended.add("rollback");
		}
	}
}
