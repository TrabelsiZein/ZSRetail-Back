package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.data.repository.core.support.RepositoryComposition.RepositoryFragments;

import com.digithink.zsretail.core.dto.LoyaltyLevelCountDTO;
import com.digithink.zsretail.core.dto.LoyaltyMemberDTO;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.repository.LoyaltyMemberCardQueriesImpl;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.8.0, loyalty member levels F2: the Members page's level filter and count per level (GET /loyalty/members), the
 * real queries (LoyaltyMemberSpecs, LoyaltyMemberRepository.countByLevel) over H2 (core's entities, no Spring context),
 * through LoyaltyService with the active programme given by a stub.
 */
class LoyaltyMembersByLevelTest {

	private static SessionFactory sessions;

	private Session session;
	private LoyaltyService service;
	/** The active programme the service reads (null: none). */
	private LoyaltyProgram active;

	private static synchronized SessionFactory sessions() {
		if (sessions == null) {
			Configuration configuration = new Configuration();
			ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
			scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
			for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
				try {
					configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
				} catch (ClassNotFoundException e) {
					throw new IllegalStateException(e);
				}
			}
			configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
			configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
			sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
					.setProperty("hibernate.connection.url",
							"jdbc:h2:mem:membersbylevel;DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=20000")
					.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
					.setProperty("hibernate.hbm2ddl.auto", "create").buildSessionFactory();
		}
		return sessions;
	}

	@BeforeEach
	void setUp() {
		session = sessions().openSession();
		session.beginTransaction();
		session.createQuery("delete from LoyaltyMember").executeUpdate();
		session.getTransaction().commit();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		LoyaltyMemberRepository members = repositories.getRepository(LoyaltyMemberRepository.class,
				RepositoryFragments.just(new LoyaltyMemberCardQueriesImpl()));
		service = new InMemoryLoyalty(1).loyaltyService(null);
		InMemoryLoyalty.inject(service, "loyaltyMemberRepository", members);
		InMemoryLoyalty.inject(service, "loyaltyProgramRepository", InMemoryLoyalty.proxy(LoyaltyProgramRepository.class,
				(method, a) -> "findCurrentActivePrograms".equals(method)
						? (active == null ? Collections.emptyList() : Collections.singletonList(active))
						: InMemoryLoyalty.UNHANDLED));
		active = program(true, "Member", 0, "Ambassador", 500, "Legend", 2000);

		member("ZEN001", "Sami", "Ben Ali", "Member", true);
		member("ZEN002", "Amel", "Trabelsi", "Member", false);
		member("ZEN003", "Sami", "Gharbi", "Ambassador", true);
		member("ZEN004", "Ines", "Sami", "Legend", false);
		member("ZEN005", "Karim", "Jaziri", null, true);
		member("ZEN006", "Walid", "Mansour", "", false);
		member("ZEN007", "Hela", "Ayari", "Gold", false); // a level removed from the list, not reclassified yet
	}

	@AfterEach
	void tearDown() {
		session.close();
	}

	private static LoyaltyProgram program(boolean on, Object... levels) {
		LoyaltyProgram p = new LoyaltyProgram();
		p.setLevelsEnabled(on);
		p.setLevelValidityMonths(0);
		LoyaltyProgramLevel[] list = new LoyaltyProgramLevel[levels.length / 2];
		for (int i = 0; i < list.length; i++) {
			list[i] = new LoyaltyProgramLevel((String) levels[2 * i], (Integer) levels[2 * i + 1]);
		}
		p.setLevels(new java.util.ArrayList<>(Arrays.asList(list)));
		return p;
	}

	private void member(String card, String first, String last, String level, boolean consent) {
		session.beginTransaction();
		LoyaltyMember m = new LoyaltyMember();
		m.setCardNumber(card);
		m.setFirstName(first);
		m.setLastName(last);
		m.setLevelName(level);
		m.setMessageConsent(consent);
		m.setLastPurchaseAt(LocalDateTime.of(2026, 12, 10, 9, 30));
		session.persist(m);
		session.getTransaction().commit();
		session.clear();
	}

	private List<String> cards(String search, Boolean consent, String level, boolean noLevel) {
		Page<LoyaltyMemberDTO> page = service.getMembersPage(search, consent, level, noLevel,
				PageRequest.of(0, 20, Sort.by(Sort.Direction.ASC, "cardNumber")));
		return page.getContent().stream().map(LoyaltyMemberDTO::getCardNumber).collect(Collectors.toList());
	}

	@Test
	@DisplayName("A level's members; the members without a level (null or empty); with the search and the consent")
	void filter() {
		assertEquals(Arrays.asList("ZEN001", "ZEN002"), cards("", null, "Member", false));
		assertEquals(Arrays.asList("ZEN005", "ZEN006"), cards("", null, null, true));
		assertEquals(Collections.singletonList("ZEN001"), cards("", true, "Member", false), "with the consent");
		assertEquals(Arrays.asList("ZEN003"), cards("sami", null, "Ambassador", false), "with the search");
		assertEquals(Collections.singletonList("ZEN005"), cards("", true, null, true));
		assertEquals(Collections.emptyList(), cards("", null, "Nobody", false));
		// No level asked: the page of before (every member)
		assertEquals(7, cards("", null, null, false).size());
		assertEquals(Arrays.asList("ZEN001", "ZEN003", "ZEN004"), cards("Sami", null, " ", false), "a blank level: none");
	}

	private List<String> cards(String search, Boolean consent, String level, boolean noLevel, Boolean active) {
		Page<LoyaltyMemberDTO> page = service.getMembersPage(search, consent, level, noLevel, active,
				PageRequest.of(0, 2, Sort.by(Sort.Direction.ASC, "cardNumber")));
		total = page.getTotalElements();
		return page.getContent().stream().map(LoyaltyMemberDTO::getCardNumber).collect(Collectors.toList());
	}

	/** The total of the last page read by {@link #cards(String, Boolean, String, boolean, Boolean)}. */
	private long total;

	private void deactivate(String card) {
		session.beginTransaction();
		session.createQuery("update LoyaltyMember m set m.active = false where m.cardNumber = :card")
				.setParameter("card", card).executeUpdate();
		session.getTransaction().commit();
		session.clear();
	}

	@Test
	@DisplayName("F3: active / inactive in the query: with the search, the consent and the level; the total is right")
	void status() {
		deactivate("ZEN002");
		deactivate("ZEN005");
		deactivate("ZEN007");
		// pages of 2: before F3 the page filtered what it read, its total was every member's
		assertEquals(Arrays.asList("ZEN001", "ZEN003"), cards("", null, null, false, true));
		assertEquals(4, total);
		assertEquals(Arrays.asList("ZEN002", "ZEN005"), cards("", null, null, false, false));
		assertEquals(3, total);
		assertEquals(Collections.singletonList("ZEN001"), cards("", null, "Member", false, true), "with the level");
		assertEquals(Collections.singletonList("ZEN002"), cards("", null, "Member", false, false));
		assertEquals(Collections.singletonList("ZEN005"), cards("", true, null, true, false), "with the consent, no level");
		assertEquals(Collections.singletonList("ZEN006"), cards("", null, null, true, true));
		assertEquals(Arrays.asList("ZEN001", "ZEN003"), cards("sami", null, null, false, true), "with the search");
		assertEquals(3, total);
		assertEquals(Collections.emptyList(), cards("ZEN002", null, null, false, true), "a whole card, inactive");
		assertEquals(Collections.singletonList("ZEN002"), cards("ZEN002", null, null, false, false));
		assertEquals(7, cards("", null, null, false, null).size() + 5, "null: every card (a page of 2)");
		assertEquals(7, total);
	}

	@Test
	@DisplayName("A whole card number: its member alone when the level keeps it, else the search as text")
	void wholeCard() {
		assertEquals(Collections.singletonList("ZEN003"), cards("ZEN003", null, "ambassador", false));
		assertEquals(Collections.emptyList(), cards("ZEN003", null, "Member", false));
		assertEquals(Collections.singletonList("ZEN005"), cards(" ZEN005 ", null, null, true));
	}

	@Test
	@DisplayName("The count per level: the list's order with its zeros, a name no longer in the list, then no level")
	void counts() {
		active = program(true, "Member", 0, "Ambassador", 500, "Legend", 2000, "Platinum", 5000);
		List<String> names = service.activeLevelNames();
		assertEquals(Arrays.asList("Member", "Ambassador", "Legend", "Platinum"), names);
		List<LoyaltyLevelCountDTO> counts = service.levelCounts(names);
		assertEquals(Arrays.asList(new LoyaltyLevelCountDTO("Member", 2, true),
				new LoyaltyLevelCountDTO("Ambassador", 1, true), new LoyaltyLevelCountDTO("Legend", 1, true),
				new LoyaltyLevelCountDTO("Platinum", 0, true), new LoyaltyLevelCountDTO("Gold", 1, false),
				new LoyaltyLevelCountDTO(null, 2, false)), counts);
	}

	@Test
	@DisplayName("A name stored in another case counts in the list's level")
	void countsIgnoreCase() {
		member("ZEN008", "Nour", "Saidi", "MEMBER", false);
		List<LoyaltyLevelCountDTO> counts = service.levelCounts(service.activeLevelNames());
		assertEquals(new LoyaltyLevelCountDTO("Member", 3, true), counts.get(0));
	}

	@Test
	@DisplayName("Levels off or no active programme: no names (the page shows nothing of the levels)")
	void off() {
		active = program(false, "Member", 0);
		assertNull(service.activeLevelNames());
		active = null;
		assertNull(service.activeLevelNames());
	}

	@Test
	@DisplayName("The members' answer carries the level and the last purchase")
	void memberAnswer() {
		LoyaltyMemberDTO m = service.getMembersPage("ZEN004", null, "Legend", false, PageRequest.of(0, 5)).getContent()
				.get(0);
		assertEquals("Legend", m.getLevelName());
		assertEquals("2026-12-10T09:30", m.getLastPurchaseAt());
	}
}
