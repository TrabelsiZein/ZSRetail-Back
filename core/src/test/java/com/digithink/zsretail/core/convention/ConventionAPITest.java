package com.digithink.zsretail.core.convention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.filter.OncePerRequestFilter;

import com.digithink.zsretail.core.convention.controller.ConventionAPI;
import com.digithink.zsretail.core.convention.dto.ConventionStatementRowDTO;
import com.digithink.zsretail.core.convention.dto.ConventionStatementTicketDTO;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.service.ConventionCards;
import com.digithink.zsretail.core.convention.service.ConventionEvents;
import com.digithink.zsretail.core.convention.service.ConventionService;
import com.digithink.zsretail.core.convention.service.ConventionStatementPeriod;
import com.digithink.zsretail.core.convention.service.ConventionStatementQuery;
import com.digithink.zsretail.core.convention.service.ConventionStatementSource;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * 3.6.0, conventions step 1, part B3: /conventions over HTTP, standalone MockMvc over the real ConventionAPI and the real
 * service (ConventionTestBed: H2; each request one transaction, rolled back on an answer of 400 and above), JSON as
 * the application writes it (dates as text). The rights (403 CONVENTION_FORBIDDEN), each refusal's status, code and
 * params, 404, 409; the bean only with convention.enabled=true (off: no endpoint, 404).
 */
class ConventionAPITest {

	private final ConventionTestBed bed = new ConventionTestBed();
	private final CurrentUserProvider current = mock(CurrentUserProvider.class);
	private final Set<String> held = new HashSet<>();
	private MockMvc mvc;
	private ConventionAPI api;

	/** Each request in a transaction of the bed's session, as the service's @Transactional. */
	private final class InTransaction extends OncePerRequestFilter {
		@Override
		protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
				throws ServletException, IOException {
			bed.session.beginTransaction();
			try {
				chain.doFilter(request, response);
			} finally {
				if (response.getStatus() < 400) {
					bed.session.getTransaction().commit();
				} else {
					bed.session.getTransaction().rollback();
				}
				bed.session.clear();
			}
		}
	}

	@BeforeEach
	void setUp() {
		api = new ConventionAPI();
		ReflectionTestUtils.setField(api, "service", bed.service);
		ReflectionTestUtils.setField(api, "cards", bed.cardService);
		ReflectionTestUtils.setField(api, "cardImport", bed.cardImport);
		ReflectionTestUtils.setField(api, "currentUserProvider", current);
		when(current.getCurrentUserName()).thenReturn("admin");
		when(current.currentUserHasPermission(anyString())).thenAnswer(call -> held.contains(call.getArgument(0)));
		held.addAll(Arrays.asList(ConventionAPI.READ, ConventionAPI.WRITE));
		mvc = MockMvcBuilders.standaloneSetup(api).addFilters(new InTransaction())
				.setMessageConverters(new org.springframework.http.converter.ByteArrayHttpMessageConverter(),
						new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
								.featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build())) // as Spring Boot
				.build();
	}

	@AfterEach
	void close() {
		bed.close();
	}

	/** A JSON body, any answer accepted (a file, or a JSON refusal). */
	private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, String body) {
		return request.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
		return request.accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private static final String MIN = "{\"code\":\" min \",\"name\":\"Ministère de la Santé\",\"organisation\":\"Ministère\","
			+ "\"startDate\":\"2026-11-01\",\"endDate\":\"2027-10-31\",\"maxAmountPerMonth\":250.5}";

	private long createMin() throws Exception {
		mvc.perform(json(post("/conventions"), MIN)).andExpect(status().isOk());
		return bed.conventions.findByCode("MIN").get().getId();
	}

	private ResultActions refusal(ResultActions call, int status, String code) throws Exception {
		return call.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code))
				.andExpect(jsonPath("$.error").isNotEmpty());
	}

	@Test
	@DisplayName("POST: 200, the convention as the page reads it (dates as text, the state, the cards, the settings free);"
			+ " GET /{id} the same; GET the list with its page")
	void createAndRead() throws Exception {
		mvc.perform(json(post("/conventions"), MIN)).andExpect(status().isOk())
				.andExpect(jsonPath("$.code").value("MIN"))
				.andExpect(jsonPath("$.startDate").value("2026-11-01"))
				.andExpect(jsonPath("$.status").value("ACTIVE"))
				.andExpect(jsonPath("$.state").value("ACTIVE"))
				.andExpect(jsonPath("$.recognition").value("CARDS"))
				.andExpect(jsonPath("$.maxAmountPerMonth").value(250.5))
				.andExpect(jsonPath("$.cardDigits").value(5))
				.andExpect(jsonPath("$.origin").value("LOCAL"))
				.andExpect(jsonPath("$.cardsActive").value(0))
				.andExpect(jsonPath("$.cardSettingsFixed").value(false))
				.andExpect(jsonPath("$.createdBy").value("admin"));
		long id = bed.conventions.findByCode("MIN").get().getId();
		mvc.perform(get("/conventions/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.name")
				.value("Ministère de la Santé"));
		mvc.perform(get("/conventions").param("state", "all").param("q", "santé")).andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.content[0].code").value("MIN"));
		assertEquals("CONVENTION_CREATED", bed.log.only("CONVENTION_CREATED").getCode());
	}

	@Test
	@DisplayName("The rights: the reads need read:admin-conventions, every change write:admin-conventions; 403"
			+ " CONVENTION_FORBIDDEN with the permission, nothing changed")
	void rights() throws Exception {
		long id = createMin();
		held.remove(ConventionAPI.WRITE);
		mvc.perform(get("/conventions")).andExpect(status().isOk());
		mvc.perform(get("/conventions/" + id)).andExpect(status().isOk());
		for (MockHttpServletRequestBuilder change : Arrays.asList(json(post("/conventions"), MIN.replace("min", "other")),
				json(put("/conventions/" + id), MIN), json(put("/conventions/" + id + "/status"), "{\"status\":\"SUSPENDED\"}"),
				delete("/conventions/" + id))) {
			refusal(mvc.perform(change), 403, "CONVENTION_FORBIDDEN")
					.andExpect(jsonPath("$.params.permission").value(ConventionAPI.WRITE));
		}
		held.clear();
		refusal(mvc.perform(get("/conventions")), 403, "CONVENTION_FORBIDDEN")
				.andExpect(jsonPath("$.params.permission").value(ConventionAPI.READ));
		refusal(mvc.perform(get("/conventions/" + id)), 403, "CONVENTION_FORBIDDEN");
		assertEquals(1, bed.conventions.count());
		assertEquals(ConventionStatus.ACTIVE, bed.row(id).getStatus());
	}

	@Test
	@DisplayName("Each refusal: 400 with its code and params, the change rolled back")
	void refusals() throws Exception {
		long id = createMin();
		refusal(mvc.perform(json(post("/conventions"), MIN)), 400, "CONVENTION_CODE_TAKEN")
				.andExpect(jsonPath("$.params.code").value("MIN"));
		refusal(mvc.perform(json(post("/conventions"), MIN.replace(" min ", "MIN 2"))), 400, "CONVENTION_CODE_INVALID")
				.andExpect(jsonPath("$.params.code").value("MIN 2"));
		refusal(mvc.perform(json(post("/conventions"), "{\"code\":\"X\"}")), 400, "CONVENTION_NAME_REQUIRED");
		refusal(mvc.perform(json(post("/conventions"), MIN.replace("min", "B").replace("2027-10-31", "2026-10-31"))), 400,
				"CONVENTION_END_BEFORE_START").andExpect(jsonPath("$.params.end").value("2026-10-31"));
		refusal(mvc.perform(json(post("/conventions"), MIN.replace("min", "C").replace("250.5", "0"))), 400,
				"CONVENTION_LIMIT_INVALID").andExpect(jsonPath("$.params.field").value("maxAmountPerMonth"));
		refusal(mvc.perform(json(put("/conventions/" + id), MIN.replace(" min ", "MIN-2"))), 400, "CONVENTION_CODE_FIXED")
				.andExpect(jsonPath("$.params.asked").value("MIN-2"));
		bed.card(id, "MIN-00001", ConventionCardStatus.ACTIVE);
		refusal(mvc.perform(json(put("/conventions/" + id), MIN.replace("}", ",\"cardDigits\":6}"))), 400,
				"CONVENTION_CARD_SETTINGS_FIXED").andExpect(jsonPath("$.params.field").value("cardDigits"));
		refusal(mvc.perform(json(put("/conventions/" + id + "/status"), "{\"status\":\"GONE\"}")), 400,
				"CONVENTION_STATUS_UNKNOWN");
		refusal(mvc.perform(delete("/conventions/" + id)), 400, "CONVENTION_HAS_CARDS")
				.andExpect(jsonPath("$.params.cards").value(1));
		refusal(mvc.perform(get("/conventions").param("state", "GONE")), 400, "CONVENTION_STATE_UNKNOWN");
		mvc.perform(get("/conventions").param("state", "EXPIRED")).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
		assertEquals(1, bed.conventions.count());
		assertEquals("Ministère de la Santé", bed.row(id).getName());
	}

	@Test
	@DisplayName("Edit, suspend, reactivate, delete: 200 each; the status and origin of a form ignored; 404 for a"
			+ " convention that is not there")
	void changes() throws Exception {
		long id = createMin();
		mvc.perform(json(put("/conventions/" + id), MIN.replace("}", ",\"status\":\"SUSPENDED\",\"origin\":\"HEAD_OFFICE\","
				+ "\"lastCardSeq\":99,\"maxUsesPerDay\":1}"))).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("ACTIVE"))
				.andExpect(jsonPath("$.origin").value("LOCAL"))
				.andExpect(jsonPath("$.maxUsesPerDay").value(1));
		assertEquals(0L, bed.row(id).getLastCardSeq());
		mvc.perform(json(put("/conventions/" + id + "/status"), "{\"status\":\"SUSPENDED\"}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.state").value("SUSPENDED"));
		mvc.perform(json(put("/conventions/" + id + "/status"), "{\"status\":\"ACTIVE\"}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("ACTIVE"));
		mvc.perform(delete("/conventions/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.code").value("MIN"));
		assertFalse(bed.conventions.existsById(id));
		assertEquals(Arrays.asList("CONVENTION_CREATED", "CONVENTION_UPDATED", "CONVENTION_SUSPENDED",
				"CONVENTION_REACTIVATED", "CONVENTION_DELETED"), bed.log.codes());
		for (MockHttpServletRequestBuilder missing : Arrays.asList(get("/conventions/" + id),
				json(put("/conventions/" + id), MIN), json(put("/conventions/" + id + "/status"), "{\"status\":\"ACTIVE\"}"),
				delete("/conventions/" + id))) {
			refusal(mvc.perform(missing), 404, "CONVENTION_NOT_FOUND").andExpect(jsonPath("$.params.id").value(id));
		}
	}

	@Test
	@DisplayName("Decision 2, a store whose promotions are the head office's: every change 409"
			+ " CONVENTION_OWNED_BY_HEAD_OFFICE, the reads 200")
	void ownedByHeadOffice() throws Exception {
		long id = createMin();
		bed.ownedByHeadOffice = true;
		for (MockHttpServletRequestBuilder change : Arrays.asList(json(post("/conventions"), MIN.replace("min", "other")),
				json(put("/conventions/" + id), MIN), json(put("/conventions/" + id + "/status"), "{\"status\":\"SUSPENDED\"}"),
				delete("/conventions/" + id))) {
			refusal(mvc.perform(change), 409, "CONVENTION_OWNED_BY_HEAD_OFFICE");
		}
		mvc.perform(get("/conventions")).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
		mvc.perform(get("/conventions/" + id)).andExpect(status().isOk());
	}

	// ─── Excel (part B5) ─────────────────────────────────────────────

	@Test
	@DisplayName("B5 over HTTP: the template (read right; French, English), the import (multipart, write right), the export"
			+ " (write right: a reader gets 403; the file, its name, its count; exported_at stamped)")
	void excel() throws Exception {
		long id = createMin();
		org.springframework.mock.web.MockHttpServletResponse template = mvc.perform(get("/conventions/cards/template"))
				.andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
						.string("Content-Disposition", "attachment; filename=\"modele-cartes-convention.xlsx\""))
				.andReturn().getResponse();
		assertEquals(com.digithink.zsretail.core.convention.service.ConventionCardExcel.CONTENT_TYPE,
				template.getContentType());
		mvc.perform(get("/conventions/cards/template").param("lang", "en")).andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
						.string("Content-Disposition", "attachment; filename=\"convention-cards-template.xlsx\""));

		byte[] file = ConventionCardExcelTest.xlsx(new Object[] { "Card number", "Holder name" },
				new Object[] { "MIN-A1", "Ali" }, new Object[] { "MIN A2", "Sana" });
		org.springframework.mock.web.MockMultipartFile part = new org.springframework.mock.web.MockMultipartFile("file",
				"cartes.xlsx", com.digithink.zsretail.core.convention.service.ConventionCardExcel.CONTENT_TYPE, file);
		mvc.perform(multipart("/conventions/" + id + "/cards/import").file(part)).andExpect(status().isOk())
				.andExpect(jsonPath("$.lines").value(2)).andExpect(jsonPath("$.accepted").value(1))
				.andExpect(jsonPath("$.refused[0].row").value(3))
				.andExpect(jsonPath("$.refused[0].number").value("MIN A2"))
				.andExpect(jsonPath("$.refused[0].reason").value("NUMBER_INVALID"));
		refusal(mvc.perform(multipart("/conventions/" + id + "/cards/import").file(new org.springframework.mock.web
				.MockMultipartFile("file", "x.csv", "text/csv", "a;b".getBytes()))), 400, "CONVENTION_IMPORT_NOT_XLSX");

		org.springframework.mock.web.MockHttpServletResponse exported = mvc.perform(body(post("/conventions/" + id
				+ "/cards/export"), "{\"onlyNeverExported\":true}")).andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
						.string("X-Cards-Count", "1"))
				.andReturn().getResponse();
		assertEquals(true, exported.getHeader("Content-Disposition").matches("attachment; filename=\"cartes-MIN-\\d{8}-\\d{4}\\.xlsx\""));
		try (org.apache.poi.xssf.usermodel.XSSFWorkbook book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(
				new java.io.ByteArrayInputStream(exported.getContentAsByteArray()))) {
			assertEquals("MIN-A1", book.getSheetAt(0).getRow(1).getCell(0).getStringCellValue());
		}
		assertEquals(true, bed.cards.findByCardNumber("MIN-A1").get().getExportedAt() != null);
		mvc.perform(post("/conventions/" + id + "/cards/export")).andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
						.string("X-Cards-Count", "1")); // no body: the active cards, exported or not

		held.remove(ConventionAPI.WRITE);
		mvc.perform(get("/conventions/cards/template")).andExpect(status().isOk());
		refusal(mvc.perform(multipart("/conventions/" + id + "/cards/import").file(part)), 403, "CONVENTION_FORBIDDEN");
		refusal(mvc.perform(body(post("/conventions/" + id + "/cards/export"), "{}")), 403, "CONVENTION_FORBIDDEN")
				.andExpect(jsonPath("$.params.permission").value(ConventionAPI.WRITE));
		held.clear();
		refusal(mvc.perform(get("/conventions/cards/template")), 403, "CONVENTION_FORBIDDEN");
		held.addAll(Arrays.asList(ConventionAPI.READ, ConventionAPI.WRITE));
		refusal(mvc.perform(body(post("/conventions/999/cards/export"), "{}")), 404, "CONVENTION_NOT_FOUND");
	}

	// ─── The cards (part B4) ─────────────────────────────────────────

	@Test
	@DisplayName("B4 over HTTP: generate, add one, the list, block / unblock in one call, the holder; 200 each, the answers"
			+ " as the Cards tab reads them")
	void cards() throws Exception {
		long id = createMin();
		mvc.perform(json(post("/conventions/" + id + "/cards/generate"), "{\"count\":3}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.generated").value(3)).andExpect(jsonPath("$.skipped").value(0))
				.andExpect(jsonPath("$.first").value("MIN-00001")).andExpect(jsonPath("$.last").value("MIN-00003"));
		mvc.perform(json(post("/conventions/" + id + "/cards"), "{\"number\":\" min-x1 \",\"holderName\":\"Ali\","
				+ "\"holderPhone\":\"98111222\"}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.cardNumber").value("MIN-X1")).andExpect(jsonPath("$.status").value("ACTIVE"))
				.andExpect(jsonPath("$.holderPhone").value("98111222"));
		mvc.perform(get("/conventions/" + id + "/cards").param("q", "00")).andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(3))
				.andExpect(jsonPath("$.content[0].cardNumber").value("MIN-00001"));
		long first = bed.cards.findByCardNumber("MIN-00001").get().getId();
		long second = bed.cards.findByCardNumber("MIN-00002").get().getId();
		mvc.perform(json(put("/conventions/" + id + "/cards/status"), "{\"ids\":[" + first + "," + second
				+ "],\"status\":\"BLOCKED\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(2))
				.andExpect(jsonPath("$.unchanged").value(0));
		mvc.perform(get("/conventions/" + id + "/cards").param("status", "BLOCKED").param("exported", "false"))
				.andExpect(jsonPath("$.totalElements").value(2));
		mvc.perform(json(put("/conventions/" + id + "/cards/" + first + "/holder"), "{\"holderEmployeeNo\":\"M-12\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.holderEmployeeNo").value("M-12"));
		mvc.perform(get("/conventions/" + id)).andExpect(jsonPath("$.cardsActive").value(2))
				.andExpect(jsonPath("$.cardsBlocked").value(2)).andExpect(jsonPath("$.cardSettingsFixed").value(true));
	}

	@Test
	@DisplayName("B4: the cards' reads need the read right, the changes the write right (403); 404 for a convention or a"
			+ " card not there; 409 on a store whose promotions are the head office's (the list stays)")
	void cardsRightsAndRefusals() throws Exception {
		long id = createMin();
		bed.card(id, "MIN-00001", ConventionCardStatus.ACTIVE);
		long card = bed.cards.findByCardNumber("MIN-00001").get().getId();
		java.util.List<MockHttpServletRequestBuilder> changes = Arrays.asList(
				json(post("/conventions/" + id + "/cards/generate"), "{\"count\":1}"),
				json(post("/conventions/" + id + "/cards"), "{\"number\":\"MIN-X\"}"),
				json(put("/conventions/" + id + "/cards/status"), "{\"ids\":[" + card + "],\"status\":\"BLOCKED\"}"),
				json(put("/conventions/" + id + "/cards/" + card + "/holder"), "{\"holderName\":\"X\"}"));
		held.remove(ConventionAPI.WRITE);
		mvc.perform(get("/conventions/" + id + "/cards")).andExpect(status().isOk());
		for (MockHttpServletRequestBuilder change : changes) {
			refusal(mvc.perform(change), 403, "CONVENTION_FORBIDDEN");
		}
		held.clear();
		refusal(mvc.perform(get("/conventions/" + id + "/cards")), 403, "CONVENTION_FORBIDDEN");
		held.addAll(Arrays.asList(ConventionAPI.READ, ConventionAPI.WRITE));

		bed.ownedByHeadOffice = true;
		for (MockHttpServletRequestBuilder change : changes) {
			refusal(mvc.perform(change), 409, "CONVENTION_OWNED_BY_HEAD_OFFICE");
		}
		mvc.perform(get("/conventions/" + id + "/cards")).andExpect(status().isOk());
		bed.ownedByHeadOffice = false;

		refusal(mvc.perform(get("/conventions/999/cards")), 404, "CONVENTION_NOT_FOUND");
		refusal(mvc.perform(json(post("/conventions/999/cards/generate"), "{\"count\":1}")), 404, "CONVENTION_NOT_FOUND");
		refusal(mvc.perform(json(put("/conventions/" + id + "/cards/12345/holder"), "{}")), 404, "CONVENTION_CARD_NOT_FOUND")
				.andExpect(jsonPath("$.params.ids[0]").value(12345));
		refusal(mvc.perform(json(post("/conventions/" + id + "/cards/generate"), "{\"count\":5001}")), 400,
				"CONVENTION_GENERATE_COUNT").andExpect(jsonPath("$.params.max").value(5000));
		refusal(mvc.perform(get("/conventions/" + id + "/cards").param("status", "LOST")), 400,
				"CONVENTION_CARD_STATUS_UNKNOWN");
		assertEquals(1, bed.cards.count());
	}

	@Test
	@DisplayName("Step 5, B1, the Relevé: the read right (403 without); no source 404; the period, the card required and"
			+ " the card of this convention (400, 404); the source called with the convention, the period, the card")
	void statement() throws Exception {
		long id = createMin();
		mvc.perform(json(post("/conventions/" + id + "/cards"), "{\"number\":\"MIN-77\"}")).andExpect(status().isOk());
		mvc.perform(json(post("/conventions"), "{\"code\":\"OTHER\",\"name\":\"Other\",\"organisation\":\"O\","
				+ "\"startDate\":\"2026-11-01\"}")).andExpect(status().isOk());
		long other = bed.conventions.findByCode("OTHER").get().getId();
		mvc.perform(json(post("/conventions/" + other + "/cards"), "{\"number\":\"OTHER-1\"}")).andExpect(status().isOk());
		ReflectionTestUtils.setField(api, "conventionRepository", bed.conventions);
		ReflectionTestUtils.setField(api, "cardRepository", bed.cards);
		// No source (a head office until part B3): 404
		refusal(mvc.perform(get("/conventions/" + id + "/statement")), 404, ConventionAPI.STATEMENT_UNAVAILABLE);
		java.util.List<String> calls = new java.util.ArrayList<>();
		ReflectionTestUtils.setField(api, "statements",
				new com.digithink.zsretail.core.convention.service.ConventionStatementSource() {
					@Override
					public java.util.Map<String, Object> statement(
							com.digithink.zsretail.core.convention.model.Convention convention,
							com.digithink.zsretail.core.convention.service.ConventionStatementPeriod period,
							com.digithink.zsretail.core.convention.service.ConventionStatementQuery query) {
						calls.add(convention.getCode() + " " + period.getFrom() + " " + period.getTo() + " "
								+ query.getSearch() + " " + query.getPage() + " " + query.getSize() + " " + query.getView()
								+ " " + query.getStoreId());
						return java.util.Collections.singletonMap("from", period.getFrom().toString());
					}

					@Override
					public java.util.Map<String, Object> tickets(
							com.digithink.zsretail.core.convention.model.Convention convention,
							com.digithink.zsretail.core.convention.model.ConventionCard card, Long storeId,
							com.digithink.zsretail.core.convention.service.ConventionStatementPeriod period, int page,
							int size) {
						calls.add(convention.getCode() + " " + (card == null ? null : card.getCardNumber()) + " "
								+ storeId + " " + period.getFrom() + " " + page + " " + size);
						return java.util.Collections.singletonMap("cardNumber",
								card == null ? "none" : card.getCardNumber());
					}

					@Override
					public void export(com.digithink.zsretail.core.convention.model.Convention convention,
							com.digithink.zsretail.core.convention.service.ConventionStatementPeriod period,
							com.digithink.zsretail.core.convention.service.ConventionStatementQuery query, int limit,
							ExportSink sink) {
						calls.add("export");
					}
				});
		mvc.perform(get("/conventions/" + id + "/statement").param("from", "2026-11-01").param("to", "2026-11-30")
				.param("q", "amal").param("page", "1").param("size", "50")).andExpect(status().isOk())
				.andExpect(jsonPath("$.from").value("2026-11-01"));
		mvc.perform(get("/conventions/" + id + "/statement/tickets").param("card", " min-77 ").param("from", "2026-11-01"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.cardNumber").value("MIN-77"));
		// B3: the view and the store go to the source; the tickets of a store need no card; page and size (at most 200)
		mvc.perform(get("/conventions/" + id + "/statement").param("view", "Store").param("store", "7"))
				.andExpect(status().isOk());
		mvc.perform(get("/conventions/" + id + "/statement/tickets").param("store", "7").param("page", "2")
				.param("size", "500")).andExpect(status().isOk()).andExpect(jsonPath("$.cardNumber").value("none"));
		mvc.perform(get("/conventions/" + id + "/statement/tickets").param("card", "MIN-77").param("store", "7"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.cardNumber").value("MIN-77"));
		assertEquals(Arrays.asList("MIN 2026-11-01 2026-11-30 amal 1 50 CARD null", "MIN MIN-77 null 2026-11-01 0 50",
				"MIN " + java.time.YearMonth.now().atDay(1) + " " + java.time.YearMonth.now().atEndOfMonth()
						+ " null 0 20 STORE 7",
				"MIN null 7 " + java.time.YearMonth.now().atDay(1) + " 2 200",
				"MIN MIN-77 7 " + java.time.YearMonth.now().atDay(1) + " 0 50"), calls);
		refusal(mvc.perform(get("/conventions/" + id + "/statement").param("view", "month")), 400,
				"CONVENTION_STATEMENT_VIEW_INVALID").andExpect(jsonPath("$.params.view").value("month"));
		refusal(mvc.perform(get("/conventions/" + id + "/statement").param("from", "2026-01-01").param("to", "2027-01-02")),
				400, "CONVENTION_STATEMENT_PERIOD_INVALID").andExpect(jsonPath("$.params.reason").value("TOO_LONG"));
		refusal(mvc.perform(get("/conventions/" + id + "/statement/tickets")), 400,
				ConventionAPI.STATEMENT_CARD_REQUIRED);
		refusal(mvc.perform(get("/conventions/" + id + "/statement/tickets").param("card", "OTHER-1")), 404,
				"CONVENTION_CARD_NOT_FOUND");
		refusal(mvc.perform(get("/conventions/999999/statement")), 404, "CONVENTION_NOT_FOUND");
		held.remove(ConventionAPI.READ);
		refusal(mvc.perform(get("/conventions/" + id + "/statement")), 403, "CONVENTION_FORBIDDEN");
		refusal(mvc.perform(get("/conventions/" + id + "/statement/tickets").param("card", "MIN-77")), 403,
				"CONVENTION_FORBIDDEN");
		assertEquals(5, calls.size(), "no call refused reached the source");
	}

	@Test
	@DisplayName("Step 5, B4, the Relevé's file: the read right (403); the statement's refusals in JSON before any byte;"
			+ " the file of the source's rows (its name, the totals, a card number with leading zeros kept as text, the"
			+ " dates as dates); an unknown lang in French, Arabic right to left; a failure before any byte: 500")
	void statementExport() throws Exception {
		long id = createMin();
		ReflectionTestUtils.setField(api, "conventionRepository", bed.conventions);
		java.util.List<String> calls = new java.util.ArrayList<>();
		boolean[] fail = { false };
		ReflectionTestUtils.setField(api, "statements", new ConventionStatementSource() {
			@Override
			public java.util.Map<String, Object> statement(Convention convention, ConventionStatementPeriod period,
					ConventionStatementQuery query) {
				throw new UnsupportedOperationException();
			}

			@Override
			public java.util.Map<String, Object> tickets(Convention convention,
					com.digithink.zsretail.core.convention.model.ConventionCard card, Long storeId,
					ConventionStatementPeriod period, int page, int size) {
				throw new UnsupportedOperationException();
			}

			@Override
			public void export(Convention convention, ConventionStatementPeriod period, ConventionStatementQuery query,
					int limit, ExportSink sink) {
				calls.add(query.getView() + " " + query.getStoreId() + " " + query.getSearch() + " " + limit);
				if (fail[0]) {
					throw new IllegalStateException("the database went away");
				}
				java.util.Map<String, Object> totals = new java.util.LinkedHashMap<>();
				totals.put("cards", 1);
				totals.put("tickets", 1L);
				totals.put("publicAmount", new BigDecimal("100.400"));
				totals.put("paidAmount", new BigDecimal("90.360"));
				totals.put("discountAmount", new BigDecimal("10.040"));
				sink.begin(false, null, totals, 1, 1);
				ConventionStatementRowDTO row = new ConventionStatementRowDTO();
				row.setCardNumber("00042");
				row.setHolderName("Amina Ben Salah");
				row.setTickets(1);
				row.setPublicAmount(new BigDecimal("100.400"));
				row.setPaidAmount(new BigDecimal("90.360"));
				row.setDiscountAmount(new BigDecimal("10.040"));
				sink.row(row);
				ConventionStatementTicketDTO ticket = new ConventionStatementTicketDTO();
				ticket.setCardNumber("00042");
				ticket.setSalesNumber("0001-T");
				ticket.setCompletedDate(java.time.LocalDateTime.of(2026, 11, 3, 10, 15));
				ticket.setUse(true);
				ticket.setPublicAmount(new BigDecimal("100.400"));
				ticket.setPaidAmount(new BigDecimal("90.360"));
				ticket.setDiscountAmount(new BigDecimal("10.040"));
				ticket.setNetPublicAmount(new BigDecimal("100.400"));
				ticket.setNetPaidAmount(new BigDecimal("90.360"));
				ticket.setNetDiscountAmount(new BigDecimal("10.040"));
				sink.ticket(ticket);
			}
		});
		org.springframework.test.web.servlet.MvcResult done = mvc.perform(get("/conventions/" + id + "/statement/export")
				.param("from", "2026-11-01").param("to", "2026-11-30").param("q", " amina ").param("lang", "xx"))
				.andExpect(status().isOk()).andReturn();
		assertEquals("attachment; filename=\"releve-convention-MIN-2026-11-01-2026-11-30.xlsx\"",
				done.getResponse().getHeader("Content-Disposition"));
		try (XSSFWorkbook file = new XSSFWorkbook(new ByteArrayInputStream(done.getResponse().getContentAsByteArray()))) {
			Sheet sheet = file.getSheetAt(0);
			assertEquals("Relevé", sheet.getSheetName());
			assertFalse(sheet.isRightToLeft());
			Row card = rowStarting(sheet, "00042");
			assertEquals(CellType.STRING, card.getCell(0).getCellType());
			assertEquals(100.4, card.getCell(3).getNumericCellValue(), 0.0);
			Row total = rowStarting(sheet, "Total");
			assertEquals(1.0, total.getCell(2).getNumericCellValue(), 0.0);
			assertEquals(100.4, total.getCell(3).getNumericCellValue(), 0.0);
			assertEquals(10.04, total.getCell(4).getNumericCellValue(), 0.0);
			assertEquals(90.36, total.getCell(5).getNumericCellValue(), 0.0);
			Sheet tickets = file.getSheet("Tickets");
			Row ticket = rowStarting(tickets, "00042");
			assertEquals(java.time.LocalDateTime.of(2026, 11, 3, 10, 15), ticket.getCell(2).getLocalDateTimeCellValue());
			assertEquals(CellType.STRING, ticket.getCell(3).getCellType());
		}
		mvc.perform(get("/conventions/" + id + "/statement/export").param("lang", "ar-TN")).andExpect(status().isOk())
				.andDo(r -> {
					try (XSSFWorkbook file = new XSSFWorkbook(
							new ByteArrayInputStream(r.getResponse().getContentAsByteArray()))) {
						assertEquals("الكشف", file.getSheetAt(0).getSheetName());
						assertTrue(file.getSheetAt(0).isRightToLeft());
						assertTrue(file.getSheetAt(1).isRightToLeft());
					}
				});
		mvc.perform(get("/conventions/" + id + "/statement/export").param("view", "store").param("store", "7"))
				.andExpect(status().isOk());
		assertEquals(Arrays.asList("CARD null amina 20000", "CARD null null 20000", "STORE 7 null 20000"), calls);
		refusal(mvc.perform(get("/conventions/" + id + "/statement/export").param("view", "month")), 400,
				"CONVENTION_STATEMENT_VIEW_INVALID");
		refusal(mvc.perform(get("/conventions/" + id + "/statement/export").param("from", "2026-01-01")
				.param("to", "2027-01-02")), 400, "CONVENTION_STATEMENT_PERIOD_INVALID");
		refusal(mvc.perform(get("/conventions/999999/statement/export")), 404, "CONVENTION_NOT_FOUND");
		fail[0] = true;
		mvc.perform(get("/conventions/" + id + "/statement/export")).andExpect(status().isInternalServerError())
				.andExpect(jsonPath("$.error").value("the database went away"));
		held.remove(ConventionAPI.READ);
		refusal(mvc.perform(get("/conventions/" + id + "/statement/export")), 403, "CONVENTION_FORBIDDEN");
		assertEquals(4, calls.size(), "no refused call reached the source");
	}

	/** The first row whose first cell is this text. */
	private static Row rowStarting(Sheet sheet, String text) {
		for (Row row : sheet) {
			if (row.getCell(0) != null && row.getCell(0).getCellType() == CellType.STRING
					&& text.equals(row.getCell(0).getStringCellValue())) {
				return row;
			}
		}
		throw new AssertionError("no row " + text + " in " + sheet.getSheetName());
	}

	@Test
	@DisplayName("The module's beans (the API, the two services, the events) only with convention.enabled=true: off, blank"
			+ " or a wrong value, none (the address answers 404)")
	void onlyWithTheSwitch() {
		ApplicationContextRunner runner = new ApplicationContextRunner()
				.withUserConfiguration(ConventionAPI.class, ConventionService.class, ConventionCards.class,
						com.digithink.zsretail.core.convention.service.ConventionCardImport.class,
						ConventionEvents.class)
				.withInitializer(context -> { // as they are: Spring injects nothing into them
					context.getBeanFactory().registerSingleton("conventionRepository", bed.conventions);
					context.getBeanFactory().registerSingleton("conventionCardRepository", bed.cards);
					context.getBeanFactory().registerSingleton("eventLog", bed.log.eventLog());
					context.getBeanFactory().registerSingleton("applicationModeService",
							mock(com.digithink.zsretail.core.config.ApplicationModeService.class));
					context.getBeanFactory().registerSingleton("jdbcTemplate",
							mock(org.springframework.jdbc.core.JdbcTemplate.class));
					context.getBeanFactory().registerSingleton("currentUserProvider", current);
				});
		runner.withPropertyValues("convention.enabled=true").run(context -> {
			assertEquals(1, context.getBeansOfType(ConventionAPI.class).size());
			assertEquals(1, context.getBeansOfType(ConventionService.class).size());
			assertEquals(1, context.getBeansOfType(ConventionCards.class).size());
			assertEquals(1, context.getBeansOfType(com.digithink.zsretail.core.convention.service.ConventionCardImport.class)
					.size());
			assertEquals(1, context.getBeansOfType(ConventionEvents.class).size());
		});
		for (String off : new String[] { "convention.enabled=false", "convention.enabled=", "convention.enabled=yes" }) {
			runner.withPropertyValues(off).run(context -> {
				assertEquals(0, context.getBeansOfType(ConventionAPI.class).size(), off);
				assertEquals(0, context.getBeansOfType(ConventionService.class).size(), off);
				assertEquals(0, context.getBeansOfType(ConventionCards.class).size(), off);
				assertEquals(0, context.getBeansOfType(
						com.digithink.zsretail.core.convention.service.ConventionCardImport.class).size(), off);
				assertEquals(0, context.getBeansOfType(ConventionEvents.class).size(), off);
			});
		}
		runner.run(context -> assertEquals(0, context.getBeansOfType(ConventionAPI.class).size(), "no line"));
	}
}
