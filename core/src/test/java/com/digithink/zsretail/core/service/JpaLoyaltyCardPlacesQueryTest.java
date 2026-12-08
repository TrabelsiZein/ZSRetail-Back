package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemBarcode;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.service.LoyaltyCardPlaces.Place;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.7.0, loyalty members step 2a: JpaLoyaltyCardPlaces' queries run as they are with Hibernate over an in-memory H2
 * database holding core's entities: each place by list (a few cards) and read whole (an import's many cards). H2
 * compares in the case given (SQL Server's collation does not): the lists are asked here in the stored case, the
 * whole reads in any case.
 */
class JpaLoyaltyCardPlacesQueryTest {

	private static SessionFactory sessions;
	private Session session;

	@BeforeAll
	static void database() throws Exception {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (BeanDefinition entity : scanner.findCandidateComponents("com.digithink.zsretail.core")) {
			configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
		}
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:loyaltycardplaces;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		try (Session s = sessions.openSession()) {
			s.beginTransaction();
			LoyaltyMember member = new LoyaltyMember();
			member.setCardNumber("ZEN00012345");
			member.setFirstName("Sami");
			member.setLastName("Ben Ali");
			member.setActive(false);
			s.persist(member);
			Item item = new Item();
			item.setItemCode("ART0001");
			item.setName("Article");
			item.setBarcode("6190000000017");
			s.persist(item);
			ItemBarcode barcode = new ItemBarcode();
			barcode.setItem(item);
			barcode.setBarcode("6190000000024");
			s.persist(barcode);
			UserAccount user = new UserAccount();
			user.setUsername("caissier1");
			user.setPassword("x");
			user.setBadgeCode("BDG0001");
			s.persist(user);
			Convention convention = new Convention();
			convention.setCode("CNV");
			convention.setName("Convention");
			convention.setOrganisation("Organisation");
			convention.setStartDate(LocalDate.now());
			s.persist(convention);
			ConventionCard card = new ConventionCard();
			card.setConvention(convention);
			card.setCardNumber("CNV-0001");
			s.persist(card);
			s.getTransaction().commit();
		}
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	@AfterEach
	void closeSession() {
		if (session != null) {
			session.close();
		}
	}

	@SuppressWarnings("unchecked")
	private JpaLoyaltyCardPlaces places() {
		session = sessions.openSession();
		ObjectProvider<LoyaltyCardAliases> none = InMemoryLoyalty.proxy(ObjectProvider.class,
				(method, a) -> method.equals("getIfAvailable") ? null : InMemoryLoyalty.UNHANDLED);
		JpaLoyaltyCardPlaces places = new JpaLoyaltyCardPlaces(none);
		InMemoryLoyalty.inject(places, "em", session);
		return places;
	}

	private static Set<String> set(String... values) {
		return new HashSet<>(Arrays.asList(values));
	}

	@Test
	@DisplayName("A few cards: each place asked by list, upper-cased answers; no aliases outside a head office")
	void byList() {
		JpaLoyaltyCardPlaces places = places();
		List<String> cards = Arrays.asList("ZEN00012345", "CNV-0001", "ART0001", "6190000000017", "6190000000024",
				"BDG0001", "FREE01");
		assertEquals(set("ZEN00012345"), places.held(Place.MEMBER, cards));
		assertEquals(set("CNV-0001"), places.held(Place.CONVENTION, cards));
		assertEquals(set("ART0001"), places.held(Place.ITEM_CODE, cards));
		assertEquals(set("6190000000017", "6190000000024"), places.held(Place.BARCODE, cards), "its own and the others");
		assertEquals(set("BDG0001"), places.held(Place.BADGE, cards));
		assertEquals(set(), places.held(Place.ALIAS, cards));
		assertEquals(set(), places.held(Place.MEMBER, Collections.emptyList()));
	}

	@Test
	@DisplayName("Many cards (an import): the item, barcode and badge columns read whole, matched in any case; the member"
			+ " and convention lists asked by chunks")
	void readWhole() {
		JpaLoyaltyCardPlaces places = places();
		List<String> cards = new ArrayList<>();
		for (int i = 0; i < 2500; i++) {
			cards.add(String.format("IMP%06d", i));
		}
		cards.addAll(Arrays.asList("art0001", "6190000000017", "6190000000024", "bdg0001", "ZEN00012345", "CNV-0001"));
		assertEquals(set("ART0001"), places.held(Place.ITEM_CODE, cards));
		assertEquals(set("6190000000017", "6190000000024"), places.held(Place.BARCODE, cards));
		assertEquals(set("BDG0001"), places.held(Place.BADGE, cards));
		assertEquals(set("ZEN00012345"), places.held(Place.MEMBER, cards), "more than 2,100 parameters: by chunks");
		assertEquals(set("CNV-0001"), places.held(Place.CONVENTION, cards));
	}
}
