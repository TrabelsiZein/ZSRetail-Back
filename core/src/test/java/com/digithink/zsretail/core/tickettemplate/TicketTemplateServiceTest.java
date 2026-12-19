package com.digithink.zsretail.core.tickettemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.dto.CompanyInformationDTO;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.service.CompanyInformationService;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.core.support.TestModes;
import com.digithink.zsretail.core.tickettemplate.TicketTemplateDTO.ElementDTO;
import com.digithink.zsretail.core.tickettemplate.TicketTemplateDTO.SectionDTO;
import com.digithink.zsretail.core.tickettemplate.model.TicketTemplate;
import com.digithink.zsretail.core.tickettemplate.repository.TicketTemplateRepository;
import com.digithink.zsretail.core.tickettemplate.service.TicketTemplateService;

/**
 * 3.5.0, ticket templates steps 2 and 2b: the templates' service. No row = the default (the catalogue, every option
 * today's, the linked elements from the old settings); a save is checked (locked blocks, the line's VAT and "TVA par
 * taux", the layout and element options, codes) and normalised (header first, tombola last); a row read back is
 * normalised leniently (format 1 too); a save or a reset is an event.
 */
class TicketTemplateServiceTest {

	static final List<String> SALE_ORDER = Arrays.asList("HEADER", "TOP_TEXT", "INFO", "ITEMS", "TOTALS", "VAT_BY_RATE", "PAYMENTS",
			"LOYALTY", "BARCODE", "FOOTER", "TOMBOLA");

	final Map<String, TicketTemplate> rows = new HashMap<>();
	final CompanyInformationDTO company = new CompanyInformationDTO();
	final Map<String, String> settings = new HashMap<>();
	final InMemoryEventLog log = new InMemoryEventLog();
	TicketTemplateService service;

	@BeforeEach
	void setUp() {
		TicketTemplateRepository repository = mock(TicketTemplateRepository.class);
		when(repository.findByDocumentType(anyString())).thenAnswer(call -> Optional.ofNullable(rows.get(call.getArgument(0))));
		when(repository.findAll()).thenAnswer(call -> new ArrayList<>(rows.values()));
		when(repository.save(any(TicketTemplate.class))).thenAnswer(call -> {
			TicketTemplate row = call.getArgument(0);
			if (row.getId() == null) {
				row.setId((long) rows.size() + 1);
			}
			rows.put(row.getDocumentType(), row);
			return row;
		});
		doAnswer(call -> rows.remove(((TicketTemplate) call.getArgument(0)).getDocumentType())).when(repository)
				.delete(any(TicketTemplate.class));
		CompanyInformationService companyService = mock(CompanyInformationService.class);
		when(companyService.get()).thenReturn(company);
		GeneralSetupService setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode(anyString())).thenAnswer(call -> settings.get(call.<String>getArgument(0)));
		service = new TicketTemplateService(repository, companyService, setup, new AdminEvents(log.eventLog()));
	}

	static List<String> order(TicketTemplateDTO t) {
		return t.getSections().stream().map(SectionDTO::getCode).collect(Collectors.toList());
	}

	static SectionDTO section(TicketTemplateDTO t, String code) {
		return t.getSections().stream().filter(s -> s.getCode().equals(code)).findFirst().orElse(null);
	}

	static ElementDTO element(TicketTemplateDTO t, String sectionCode, String elementCode) {
		return section(t, sectionCode).getElements().stream().filter(e -> e.getCode().equals(elementCode)).findFirst().get();
	}

	static Boolean on(TicketTemplateDTO t, String sectionCode, String elementCode) {
		return element(t, sectionCode, elementCode).getOn();
	}

	static void set(TicketTemplateDTO t, String sectionCode, String elementCode, boolean value) {
		element(t, sectionCode, elementCode).setOn(value);
	}

	/** The layout every customer ticket shares: the sale ticket's without its two switches (3.10.0). */
	private Map<String, Object> customerLayout() {
		Map<String, Object> layout = new LinkedHashMap<>(service.defaults(TicketDocumentType.SALE).getLayout());
		layout.remove("showVat");
		layout.remove("showPriceHt");
		return layout;
	}

	/** The default with a change, as the page sends it. */
	TicketTemplateDTO sent(Consumer<TicketTemplateDTO> change) {
		TicketTemplateDTO t = service.defaults(TicketDocumentType.SALE);
		change.accept(t);
		return t;
	}

	String refusal(Consumer<TicketTemplateDTO> change) {
		TicketTemplateException e = assertThrows(TicketTemplateException.class,
				() -> service.save("SALE", sent(change), "admin"));
		assertEquals(400, e.getStatus());
		assertTrue(rows.isEmpty(), "nothing saved");
		return e.getCode();
	}

	@Test
	@DisplayName("Default: the order of today's ticket; the layout 80 mm, normal size, airy, no blank line, full lines;"
			+ " every option today's (the logo's width and height null, centred; sizes medium; names wrapped); item code,"
			+ " barcode, unit price and VAT by rate off, the promotion's name on; step 6 part 1: the built-in switches (address"
			+ " off; thank-you, label, loyalty rows, tombola on), the old settings read no more")
	void defaults() {
		TicketTemplateDTO d = service.defaults(TicketDocumentType.SALE);
		assertEquals(SALE_ORDER, order(d));
		assertEquals(2, d.getFormatVersion());
		Map<String, Object> layout = new LinkedHashMap<>();
		layout.put("paperWidth", 80);
		layout.put("fontSize", "NORMAL");
		layout.put("spacing", "AIRY");
		layout.put("feedLines", 0);
		layout.put("separator", "LINE");
		layout.put("showVat", true); // 3.10.0: the VAT printed, the price HT not: today's ticket
		layout.put("showPriceHt", false);
		assertEquals(layout, d.getLayout());
		for (TicketDocumentType other : TicketDocumentType.values()) { // the sale ticket's only
			assertEquals(other == TicketDocumentType.SALE, service.defaults(other).getLayout().containsKey("showVat"), other.name());
			assertEquals(other == TicketDocumentType.SALE, service.defaults(other).getLayout().containsKey("showPriceHt"),
					other.name());
		}
		Map<String, Object> logo = new LinkedHashMap<>();
		logo.put("width", null);
		logo.put("maxHeight", null);
		logo.put("align", "CENTER");
		assertEquals(logo, element(d, "HEADER", "LOGO").getOptions());
		assertEquals(Collections.singletonMap("size", "MEDIUM"), element(d, "HEADER", "STORE_NAME").getOptions());
		assertEquals(Collections.singletonMap("size", "MEDIUM"), element(d, "TOTALS", "TOTAL").getOptions());
		assertEquals(Collections.singletonMap("name", "WRAP"), element(d, "ITEMS", "LINES").getOptions());
		assertTrue(element(d, "INFO", "CASHIER").getOptions().isEmpty());
		assertEquals(Arrays.asList("LINES", "ITEM_CODE", "ITEM_BARCODE", "UNIT_PRICE", "DISCOUNT", "PROMOTION_NAME", "VAT"),
				section(d, "ITEMS").getElements().stream().map(ElementDTO::getCode).collect(Collectors.toList()));
		assertFalse(on(d, "ITEMS", "ITEM_CODE"));
		assertFalse(on(d, "ITEMS", "ITEM_BARCODE"));
		assertFalse(on(d, "ITEMS", "UNIT_PRICE"));
		assertTrue(on(d, "ITEMS", "PROMOTION_NAME"));
		assertFalse(section(d, "VAT_BY_RATE").getOn());
		// the built-in: the address off, the thank-you, the label, the loyalty rows and the tombola slip on
		assertFalse(on(d, "HEADER", "ADDRESS"));
		assertTrue(on(d, "FOOTER", "THANK_YOU"));
		assertTrue(on(d, "FOOTER", "SOFTWARE_LABEL"));
		assertTrue(on(d, "LOYALTY", "EARNED"));
		assertTrue(on(d, "LOYALTY", "BALANCE"));
		assertTrue(section(d, "TOMBOLA").getOn());

		// General setup rows of before (step 6: retired, read by nothing): the default stays the built-in one
		settings.put("TICKET_SHOW_LOYALTY_EARNED", "false");
		settings.put("TICKET_SHOW_LOYALTY_BALANCE", "false");
		settings.put("TOMBOLA_ENABLED", "false");
		TicketTemplateDTO again = service.defaults(TicketDocumentType.SALE);
		assertFalse(on(again, "HEADER", "ADDRESS"));
		assertTrue(on(again, "FOOTER", "THANK_YOU"));
		assertTrue(on(again, "FOOTER", "SOFTWARE_LABEL"));
		assertTrue(on(again, "LOYALTY", "EARNED"));
		assertTrue(on(again, "LOYALTY", "BALANCE"));
		assertTrue(section(again, "TOMBOLA").getOn(), "the section on: TOMBOLA_ENABLED alone decides at the till");
	}

	@Test
	@DisplayName("The page: the sale ticket with its layout options, its sections, no template yet and its default; the"
			+ " return voucher, the cash refund slip, the warranty, the tombola slip (step 3) and the internal tickets (step 4), each available")
	@SuppressWarnings("unchecked")
	void page() {
		Map<String, Object> page = service.page();
		List<Map<String, Object>> documents = (List<Map<String, Object>>) page.get("documents");
		assertEquals(TicketDocumentType.values().length, documents.size());
		Map<String, Object> sale = documents.get(0);
		assertEquals("SALE", sale.get("type"));
		assertEquals(true, sale.get("available"));
		assertNull(sale.get("template"));
		assertEquals(SALE_ORDER, order((TicketTemplateDTO) sale.get("defaults")));
		assertEquals(SALE_ORDER.size(), ((List<?>) sale.get("sections")).size());
		assertEquals(Arrays.asList("paperWidth", "fontSize", "spacing", "feedLines", "separator", "showVat", "showPriceHt"),
				((List<TicketBlocks.Option>) sale.get("layout")).stream().map(TicketBlocks.Option::getKey)
						.collect(Collectors.toList()));
		assertEquals(Arrays.asList("SALE", "RETURN_VOUCHER", "CASH_REFUND", "WARRANTY", "TOMBOLA_SLIP"),
				documents.subList(0, 5).stream().map(d -> d.get("type")).collect(Collectors.toList()));
		assertEquals(Arrays.asList(true, true, true, true, true), documents.subList(0, 5).stream().map(d -> d.get("available"))
				.collect(Collectors.toList()));
		assertTrue(((List<?>) documents.get(4).get("layout")).isEmpty(), "the tombola slip has no layout (the sale ticket's)");
		// step 4: the internal tickets too, each with its layout only (no blocks)
		for (Map<String, Object> internal : documents.subList(5, documents.size())) {
			assertEquals(true, internal.get("available"), String.valueOf(internal.get("type")));
			assertEquals(true, internal.get("internal"), String.valueOf(internal.get("type")));
			assertTrue(((List<?>) internal.get("sections")).isEmpty());
			assertEquals(Arrays.asList("paperWidth", "fontSize", "spacing", "hideZeroRows"),
					((List<TicketBlocks.Option>) internal.get("layout")).stream().map(TicketBlocks.Option::getKey)
							.collect(Collectors.toList()));
		}
		assertEquals(false, sale.get("internal"));
		assertEquals(2, page.get("formatVersion"));
	}

	@Test
	@DisplayName("Refused: a locked section or element off, the line's VAT off without VAT by rate, a layout option or an"
			+ " element option out of its values, an unknown option, an unknown or repeated code; nothing saved")
	void refusals() {
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> set(t, "HEADER", "STORE_NAME", false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> set(t, "HEADER", "DUPLICATE", false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> set(t, "INFO", "NUMBER", false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> set(t, "INFO", "DATE", false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> set(t, "ITEMS", "LINES", false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> set(t, "TOTALS", "TOTAL_VAT", false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> set(t, "TOTALS", "TOTAL", false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> set(t, "FOOTER", "MF", false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> section(t, "PAYMENTS").setOn(false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusal(t -> section(t, "ITEMS").setOn(false)));
		assertEquals("TICKET_TEMPLATE_VAT_NEEDED", refusal(t -> set(t, "ITEMS", "VAT", false)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> t.getLayout().put("paperWidth", 70)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> t.getLayout().put("paperWidth", null)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> t.getLayout().put("fontSize", "HUGE")));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> t.getLayout().put("spacing", "TIGHT")));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> t.getLayout().put("feedLines", 7)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> t.getLayout().put("feedLines", -1)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> t.getLayout().put("separator", "STARS")));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> t.getLayout().put("showVat", "no")));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> t.getLayout().put("showPriceHt", null)));
		assertEquals("TICKET_TEMPLATE_UNKNOWN_OPTION", refusal(t -> t.getLayout().put("margin", 2)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> element(t, "HEADER", "LOGO").getOptions().put("width", 19)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> element(t, "HEADER", "LOGO").getOptions().put("width", 101)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> element(t, "HEADER", "LOGO").getOptions().put("maxHeight", 61)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> element(t, "HEADER", "LOGO").getOptions().put("align", "TOP")));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> element(t, "TOTALS", "TOTAL").getOptions().put("size", "HUGE")));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> element(t, "ITEMS", "LINES").getOptions().put("name", "HIDE")));
		assertEquals("TICKET_TEMPLATE_UNKNOWN_OPTION",
				refusal(t -> element(t, "INFO", "CASHIER").getOptions().put("size", "LARGE")));
		assertEquals("TICKET_TEMPLATE_UNKNOWN_SECTION", refusal(t -> t.getSections().add(new SectionDTO("QR", true, null))));
		assertEquals("TICKET_TEMPLATE_UNKNOWN_ELEMENT",
				refusal(t -> section(t, "INFO").getElements().add(new ElementDTO("TABLE", true))));
		assertEquals("TICKET_TEMPLATE_DUPLICATE",
				refusal(t -> t.getSections().add(new SectionDTO("BARCODE", true, new ArrayList<>()))));

		// step 4: an internal ticket refuses the sale ticket's blocks (TICKET_TEMPLATE_NO_BLOCKS)
		TicketTemplateException other = assertThrows(TicketTemplateException.class,
				() -> service.save("SESSION_REPORT", sent(t -> { }), "admin"));
		assertEquals("TICKET_TEMPLATE_NO_BLOCKS", other.getCode());
		TicketTemplateException unknown = assertThrows(TicketTemplateException.class,
				() -> service.save("MENU", sent(t -> { }), "admin"));
		assertEquals(404, unknown.getStatus());
		assertEquals("TICKET_TEMPLATE_TYPE_UNKNOWN", unknown.getCode());
	}

	@Test
	@DisplayName("3.10.0, the sale ticket's switches: a row saved before them reads with the VAT shown and the price HT"
			+ " hidden; saved and read back; Total TVA stays locked, only the switch hides it; sent to the stores; a copy of an"
			+ " older head office without them: the defaults; another document refuses them")
	void vatAndPriceHtSwitches() {
		TicketTemplate old = new TicketTemplate();
		old.setDocumentType("SALE");
		old.setLayout("{\"paperWidth\":58,\"fontSize\":\"LARGE\",\"spacing\":\"COMPACT\",\"feedLines\":2,\"separator\":\"NONE\"}");
		old.setOrigin("LOCAL");
		rows.put("SALE", old);
		TicketTemplateDTO read = service.saved(TicketDocumentType.SALE).get();
		assertEquals(58, read.getLayout().get("paperWidth"));
		assertEquals(true, read.getLayout().get("showVat"));
		assertEquals(false, read.getLayout().get("showPriceHt"));

		TicketTemplateDTO saved = service.save("SALE", sent(t -> {
			t.getLayout().put("showVat", false);
			t.getLayout().put("showPriceHt", true);
		}), "admin");
		assertEquals(false, saved.getLayout().get("showVat"));
		assertEquals(true, saved.getLayout().get("showPriceHt"));
		assertTrue(on(saved, "TOTALS", "TOTAL_VAT"), "locked: the switch alone hides it");
		assertTrue(on(saved, "ITEMS", "VAT"));
		TicketTemplateDTO copy = service.copyForStores(TicketDocumentType.SALE).get();
		assertEquals(false, copy.getLayout().get("showVat"));
		assertEquals(true, copy.getLayout().get("showPriceHt"));
		String details = log.rows.get(log.rows.size() - 1).getDetails();
		assertTrue(details.contains("TVA : affichée → masquée") && details.contains("Prix HT : masqué → affiché"), details);

		copy.getLayout().remove("showVat");
		copy.getLayout().remove("showPriceHt");
		service.receive(TicketDocumentType.SALE, copy);
		TicketTemplateDTO received = service.saved(TicketDocumentType.SALE).get();
		assertEquals(true, received.getLayout().get("showVat"));
		assertEquals(false, received.getLayout().get("showPriceHt"));

		for (String type : Arrays.asList("RETURN_VOUCHER", "CASH_REFUND", "WARRANTY", "TOMBOLA_SLIP", "SESSION_REPORT")) {
			TicketTemplateDTO other = new TicketTemplateDTO();
			other.getLayout().put("showVat", false);
			assertEquals("TICKET_TEMPLATE_UNKNOWN_OPTION", assertThrows(TicketTemplateException.class,
					() -> service.save(type, other, "admin")).getCode(), type);
		}
	}

	@Test
	@DisplayName("Saved: the layout and the options kept (a number sent as 58.0 taken as 58), the line's VAT off with VAT"
			+ " by rate on, the switches; the header put back first and the tombola last; a section not sent goes after the"
			+ " one before it; an element without its options gets them; read back the same; format 2")
	void saveAndNormalise() {
		TicketTemplateDTO t = sent(x -> {
			section(x, "VAT_BY_RATE").setOn(true);
			set(x, "ITEMS", "VAT", false);
			set(x, "ITEMS", "UNIT_PRICE", true);
			set(x, "ITEMS", "ITEM_CODE", true);
			set(x, "ITEMS", "PROMOTION_NAME", false);
			set(x, "HEADER", "LOGO", false);
			section(x, "BARCODE").setOn(false);
			x.getLayout().put("paperWidth", 58.0);
			x.getLayout().put("spacing", "NORMAL");
			x.getLayout().put("feedLines", 3);
			x.getLayout().put("separator", "DASHES");
			x.getLayout().remove("fontSize");
			element(x, "HEADER", "LOGO").getOptions().put("width", 50);
			element(x, "HEADER", "LOGO").getOptions().put("maxHeight", 20);
			element(x, "HEADER", "LOGO").getOptions().put("align", "LEFT");
			element(x, "TOTALS", "TOTAL").getOptions().put("size", "LARGE");
			element(x, "ITEMS", "LINES").getOptions().put("name", "CUT");
			element(x, "HEADER", "STORE_NAME").setOptions(null);
			// the header sent last, the tombola first, the loyalty before the totals, the footer not sent
			SectionDTO header = section(x, "HEADER");
			SectionDTO tombola = section(x, "TOMBOLA");
			SectionDTO loyalty = section(x, "LOYALTY");
			x.getSections().removeIf(s -> Arrays.asList("HEADER", "TOMBOLA", "LOYALTY", "FOOTER").contains(s.getCode()));
			x.getSections().add(0, tombola);
			x.getSections().add(4, loyalty);
			x.getSections().add(header);
		});
		TicketTemplateDTO saved = service.save("sale", t, "admin");
		assertEquals(Arrays.asList("HEADER", "TOP_TEXT", "INFO", "ITEMS", "LOYALTY", "TOTALS", "VAT_BY_RATE", "PAYMENTS", "BARCODE",
				"FOOTER", "TOMBOLA"), order(saved));
		assertEquals(58, saved.getLayout().get("paperWidth"));
		assertEquals("NORMAL", saved.getLayout().get("fontSize"), "an option not sent: its default");
		assertEquals("NORMAL", saved.getLayout().get("spacing"));
		assertEquals(3, saved.getLayout().get("feedLines"));
		assertEquals("DASHES", saved.getLayout().get("separator"));
		assertEquals(50, element(saved, "HEADER", "LOGO").getOptions().get("width"));
		assertEquals(20, element(saved, "HEADER", "LOGO").getOptions().get("maxHeight"));
		assertEquals("LEFT", element(saved, "HEADER", "LOGO").getOptions().get("align"));
		assertEquals("LARGE", element(saved, "TOTALS", "TOTAL").getOptions().get("size"));
		assertEquals("CUT", element(saved, "ITEMS", "LINES").getOptions().get("name"));
		assertEquals(Collections.singletonMap("size", "MEDIUM"), element(saved, "HEADER", "STORE_NAME").getOptions());
		assertFalse(on(saved, "ITEMS", "VAT"));
		assertTrue(on(saved, "ITEMS", "UNIT_PRICE"));
		assertTrue(on(saved, "ITEMS", "ITEM_CODE"));
		assertFalse(on(saved, "ITEMS", "PROMOTION_NAME"));
		assertFalse(on(saved, "HEADER", "LOGO"));
		assertFalse(section(saved, "BARCODE").getOn());
		assertTrue(section(saved, "FOOTER").getOn(), "a section not sent: its default");
		assertEquals("admin", saved.getUpdatedBy());

		TicketTemplateDTO read = service.saved(TicketDocumentType.SALE).get();
		assertEquals(order(saved), order(read));
		assertEquals(saved.getSections(), read.getSections());
		assertEquals(saved.getLayout(), read.getLayout());
		assertEquals(2, rows.get("SALE").getFormatVersion());
		assertEquals("LOCAL", rows.get("SALE").getOrigin());
	}

	@Test
	@DisplayName("A row read back leniently: an unknown code or option dropped, a locked block and the line's VAT put back"
			+ " on, a wrong value its default, unreadable JSON the default; a format 1 layout (compact) read as COMPACT")
	void lenientRead() {
		TicketTemplate row = new TicketTemplate();
		row.setDocumentType("SALE");
		row.setLayout("{\"paperWidth\":66,\"fontSize\":\"TINY\",\"compact\":true,\"margin\":3}");
		row.setOrigin("LOCAL");
		row.setFormatVersion(1);
		row.setBlocks("[{\"code\":\"QR\",\"on\":true},{\"code\":\"TOTALS\",\"on\":true,\"elements\":[{\"code\":\"TOTAL\","
				+ "\"on\":false,\"options\":{\"size\":\"HUGE\",\"color\":\"red\"}}]},{\"code\":\"ITEMS\",\"on\":true,"
				+ "\"elements\":[{\"code\":\"VAT\",\"on\":false},{\"code\":\"FOO\",\"on\":true}]}]");
		rows.put("SALE", row);
		TicketTemplateDTO read = service.saved(TicketDocumentType.SALE).get();
		assertEquals(80, read.getLayout().get("paperWidth"));
		assertEquals("NORMAL", read.getLayout().get("fontSize"));
		assertEquals("COMPACT", read.getLayout().get("spacing"), "format 1: compact = COMPACT");
		assertFalse(read.getLayout().containsKey("compact"));
		assertFalse(read.getLayout().containsKey("margin"));
		assertTrue(on(read, "TOTALS", "TOTAL"));
		assertEquals(Collections.singletonMap("size", "MEDIUM"), element(read, "TOTALS", "TOTAL").getOptions());
		assertTrue(on(read, "ITEMS", "VAT"));
		// TOTALS before ITEMS as in the row; the sections it lacks after the one before them in the catalogue
		assertEquals(Arrays.asList("HEADER", "TOP_TEXT", "INFO", "TOTALS", "VAT_BY_RATE", "PAYMENTS", "LOYALTY", "BARCODE", "FOOTER",
				"ITEMS", "TOMBOLA"), order(read));

		row.setBlocks("not json");
		row.setLayout("not json");
		TicketTemplateDTO broken = service.saved(TicketDocumentType.SALE).get();
		assertEquals(SALE_ORDER, order(broken));
		assertEquals("AIRY", broken.getLayout().get("spacing"));
	}

	@Test
	@DisplayName("Event log: the first save (its values), a change (only what changed: the layout, the switches, the"
			+ " options), a save without change (nothing), a reset (its values of before), a reset without a row (nothing)")
	void events() {
		service.save("SALE", sent(t -> { }), "admin");
		EventLogEntry created = log.only("TICKET_TEMPLATE_SAVED");
		assertEquals("TICKET_TEMPLATE", created.getSubjectType());
		assertEquals("SALE", created.getSubjectId());
		assertTrue(created.getDetails().startsWith("Modèle de ticket « Ticket de vente » créé : Papier 80 mm ; Taille Normale ;"
				+ " Espacement Aérée ; Lignes avant la coupe 0 ; Séparateurs Trait plein ; TVA affichée ; Prix HT masqué ; Ordre En-tête, "), created.getDetails());
		assertTrue(created.getDetails().endsWith("; Options par défaut."), created.getDetails());

		service.save("SALE", sent(t -> {
			t.getLayout().put("spacing", "COMPACT");
			set(t, "INFO", "CASHIER", false);
			element(t, "HEADER", "LOGO").getOptions().put("width", 50);
			element(t, "HEADER", "LOGO").getOptions().put("align", "RIGHT");
		}), "admin");
		assertEquals(2, log.rows.size());
		assertEquals("Modèle de ticket « Ticket de vente » modifié : Espacement : Aérée → Compacte ; Masqués : Adresse,"
				+ " Code article, Code-barres de l'article, Prix unitaire, TVA par taux → Adresse, Caissier,"
				+ " Code article, Code-barres de l'article, Prix unitaire, TVA par taux ; Options : par défaut"
				+ " → Logo (largeur 50 %,"
				+ " position à droite).", log.rows.get(1).getDetails());

		service.save("SALE", service.saved(TicketDocumentType.SALE).get(), "admin");
		assertEquals(2, log.rows.size(), "nothing changed: no event");

		assertTrue(service.reset("SALE"));
		assertTrue(rows.isEmpty());
		assertEquals("TICKET_TEMPLATE_RESET", log.rows.get(2).getCode());
		assertTrue(log.rows.get(2).getDetails().startsWith("Modèle de ticket « Ticket de vente » réinitialisé"));

		assertFalse(service.reset("SALE"));
		assertEquals(3, log.rows.size());
	}

	@Test
	@DisplayName("Part 2: the top text (3 lines, empty), the thank-you (2 lines) and the footer text (6 lines) of 48"
			+ " characters, null = the built-in text; a longer one refused (TICKET_TEMPLATE_TEXT), \\r dropped; the"
			+ " tombola's switch on and free; the contact in four rows; the passenger code hidden or not")
	void part2() {
		TicketTemplateDTO d = service.defaults(TicketDocumentType.SALE);
		assertEquals(Collections.singletonMap("text", ""), element(d, "TOP_TEXT", "TEXT").getOptions());
		assertEquals(Collections.singletonMap("text", null), element(d, "FOOTER", "THANK_YOU").getOptions());
		assertEquals(Collections.singletonMap("text", null), element(d, "FOOTER", "FOOTER_NOTE").getOptions());
		assertEquals(Collections.singletonMap("passenger", "SHOW"), element(d, "INFO", "CUSTOMER_CODE").getOptions());
		assertEquals(Arrays.asList("THANK_YOU", "WEBSITE", "EMAIL", "PHONE", "FAX", "MF", "FOOTER_NOTE", "SOFTWARE_LABEL"),
				section(d, "FOOTER").getElements().stream().map(ElementDTO::getCode).collect(Collectors.toList()));
		// step 6 part 1: the section on by default, TOMBOLA_ENABLED or not (it decides alone at the till)
		assertTrue(section(d, "TOMBOLA").getOn(), "TOMBOLA_ENABLED absent: on all the same");
		settings.put("TOMBOLA_ENABLED", "true");
		assertTrue(section(service.defaults(TicketDocumentType.SALE), "TOMBOLA").getOn(), "TOMBOLA_ENABLED true: on");
		settings.put("PASSENGER_CUSTOMER", "PASSAGER");
		assertEquals("PASSAGER", service.page().get("passengerCode"));

		String six = "Ligne 1\nLigne 2\nLigne 3\nLigne 4\nLigne 5\n" + new String(new char[48]).replace('\0', 'x');
		TicketTemplateDTO saved = service.save("SALE", sent(t -> {
			element(t, "TOP_TEXT", "TEXT").getOptions().put("text", "Soldes d'hiver\r\njusqu'au 31/01");
			element(t, "FOOTER", "THANK_YOU").getOptions().put("text", "À bientôt !");
			element(t, "FOOTER", "FOOTER_NOTE").getOptions().put("text", six);
			element(t, "INFO", "CUSTOMER_CODE").getOptions().put("passenger", "HIDE");
			set(t, "FOOTER", "FAX", false);
			section(t, "TOMBOLA").setOn(false);
		}), "admin");
		assertEquals("Soldes d'hiver\njusqu'au 31/01", element(saved, "TOP_TEXT", "TEXT").getOptions().get("text"));
		assertEquals(six, element(saved, "FOOTER", "FOOTER_NOTE").getOptions().get("text"));
		assertEquals("HIDE", element(saved, "INFO", "CUSTOMER_CODE").getOptions().get("passenger"));
		assertFalse(on(saved, "FOOTER", "FAX"));
		assertFalse(section(saved, "TOMBOLA").getOn(), "the template decides, TOMBOLA_ENABLED true or not");
		rows.clear();

		assertEquals("TICKET_TEMPLATE_TEXT", refusal(t -> element(t, "TOP_TEXT", "TEXT").getOptions().put("text", "1\n2\n3\n4")));
		assertEquals("TICKET_TEMPLATE_TEXT", refusal(t -> element(t, "FOOTER", "FOOTER_NOTE").getOptions().put("text", six + "\n7")));
		assertEquals("TICKET_TEMPLATE_TEXT", refusal(t -> element(t, "FOOTER", "THANK_YOU").getOptions()
				.put("text", new String(new char[49]).replace('\0', 'x'))));
		assertEquals("TICKET_TEMPLATE_TEXT", refusal(t -> element(t, "FOOTER", "THANK_YOU").getOptions().put("text", 12)));
		assertEquals("TICKET_TEMPLATE_OPTION", refusal(t -> element(t, "INFO", "CUSTOMER_CODE").getOptions().put("passenger", "NO")));
	}

	/** Step 6 part 1: the sale ticket's row the carry of db/3.5.0/update.sql wrote on pos_store_b (run A), as written. */
	static final String CARRIED_SALE = "[{\"code\":\"HEADER\",\"on\":true,\"elements\":[{\"code\":\"ADDRESS\",\"on\":true}]},{\"code\":\"LOYALTY\",\"on\":true,\""
			+ "elements\":[{\"code\":\"EARNED\",\"on\":true},{\"code\":\"BALANCE\",\"on\":false}]},{\"code\":\"FOOTER\",\"on\":true,\"e"
			+ "lements\":[{\"code\":\"THANK_YOU\",\"on\":true,\"options\":{\"text\":\"Merci \\\"et\\\" à bientôt \\\\ chez nous, tout"
			+ "e l'équipe de la Boutique Test vous remercie !\"}},{\"code\":\"FOOTER_NOTE\",\"on\":true,\"options\":{\"text\":"
			+ "\"Échange sous 7 jours\\n  avec ce ticket\\n\\nArticles soldés, cartes cadeaux et produits d'hygiène ni "
			+ "repris ni échangés\\nLigne 5\\nLigne 6\\nLigne 7\\tfin\"}},{\"code\":\"SOFTWARE_LABEL\",\"on\":false}]},{\"code\""
			+ ":\"TOMBOLA\",\"on\":true,\"elements\":[]}]";

	/** The return voucher's row of run B (no ticket footer text: the invoice footer note, on one line). */
	static final String CARRIED_RETURN_VOUCHER = "[{\"code\":\"HEADER\",\"on\":true,\"elements\":[{\"code\":\"ADDRESS\",\"on\":true}]},{\"code\":\"FOOTER\",\"on\":true,\"e"
			+ "lements\":[{\"code\":\"FOOTER_NOTE\",\"on\":true,\"options\":{\"text\":\"Banque BIAT  RIB 08 000 0000000000 00\"}"
			+ "},{\"code\":\"SOFTWARE_LABEL\",\"on\":false}]}]";

	static TicketTemplate carriedRow(String type, String blocks) {
		TicketTemplate row = new TicketTemplate();
		row.setDocumentType(type);
		row.setLayout(null);
		row.setBlocks(blocks);
		row.setFormatVersion(2);
		row.setOrigin("LOCAL");
		row.setCreatedBy("upgrade 3.5.0");
		row.setUpdatedBy("upgrade 3.5.0");
		return row;
	}

	@Test
	@DisplayName("Step 6 part 1: the carried rows, the exact JSON the upgrade script writes, read back complete: the sections"
			+ " in the catalogue's order, the default layout, every element not carried its default, the carried switches and"
			+ " texts (escapes undone, a text over the limits kept); a save of it checks the limits; the page gives it to the till")
	@SuppressWarnings("unchecked")
	void carriedRows() {
		rows.put("SALE", carriedRow("SALE", CARRIED_SALE));
		TicketTemplateDTO sale = service.saved(TicketDocumentType.SALE).get();
		assertEquals(SALE_ORDER, order(sale));
		assertEquals(service.defaults(TicketDocumentType.SALE).getLayout(), sale.getLayout(), "no layout: the default");
		assertEquals("LOCAL", sale.getOrigin());
		assertEquals("upgrade 3.5.0", sale.getUpdatedBy());
		assertTrue(on(sale, "HEADER", "ADDRESS"));
		assertTrue(on(sale, "LOYALTY", "EARNED"));
		assertFalse(on(sale, "LOYALTY", "BALANCE"));
		assertTrue(on(sale, "FOOTER", "THANK_YOU"));
		assertFalse(on(sale, "FOOTER", "SOFTWARE_LABEL"));
		assertTrue(section(sale, "TOMBOLA").getOn());
		String thanks = (String) element(sale, "FOOTER", "THANK_YOU").getOptions().get("text");
		assertEquals("Merci \"et\" à bientôt \\ chez nous, toute l'équipe de la Boutique Test vous remercie !", thanks);
		assertTrue(thanks.length() > 48, "longer than a line of the page: kept");
		String note = (String) element(sale, "FOOTER", "FOOTER_NOTE").getOptions().get("text");
		assertEquals("Échange sous 7 jours\n  avec ce ticket\n\nArticles soldés, cartes cadeaux et produits d'hygiène ni repris"
				+ " ni échangés\nLigne 5\nLigne 6\nLigne 7\tfin", note);
		assertEquals(7, note.split("\n").length, "7 lines, more than the page's 6: kept");
		// every element the script does not name: its catalogue default
		TicketTemplateDTO d = service.defaults(TicketDocumentType.SALE);
		for (SectionDTO s : d.getSections()) {
			if (!Arrays.asList("HEADER", "LOYALTY", "FOOTER", "TOMBOLA").contains(s.getCode())) {
				assertEquals(s.getOn(), section(sale, s.getCode()).getOn(), s.getCode());
				for (ElementDTO e : s.getElements()) {
					assertEquals(e.getOn(), on(sale, s.getCode(), e.getCode()), s.getCode() + "." + e.getCode());
					assertEquals(e.getOptions(), element(sale, s.getCode(), e.getCode()).getOptions(), s.getCode() + "." + e.getCode());
				}
			}
		}
		assertEquals(element(d, "HEADER", "LOGO").getOptions(), element(sale, "HEADER", "LOGO").getOptions());
		assertTrue(on(sale, "HEADER", "TITLE"));
		assertTrue(on(sale, "FOOTER", "WEBSITE"));
		assertTrue(on(sale, "FOOTER", "MF"));
		// a save of the carried template: the limits checked (the page asks to shorten first)
		TicketTemplateException refused = assertThrows(TicketTemplateException.class, () -> service.save("SALE", sale, "admin"));
		assertEquals("TICKET_TEMPLATE_TEXT", refused.getCode());
		assertEquals(CARRIED_SALE, rows.get("SALE").getBlocks(), "the row untouched");
		// the page (what the till reads): the carried template as the document's template
		List<Map<String, Object>> documents = (List<Map<String, Object>>) service.page().get("documents");
		TicketTemplateDTO printed = (TicketTemplateDTO) documents.stream().filter(x -> "SALE".equals(x.get("type"))).findFirst().get()
				.get("template");
		assertEquals(note, element(printed, "FOOTER", "FOOTER_NOTE").getOptions().get("text"));

		rows.put("RETURN_VOUCHER", carriedRow("RETURN_VOUCHER", CARRIED_RETURN_VOUCHER));
		TicketTemplateDTO voucher = service.saved(TicketDocumentType.RETURN_VOUCHER).get();
		TicketTemplateDTO voucherDefault = service.defaults(TicketDocumentType.RETURN_VOUCHER);
		assertEquals(order(voucherDefault), order(voucher));
		assertTrue(on(voucher, "HEADER", "ADDRESS"));
		assertFalse(on(voucher, "FOOTER", "SOFTWARE_LABEL"));
		assertEquals("Banque BIAT  RIB 08 000 0000000000 00", element(voucher, "FOOTER", "FOOTER_NOTE").getOptions().get("text"));
		assertEquals(element(voucherDefault, "FOOTER", "MESSAGE").getOptions(), element(voucher, "FOOTER", "MESSAGE").getOptions());
		assertTrue(on(voucher, "FOOTER", "VALIDITY"));
		assertTrue(on(voucher, "HEADER", "BADGE"));
	}

	/** A document's default with a change, saved; the refusal's code when refused (nothing saved). */
	String refusalOf(TicketDocumentType type, Consumer<TicketTemplateDTO> change) {
		TicketTemplateDTO t = service.defaults(type);
		change.accept(t);
		TicketTemplateException e = assertThrows(TicketTemplateException.class, () -> service.save(type.name(), t, "admin"));
		assertTrue(rows.isEmpty(), "nothing saved");
		return e.getCode();
	}

	@Test
	@DisplayName("Step 3: the return voucher and the cash refund slip have their own blocks, the same layout and options;"
			+ " their locked blocks refused off (the voucher's number, original ticket, date, validity, barcode; the"
			+ " refund's number, original ticket, date; both the lines, the VAT, the amount, the MF); a save of each")
	void returnDocuments() {
		TicketTemplateDTO voucher = service.defaults(TicketDocumentType.RETURN_VOUCHER);
		assertEquals(Arrays.asList("HEADER", "TOP_TEXT", "INFO", "ITEMS", "TOTALS", "PAYMENTS", "BARCODE", "FOOTER"),
				order(voucher));
		assertEquals(customerLayout(), voucher.getLayout());
		assertEquals(Arrays.asList("NUMBER", "ORIGINAL_TICKET", "DATE", "VALID_UNTIL", "CASHIER", "CUSTOMER_CODE"),
				section(voucher, "INFO").getElements().stream().map(ElementDTO::getCode).collect(Collectors.toList()));
		assertEquals(Collections.singletonMap("text", null), element(voucher, "FOOTER", "MESSAGE").getOptions());
		assertTrue(element(voucher, "INFO", "CUSTOMER_CODE").getOptions().isEmpty(),
				"no passenger option on a return document");
		TicketTemplateDTO refund = service.defaults(TicketDocumentType.CASH_REFUND);
		assertEquals(Arrays.asList("HEADER", "TOP_TEXT", "INFO", "ITEMS", "TOTALS", "FOOTER"), order(refund));

		for (String[] locked : new String[][] { { "INFO", "NUMBER" }, { "INFO", "ORIGINAL_TICKET" }, { "INFO", "DATE" },
				{ "INFO", "VALID_UNTIL" }, { "ITEMS", "LINES" }, { "ITEMS", "VAT" }, { "TOTALS", "TOTAL" },
				{ "TOTALS", "TOTAL_VAT" }, { "FOOTER", "MF" }, { "HEADER", "STORE_NAME" }, { "HEADER", "DUPLICATE" } }) {
			assertEquals("TICKET_TEMPLATE_LOCKED", refusalOf(TicketDocumentType.RETURN_VOUCHER,
					t -> set(t, locked[0], locked[1], false)), "voucher " + locked[1]);
		}
		assertEquals("TICKET_TEMPLATE_LOCKED", refusalOf(TicketDocumentType.RETURN_VOUCHER, t -> section(t, "BARCODE").setOn(false)));
		for (String[] locked : new String[][] { { "INFO", "NUMBER" }, { "INFO", "ORIGINAL_TICKET" }, { "INFO", "DATE" },
				{ "ITEMS", "VAT" }, { "TOTALS", "TOTAL" }, { "FOOTER", "MF" } }) {
			assertEquals("TICKET_TEMPLATE_LOCKED", refusalOf(TicketDocumentType.CASH_REFUND,
					t -> set(t, locked[0], locked[1], false)), "refund " + locked[1]);
		}
		assertEquals("TICKET_TEMPLATE_UNKNOWN_SECTION", refusalOf(TicketDocumentType.CASH_REFUND,
				t -> t.getSections().add(new SectionDTO("TOMBOLA", true, new ArrayList<>()))));

		TicketTemplateDTO saved = service.save("RETURN_VOUCHER", with(voucher, t -> {
			t.getLayout().put("spacing", "COMPACT");
			set(t, "HEADER", "BADGE", false);
			section(t, "PAYMENTS").setOn(false);
			element(t, "FOOTER", "MESSAGE").getOptions().put("text", "Valable dans tous nos magasins");
		}), "admin");
		assertEquals("COMPACT", saved.getLayout().get("spacing"));
		assertFalse(on(saved, "HEADER", "BADGE"));
		assertFalse(section(saved, "PAYMENTS").getOn());
		assertEquals("Valable dans tous nos magasins", element(saved, "FOOTER", "MESSAGE").getOptions().get("text"));
		assertTrue(rows.containsKey("RETURN_VOUCHER"));
		assertFalse(rows.containsKey("SALE"), "one row per document");
		assertEquals("TICKET_TEMPLATE_SAVED", log.rows.get(log.rows.size() - 1).getCode());
		assertTrue(log.rows.get(log.rows.size() - 1).getDetails().startsWith("Modèle de ticket « Bon de retour » créé"));
		assertTrue(service.reset("RETURN_VOUCHER"));
		assertFalse(rows.containsKey("RETURN_VOUCHER"));
	}

	@Test
	@DisplayName("Step 3 part 2: the warranty ticket (its blocks, the customer layout; locked: the store's name, DUPLICATA,"
			+ " the warranty's number, ticket, item, dates, the item line, the MF; the amounts free) and the tombola slip"
			+ " (one section, no layout: a layout key refused; locked: the section, the sale's number, the member's name);"
			+ " the event log names a block as its document prints it")
	void warrantyAndTombola() {
		TicketTemplateDTO warranty = service.defaults(TicketDocumentType.WARRANTY);
		assertEquals(Arrays.asList("HEADER", "TOP_TEXT", "INFO", "ITEMS", "TOTALS", "BARCODE", "FOOTER"), order(warranty));
		assertEquals(customerLayout(), warranty.getLayout());
		assertEquals(Arrays.asList("NUMBER", "TICKET", "ITEM", "START", "END", "DATE"),
				section(warranty, "INFO").getElements().stream().map(ElementDTO::getCode).collect(Collectors.toList()));
		assertFalse(on(warranty, "ITEMS", "VAT"), "the line's VAT rate: new, off");
		for (String[] locked : new String[][] { { "HEADER", "STORE_NAME" }, { "HEADER", "DUPLICATE" }, { "INFO", "NUMBER" },
				{ "INFO", "TICKET" }, { "INFO", "ITEM" }, { "INFO", "START" }, { "INFO", "END" }, { "ITEMS", "LINES" },
				{ "FOOTER", "MF" } }) {
			assertEquals("TICKET_TEMPLATE_LOCKED", refusalOf(TicketDocumentType.WARRANTY,
					t -> set(t, locked[0], locked[1], false)), "warranty " + locked[1]);
		}
		assertEquals("TICKET_TEMPLATE_LOCKED", refusalOf(TicketDocumentType.WARRANTY, t -> section(t, "INFO").setOn(false)));
		TicketTemplateDTO amountsOff = service.save("WARRANTY", with(warranty, t -> {
			section(t, "ITEMS").setOn(false);
			set(t, "TOTALS", "TOTAL", false);
			set(t, "INFO", "DATE", false);
		}), "admin");
		assertFalse(section(amountsOff, "ITEMS").getOn());
		assertFalse(on(amountsOff, "TOTALS", "TOTAL"));
		assertTrue(log.rows.get(log.rows.size() - 1).getDetails().contains("Article sous garantie"),
				"the warranty's TOTAL named as it prints: " + log.rows.get(log.rows.size() - 1).getDetails());
		rows.clear();

		TicketTemplateDTO slip = service.defaults(TicketDocumentType.TOMBOLA_SLIP);
		assertEquals(Collections.singletonList("SLIP"), order(slip));
		assertTrue(slip.getLayout().isEmpty());
		assertEquals(Arrays.asList("NEW_PAGE", "TITLE", "NUMBER", "BARCODE", "NAME", "PHONE"),
				section(slip, "SLIP").getElements().stream().map(ElementDTO::getCode).collect(Collectors.toList()));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusalOf(TicketDocumentType.TOMBOLA_SLIP, t -> section(t, "SLIP").setOn(false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusalOf(TicketDocumentType.TOMBOLA_SLIP, t -> set(t, "SLIP", "NUMBER", false)));
		assertEquals("TICKET_TEMPLATE_LOCKED", refusalOf(TicketDocumentType.TOMBOLA_SLIP, t -> set(t, "SLIP", "NAME", false)));
		assertEquals("TICKET_TEMPLATE_UNKNOWN_OPTION",
				refusalOf(TicketDocumentType.TOMBOLA_SLIP, t -> t.getLayout().put("paperWidth", 80)));
		TicketTemplateDTO saved = service.save("TOMBOLA_SLIP", with(slip, t -> {
			set(t, "SLIP", "NEW_PAGE", false);
			set(t, "SLIP", "PHONE", false);
		}), "admin");
		assertFalse(on(saved, "SLIP", "NEW_PAGE"));
		String details = log.rows.get(log.rows.size() - 1).getDetails();
		assertTrue(details.startsWith("Modèle de ticket « Ticket de tombola » créé : Ordre Ticket de tombola ;"), details);
		assertFalse(details.contains("Papier"), "no layout lines: " + details);
		assertTrue(details.contains("Sur un ticket à part, Téléphone du membre"), details);
	}

	@Test
	@DisplayName("Step 3 part 2: a block named as its document prints it, else the common name")
	void labelsByDocument() {
		assertEquals("Numéro de bon", TicketBlockLabels.fr(TicketDocumentType.RETURN_VOUCHER, "INFO.NUMBER"));
		assertEquals("Remboursé en espèces", TicketBlockLabels.fr(TicketDocumentType.CASH_REFUND, "TOTALS.TOTAL"));
		assertEquals("N° de garantie", TicketBlockLabels.fr(TicketDocumentType.WARRANTY, "INFO.NUMBER"));
		assertEquals("Numéro de vente", TicketBlockLabels.fr(TicketDocumentType.SALE, "INFO.NUMBER"));
		assertEquals("Caissier", TicketBlockLabels.fr(TicketDocumentType.RETURN_VOUCHER, "INFO.CASHIER"));
		assertEquals("TOTAL", TicketBlockLabels.fr(null, "TOTALS.TOTAL"));
	}

	@Test
	@DisplayName("Step 5, a head office: the built-in defaults (its own Company Information and General setup not read);"
			+ " a save and a reset are changes of the copies down; the copy for the stores carries the built-in texts for"
			+ " the texts left null; the types saved")
	void headOffice() {
		settings.put("TOMBOLA_ENABLED", "true");
		settings.put("TICKET_SHOW_LOYALTY_BALANCE", "false");
		List<TicketDocumentType> changed = new ArrayList<>();
		service.setMode(TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")));
		service.setChanges(changed::add);
		assertTrue(service.isHeadOffice());
		TicketTemplateDTO d = service.defaults(TicketDocumentType.SALE);
		assertFalse(on(d, "HEADER", "ADDRESS"), "no address line (built-in), whatever its Company Information says");
		assertTrue(on(d, "FOOTER", "THANK_YOU"), "the thank-you line (built-in)");
		assertTrue(on(d, "LOYALTY", "BALANCE"), "the balance row (built-in)");
		assertTrue(section(d, "TOMBOLA").getOn(), "the tombola slip's section on (built-in, step 6): each store's TOMBOLA_ENABLED decides");

		service.save("SALE", d, "admin");
		service.save("CASH_MOVEMENT_SLIP", service.defaults(TicketDocumentType.CASH_MOVEMENT_SLIP), "admin");
		assertEquals(Arrays.asList(TicketDocumentType.SALE, TicketDocumentType.CASH_MOVEMENT_SLIP), changed);
		assertEquals(2, service.savedTypes().size());
		TicketTemplateDTO copy = service.copyForStores(TicketDocumentType.SALE).get();
		assertEquals("SALE", copy.getDocumentType());
		assertEquals(TicketTemplateService.HEAD_OFFICE, copy.getOrigin());
		assertEquals(TicketTemplateService.BUILT_IN_THANK_YOU, element(copy, "FOOTER", "THANK_YOU").getOptions().get("text"),
				"a null thank-you text sent as the built-in one (what null means everywhere since step 6)");
		assertEquals("", element(copy, "FOOTER", "FOOTER_NOTE").getOptions().get("text"), "no footer text");
		assertFalse(service.copyForStores(TicketDocumentType.RETURN_VOUCHER).isPresent(), "none saved: none sent");
		assertTrue(service.reset("SALE"));
		assertEquals(TicketDocumentType.SALE, changed.get(2), "a reset is a change (answered as removed)");
		assertFalse(service.reset("SALE"));
		assertEquals(3, changed.size(), "a reset without a row records nothing");
		assertEquals(true, service.page().get("headOffice"));
	}

	@Test
	@DisplayName("Step 5, a store: managed by its head office, a save and a reset are refused (403 TICKET_TEMPLATE_MANAGED)"
			+ " and the page says so; a template received is saved HEAD_OFFICE (lenient, unchanged twice), a removal deletes"
			+ " only a row received; a save makes a row the store's own (LOCAL)")
	void managedStore() {
		boolean[] managed = { true };
		service.setLink(() -> managed[0]);
		assertEquals(true, service.page().get("managedByHeadOffice"));
		TicketTemplateException save = assertThrows(TicketTemplateException.class, () -> service.save("SALE", sent(t -> { }), "admin"));
		assertEquals(403, save.getStatus());
		assertEquals("TICKET_TEMPLATE_MANAGED", save.getCode());
		assertEquals("TICKET_TEMPLATE_MANAGED", assertThrows(TicketTemplateException.class, () -> service.reset("SALE")).getCode());

		TicketTemplateDTO copy = sent(t -> t.getLayout().put("spacing", "COMPACT"));
		copy.getLayout().put("aLaterOption", 3); // a later version's: dropped (lenient)
		assertTrue(service.receive(TicketDocumentType.SALE, copy));
		assertFalse(service.receive(TicketDocumentType.SALE, copy), "the same copy again: unchanged");
		TicketTemplate row = rows.get("SALE");
		assertEquals(TicketTemplateService.HEAD_OFFICE, row.getOrigin());
		assertEquals(TicketTemplateService.HEAD_OFFICE_BY, row.getUpdatedBy());
		assertEquals("COMPACT", service.saved(TicketDocumentType.SALE).get().getLayout().get("spacing"));
		assertFalse(service.saved(TicketDocumentType.SALE).get().getLayout().containsKey("aLaterOption"));
		int events = log.rows.size();
		assertTrue(service.removeReceived(TicketDocumentType.SALE));
		assertFalse(rows.containsKey("SALE"));
		assertEquals(events, log.rows.size(), "a reception or a removal is no event");

		managed[0] = false;
		assertTrue(service.receive(TicketDocumentType.RETURN_VOUCHER, service.defaults(TicketDocumentType.RETURN_VOUCHER)));
		service.save("RETURN_VOUCHER", service.saved(TicketDocumentType.RETURN_VOUCHER).get(), "admin");
		assertEquals(TicketTemplateService.LOCAL, rows.get("RETURN_VOUCHER").getOrigin(), "a save: the store's own");
		assertFalse(service.removeReceived(TicketDocumentType.RETURN_VOUCHER), "a row of the store's own is never removed");
		assertTrue(rows.containsKey("RETURN_VOUCHER"));
	}

	private static TicketTemplateDTO with(TicketTemplateDTO t, Consumer<TicketTemplateDTO> change) {
		change.accept(t);
		return t;
	}
}
