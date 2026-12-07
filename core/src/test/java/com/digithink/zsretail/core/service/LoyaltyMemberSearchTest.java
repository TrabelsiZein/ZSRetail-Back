package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.digithink.zsretail.core.dto.LoyaltyMemberDTO;
import com.digithink.zsretail.core.dto.LoyaltyMemberSearchDTO;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.7.0, loyalty members step 1: the member search of the POS (LoyaltyService.searchMembers, GET /loyalty/member/search)
 * and of the Members page (getMembersPage, GET /loyalty/members). A whole card number answers its member alone, read
 * by the card (the name search is not called: the test's repository refuses it); a search answers at most
 * {@link LoyaltyService#SEARCH_LIMIT} members and says when it was cut.
 */
class LoyaltyMemberSearchTest {

	private InMemoryLoyalty db;
	private LoyaltyService service;
	/** The Members page's searches called (findAllBySearchTerm, findAllBySearchTermAndConsent). */
	private final List<String> pageSearches = new ArrayList<>();

	@BeforeEach
	void setUp() {
		db = new InMemoryLoyalty(1);
		service = db.loyaltyService(null);
		LoyaltyMemberRepository members = db.memberRepository();
		InMemoryLoyalty.inject(service, "loyaltyMemberRepository", InMemoryLoyalty.proxy(LoyaltyMemberRepository.class,
				(method, a) -> {
					if (method.startsWith("findAllBySearchTerm")) {
						pageSearches.add(method);
						return new PageImpl<LoyaltyMember>(Collections.emptyList(), (Pageable) a[a.length - 1], 0);
					}
					// the in-memory repository answers by the method's name: any method of that name and arity calls it
					for (java.lang.reflect.Method m : LoyaltyMemberRepository.class.getMethods()) {
						if (m.getName().equals(method) && m.getParameterCount() == a.length) {
							try {
								return m.invoke(members, a);
							} catch (java.lang.reflect.InvocationTargetException e) {
								throw e.getCause() instanceof RuntimeException ? (RuntimeException) e.getCause()
										: new IllegalStateException(e.getCause());
							} catch (IllegalAccessException e) {
								throw new IllegalStateException(e);
							}
						}
					}
					return InMemoryLoyalty.UNHANDLED;
				}));
	}

	private static List<String> cards(LoyaltyMemberSearchDTO answer) {
		return answer.getMembers().stream().map(LoyaltyMemberDTO::getCardNumber).collect(Collectors.toList());
	}

	@Test
	@DisplayName("A whole card number, typed or scanned (spaces around), answers its member alone: exactCard")
	void exactCard() {
		db.member("ZEN00012345", "Sami", "Ben Ali", "22111222", true, null);
		db.member("ZEN000123456", "Amel", "Trabelsi", "22333444", true, null);
		LoyaltyMemberSearchDTO answer = service.searchMembers("  ZEN00012345 ");
		assertEquals(Collections.singletonList("ZEN00012345"), cards(answer), "not the other card holding the text");
		assertTrue(answer.isExactCard());
		assertFalse(answer.isTruncated());
		assertEquals(LoyaltyService.SEARCH_LIMIT, answer.getLimit());
	}

	@Test
	@DisplayName("A part of a card, a name or a phone: the search of before, not an exact card")
	void searchAsBefore() {
		db.member("ZEN00012345", "Sami", "Ben Ali", "22111222", true, null);
		db.member("ZEN000123456", "Amel", "Trabelsi", "22333444", true, null);
		LoyaltyMemberSearchDTO byPart = service.searchMembers("ZEN0001234");
		assertEquals(java.util.Arrays.asList("ZEN00012345", "ZEN000123456"), cards(byPart), "oldest first");
		assertFalse(byPart.isExactCard());
		assertEquals(Collections.singletonList("ZEN000123456"), cards(service.searchMembers("trabelsi")));
		assertEquals(Collections.singletonList("ZEN00012345"), cards(service.searchMembers("22111")));
	}

	@Test
	@DisplayName("The card of an inactive member is not selected at the POS: the search, which keeps active members only")
	void inactiveCard() {
		db.member("ZEN00000001", "Old", "Card", "22000001", false, null);
		LoyaltyMemberSearchDTO answer = service.searchMembers("ZEN00000001");
		assertTrue(answer.getMembers().isEmpty());
		assertFalse(answer.isExactCard());
	}

	@Test
	@DisplayName("At most 50 members, the oldest, and truncated when there are more; exactly 50: not truncated")
	void capped() {
		for (int i = 1; i <= LoyaltyService.SEARCH_LIMIT; i++) {
			db.member(String.format("LYL-%06d", i), "Mohamed", "Name" + i, String.format("2200%04d", i), true, null);
		}
		LoyaltyMemberSearchDTO fifty = service.searchMembers("mohamed");
		assertEquals(LoyaltyService.SEARCH_LIMIT, fifty.getMembers().size());
		assertFalse(fifty.isTruncated(), "exactly the limit: the whole list");

		db.member("LYL-000051", "Mohamed", "Last", "22009999", true, null);
		LoyaltyMemberSearchDTO more = service.searchMembers("mohamed");
		assertEquals(LoyaltyService.SEARCH_LIMIT, more.getMembers().size());
		assertTrue(more.isTruncated());
		assertEquals("LYL-000001", more.getMembers().get(0).getCardNumber());
		assertFalse(cards(more).contains("LYL-000051"), "the newest is the one cut");
	}

	@Test
	@DisplayName("Members page: a whole card number answers its member alone, inactive too, without the name search")
	void membersPageCard() {
		LoyaltyMember inactive = db.member("ZEN00000002", "Old", "Card", "22000002", false, null);
		Page<LoyaltyMemberDTO> page = service.getMembersPage(" ZEN00000002 ", null, PageRequest.of(0, 10));
		assertEquals(1, page.getTotalElements());
		assertEquals(inactive.getId(), page.getContent().get(0).getId());
		assertTrue(pageSearches.isEmpty(), "found by its card, not by the search");

		assertTrue(service.getMembersPage("ZEN00000002", null, PageRequest.of(1, 10)).getContent().isEmpty(),
				"a later page is empty");
	}

	@Test
	@DisplayName("Members page: the consent filter keeps the card or leaves it to the search of before; other texts as before")
	void membersPageConsentAndSearch() {
		LoyaltyMember member = db.member("ZEN00000003", "Sami", "Consent", "22000003", true, null);
		member.setMessageConsent(true);
		assertEquals(1, service.getMembersPage("ZEN00000003", true, PageRequest.of(0, 10)).getTotalElements());
		assertTrue(pageSearches.isEmpty());

		service.getMembersPage("ZEN00000003", false, PageRequest.of(0, 10));
		assertEquals(Collections.singletonList("findAllBySearchTermAndConsent"), pageSearches,
				"the consent filter does not keep it: the search of before");
		pageSearches.clear();
		service.getMembersPage("Sami", null, PageRequest.of(0, 10));
		service.getMembersPage("", null, PageRequest.of(0, 10));
		assertEquals(java.util.Arrays.asList("findAllBySearchTerm", "findAllBySearchTerm"), pageSearches);
	}
}
