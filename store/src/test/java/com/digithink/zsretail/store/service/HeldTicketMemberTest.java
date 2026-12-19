package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;

/**
 * 3.9.1: a ticket put on hold keeps its loyalty member, through the real save (SaleFixture): no point moves until it is
 * paid, the ticket paid carries the member the till sends then, one taken off meanwhile does not stay on the ticket.
 */
class HeldTicketMemberTest {

	private final Map<Long, LoyaltyMember> members = new HashMap<>();
	/** The loyalty calls of a payment, "earn <member>". */
	private final List<String> loyaltyCalls = new ArrayList<>();
	private SaleFixture f;
	private Item a;
	private LoyaltyMember leila;
	private LoyaltyMember omar;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		a = f.item("A", 11.9);
		leila = member(1L);
		omar = member(2L);
		set(f.sales, SalesHeaderService.class, "loyaltyMemberRepository", proxy(LoyaltyMemberRepository.class,
				(m, args) -> "findById".equals(m) ? Optional.ofNullable(members.get(args[0])) : UNHANDLED));
		set(f.sales, SalesHeaderService.class, "loyaltyService", new LoyaltyService() {
			@Override
			public int earnPoints(Long memberId, SalesHeader ticket, CashierSession session, double stamp) {
				loyaltyCalls.add("earn " + memberId);
				return 5;
			}
		});
	}

	private LoyaltyMember member(Long id) {
		LoyaltyMember member = new LoyaltyMember();
		member.setId(id);
		members.put(id, member);
		return member;
	}

	private ProcessSaleRequestDTO request(LoyaltyMember member) {
		ProcessSaleRequestDTO request = f.request(line(a, "1"));
		request.setLoyaltyMemberId(member == null ? null : member.getId());
		return request;
	}

	@Test
	@DisplayName("Put on hold with a member: the ticket keeps it, no point moves; paid, the member earns once")
	void heldThenPaid() throws Exception {
		SalesHeader held = f.sales.savePendingSale(request(leila), f.cashier);
		assertSame(leila, held.getLoyaltyMember());
		assertNull(held.getLoyaltyPointsEarned());
		assertEquals(0, loyaltyCalls.size());

		SalesHeader paid = f.sales.completePendingSale(held.getId(), request(leila), f.cashier);
		assertSame(leila, paid.getLoyaltyMember());
		assertEquals(5, paid.getLoyaltyPointsEarned());
		assertEquals(List.of("earn 1"), loyaltyCalls);
	}

	@Test
	@DisplayName("Put on hold again: the member of that moment, another one or none")
	void heldAgain() throws Exception {
		SalesHeader held = f.sales.savePendingSale(request(null), f.cashier);
		assertNull(held.getLoyaltyMember());
		f.sales.updatePendingSale(held.getId(), request(leila), f.cashier);
		assertSame(leila, held.getLoyaltyMember());
		f.sales.updatePendingSale(held.getId(), request(omar), f.cashier);
		assertSame(omar, held.getLoyaltyMember());
		f.sales.updatePendingSale(held.getId(), request(null), f.cashier);
		assertNull(held.getLoyaltyMember());
		assertEquals(0, loyaltyCalls.size());
	}

	@Test
	@DisplayName("The member taken off before the payment (removed, or deactivated meanwhile): not on the ticket paid")
	void takenOff() throws Exception {
		SalesHeader held = f.sales.savePendingSale(request(leila), f.cashier);
		SalesHeader paid = f.sales.completePendingSale(held.getId(), request(null), f.cashier);
		assertNull(paid.getLoyaltyMember());
		assertEquals(0, loyaltyCalls.size());
	}

	@Test
	@DisplayName("A member unknown to this store: the ticket is put on hold without one")
	void unknown() throws Exception {
		members.remove(1L);
		assertNull(f.sales.savePendingSale(request(leila), f.cashier).getLoyaltyMember());
	}
}
