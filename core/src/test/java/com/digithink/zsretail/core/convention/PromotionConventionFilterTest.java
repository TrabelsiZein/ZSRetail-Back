package com.digithink.zsretail.core.convention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.PromotionAPI;
import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.convention.service.PromotionConventionRule;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.service.PromotionService;

/**
 * 3.6.0, conventions step 2, part F1 (read only): GET /promotion/paginated?convention=public|reserved|&lt;id&gt; over the
 * real repository and its Specification (H2, ConventionTestBed): for everybody, reserved to any convention, to one (the
 * convention page's Promotions tab); with the other filters; ignored while the module is off; another value 400
 * CONVENTION_PROMOTION_FILTER. The codes shown on the page.
 */
class PromotionConventionFilterTest {

	private ConventionTestBed bed;
	private boolean enabled = true;
	private PromotionService service;
	private PromotionAPI api;
	private long minSante;
	private long poste;

	@BeforeEach
	void setUp() throws Exception {
		bed = new ConventionTestBed();
		bed.tx(() -> bed.session.createQuery("delete from Promotion").executeUpdate());
		minSante = bed.create(ConventionTestBed.form("MIN-SANTE"));
		poste = bed.create(ConventionTestBed.form("POSTE"));
		persisted("PUB-1", null, true);
		persisted("PUB-2", null, false);
		persisted("MS-1", minSante, true);
		persisted("MS-2", minSante, false);
		persisted("PT-1", poste, true);
		PromotionRepository promotions = new JpaRepositoryFactory(bed.session).getRepository(PromotionRepository.class);
		service = new PromotionService();
		inject(service, PromotionService.class, "promotionRepository", promotions);
		inject(service, PromotionService.class, "conventionRule",
				new PromotionConventionRule(bed.conventions, () -> enabled, () -> bed.today));
		api = new PromotionAPI();
		inject(api, _BaseController.class, "service", service);
		inject(api, PromotionAPI.class, "promotionService", service);
		ApplicationModeService mode = new ApplicationModeService();
		inject(mode, ApplicationModeService.class, "environment", new MockEnvironment());
		Method init = ApplicationModeService.class.getDeclaredMethod("initOwnership");
		init.setAccessible(true);
		init.invoke(mode);
		inject(api, PromotionAPI.class, "applicationModeService", mode);
	}

	@AfterEach
	void tearDown() {
		bed.tx(() -> bed.session.createQuery("delete from Promotion").executeUpdate());
		bed.close();
	}

	@Test
	@DisplayName("public, reserved, one convention's; with active and the search; none: all")
	void filters() {
		assertEquals(List.of("MS-1", "MS-2", "PT-1", "PUB-1", "PUB-2"), codes(null, null, null));
		assertEquals(List.of("PUB-1", "PUB-2"), codes(null, null, "public"));
		assertEquals(List.of("MS-1", "MS-2", "PT-1"), codes(null, null, "RESERVED"));
		assertEquals(List.of("MS-1", "MS-2"), codes(null, null, String.valueOf(minSante)));
		assertEquals(List.of("PT-1"), codes(null, null, " " + poste + " "));
		assertEquals(List.of(), codes(null, null, "424242"), "a convention without promotions");
		assertEquals(List.of("MS-1"), codes(null, true, String.valueOf(minSante)), "its active ones");
		assertEquals(List.of("MS-2"), codes(null, false, "reserved"));
		assertEquals(List.of("MS-1", "MS-2"), codes("ms-", null, "reserved"), "with the search");
		assertEquals(List.of("MS-1", "MS-2", "PT-1", "PUB-1", "PUB-2"), codes(null, null, "  "), "blank: all");
		assertEquals("CONVENTION_PROMOTION_FILTER", assertThrows(ConventionException.class,
				() -> codes(null, null, "MIN-SANTE")).getCode(), "a code is not an id");
	}

	@Test
	@DisplayName("3.10.0: a promotion for loyalty members is not public (nor reserved to a convention); among all")
	void membersNotPublic() {
		persisted("MB-1", null, true);
		bed.tx(() -> bed.session.createQuery("update Promotion set memberOnly = true where code = 'MB-1'").executeUpdate());
		bed.tx(() -> bed.session.createQuery("update Promotion set memberOnly = false where code = 'PUB-2'").executeUpdate());
		assertEquals(List.of("PUB-1", "PUB-2"), codes(null, null, "public"));
		assertEquals(List.of("MS-1", "MS-2", "PT-1"), codes(null, null, "reserved"));
		assertEquals(List.of("MB-1", "MS-1", "MS-2", "PT-1", "PUB-1", "PUB-2"), codes(null, null, null));
		assertEquals(List.of("MB-1"), codes(null, null, " Members "), "F3: for loyalty members");
		assertEquals(List.of(), codes(null, false, "members"), "F3: with the state");
		assertEquals(List.of(), codes("pub", null, "members"), "F3: with the search");
	}

	@Test
	@DisplayName("3.10.0, F3: without the Conventions module, public and members still filter (loyalty without conventions)")
	void membersWithoutConventions() {
		bed.tx(() -> bed.session.createQuery("update Promotion set memberOnly = true where code = 'PUB-2'").executeUpdate());
		enabled = false;
		assertEquals(List.of("PUB-2"), pageCodes("members"));
		assertEquals(List.of("PUB-1"), pageCodes("public"));
		assertEquals(5, pageCodes("reserved").size(), "ignored, as before");
		assertEquals(5, pageCodes(null).size());
	}

	private List<String> pageCodes(String convention) {
		ResponseEntity<?> page = api.getAllPaginated(0, 20, by(convention));
		assertEquals(200, page.getStatusCodeValue());
		return ((Page<?>) page.getBody()).getContent().stream().map(p -> ((Promotion) p).getCode()).sorted()
				.collect(Collectors.toList());
	}

	@Test
	@DisplayName("3.10.0, B3: findActiveForMembers, what starts the engine's member run and (3.12.0) gives it its promotions: active, for members, valid today")
	void findActiveForMembers() {
		PromotionRepository promotions = new JpaRepositoryFactory(bed.session).getRepository(PromotionRepository.class);
		LocalDate today = LocalDate.of(2026, 12, 19);
		assertEquals(0, promotions.findActiveForMembers(today).size());
		bed.tx(() -> bed.session.createQuery("update Promotion set memberOnly = true where code in ('PUB-1', 'PUB-2')")
				.executeUpdate()); // PUB-2 is inactive
		assertEquals(1, promotions.findActiveForMembers(today).size());
		bed.tx(() -> bed.session.createQuery("update Promotion set startDate = :d, endDate = :d where code = 'PUB-1'")
				.setParameter("d", today).executeUpdate());
		assertEquals(1, promotions.findActiveForMembers(today).size(), "its first and last day");
		assertEquals(0, promotions.findActiveForMembers(today.minusDays(1)).size());
		assertEquals(0, promotions.findActiveForMembers(today.plusDays(1)).size());
	}

	@Test
	@DisplayName("API: the page labelled; 400 {code, params} for another value; module off: the filter ignored, as before")
	void api() {
		ResponseEntity<?> page = api.getAllPaginated(0, 20, by(String.valueOf(minSante)));
		assertEquals(200, page.getStatusCodeValue());
		List<String> labelled = ((Page<?>) page.getBody()).getContent().stream()
				.map(p -> ((Promotion) p).getCode() + ":" + ((Promotion) p).getConventionCode()).sorted().collect(Collectors.toList());
		assertEquals(List.of("MS-1:MIN-SANTE", "MS-2:MIN-SANTE"), labelled);
		ResponseEntity<?> refused = api.getAllPaginated(0, 20, by("nobody"));
		assertEquals(400, refused.getStatusCodeValue());
		assertEquals("CONVENTION_PROMOTION_FILTER", ((Map<?, ?>) refused.getBody()).get("code"));
		assertEquals("nobody", ((Map<?, ?>) ((Map<?, ?>) refused.getBody()).get("params")).get("value"));
		enabled = false;
		assertEquals(5, ((Page<?>) api.getAllPaginated(0, 20, by("reserved")).getBody()).getContent().size());
		assertEquals(200, api.getAllPaginated(0, 20, by("nobody")).getStatusCodeValue(), "off: never read");
	}

	private static com.digithink.zsretail.core.dto.PromotionListFilter by(String convention) {
		com.digithink.zsretail.core.dto.PromotionListFilter filter = new com.digithink.zsretail.core.dto.PromotionListFilter();
		filter.setConvention(convention);
		return filter;
	}

	private List<String> codes(String search, Boolean active, String convention) {
		return bed.tx(() -> service.findAllPaginated(0, 50, search, active, convention).getContent().stream()
				.map(Promotion::getCode).sorted().collect(Collectors.toList()));
	}

	private void persisted(String code, Long conventionId, boolean active) {
		bed.tx(() -> {
			Promotion p = new Promotion();
			p.setCode(code);
			p.setName(code);
			p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
			p.setScope(PromotionScope.ALL_ITEMS);
			p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
			p.setDiscountPercentage(10.0);
			p.setActive(active);
			p.setConventionId(conventionId);
			bed.session.persist(p);
			return null;
		});
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
