package com.digithink.zsretail.core.convention.controller;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import javax.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.ConventionNumbers;
import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.convention.service.ConventionCardExcel;
import com.digithink.zsretail.core.convention.service.ConventionStatementExcel;
import com.digithink.zsretail.core.convention.service.ConventionStatementPeriod;
import com.digithink.zsretail.core.convention.service.ConventionStatementQuery;
import com.digithink.zsretail.core.convention.service.ConventionStatementSource;
import com.digithink.zsretail.core.convention.service.ConventionCardImport;
import com.digithink.zsretail.core.convention.service.ConventionCards;
import com.digithink.zsretail.core.convention.service.ConventionCards.CardForm;
import com.digithink.zsretail.core.convention.service.ConventionService;
import com.digithink.zsretail.core.convention.service.ConventionService.Form;
import com.digithink.zsretail.core.convention.service.ConventionPaymentMethodSource;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.service.PaymentMethodOldCodes;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.utils.ExportLabels;
import com.digithink.zsretail.core.utils.ExportLabels.Lang;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 1: the Conventions pages' calls, a store and a head office alike, only with
 * convention.enabled=true (Installation.CONVENTION; off: no bean, 404). Hand-written, not _BaseController: its free PUT
 * and its DELETE would skip the rules and the events; every change goes through {@link ConventionService} (part B3) or
 * {@link ConventionCards} (part B4).
 * <ul>
 * <li>GET /conventions?state=ACTIVE|SUSPENDED|EXPIRED|UPCOMING|all&amp;q=&amp;page=&amp;size=, GET /conventions/{id},
 * GET /conventions/{id}/cards?status=ACTIVE|BLOCKED|all&amp;q=&amp;exported=&amp;page=&amp;size=:
 * read:admin-conventions;</li>
 * <li>POST /conventions, PUT /conventions/{id} (the whole form), PUT /conventions/{id}/status {status}, DELETE
 * /conventions/{id} (only without a card); POST /conventions/{id}/cards/generate {count}, POST /conventions/{id}/cards
 * {number, holderName, holderPhone, holderEmployeeNo}, PUT /conventions/{id}/cards/status {ids, status}, PUT
 * /conventions/{id}/cards/{cardId}/holder {holderName, holderPhone, holderEmployeeNo}: write:admin-conventions;</li>
 * <li>part B5: GET /conventions/cards/template?lang=fr|en (read), POST /conventions/{id}/cards/import (multipart
 * "file", write), POST /conventions/{id}/cards/export {status, onlyNeverExported} (write: it stamps exported_at and
 * gives the file that becomes cards).</li>
 * <li>step 5, part B1: GET /conventions/{id}/statement?from=&amp;to=&amp;q=&amp;page=&amp;size= and GET
 * /conventions/{id}/statement/tickets?card=&amp;from=&amp;to= (read): the Relevé, read from the tickets
 * ({@link ConventionStatementSource}); 400 CONVENTION_STATEMENT_PERIOD_INVALID, CONVENTION_STATEMENT_CARD_REQUIRED; 404
 * CONVENTION_CARD_NOT_FOUND, CONVENTION_STATEMENT_UNAVAILABLE (no source).</li>
 * <li>step 5, part B3: the statement also takes view=card|store (400 CONVENTION_STATEMENT_VIEW_INVALID) and
 * store=&lt;id&gt;, the tickets store=&lt;id&gt; (a store's tickets, no card needed), page and size; a store refuses the
 * view by store and a store filter (400 CONVENTION_STATEMENT_HEAD_OFFICE_ONLY).</li>
 * <li>step 5, part B4: GET /conventions/{id}/statement/export?from=&amp;to=&amp;view=&amp;store=&amp;q=&amp;lang= (read): the
 * Relevé's Excel file (ConventionStatementExcel), written to the response as it is made.</li>
 * </ul>
 * Without the right: 403 CONVENTION_FORBIDDEN. A change refused: 400 {error, code, params} (the front's
 * serverErrors.&lt;code&gt;), 404 CONVENTION_NOT_FOUND / CONVENTION_CARD_NOT_FOUND, 409 CONVENTION_OWNED_BY_HEAD_OFFICE on
 * a store whose promotions are the head office's (decision 2), 409 CONVENTION_CARDS_BUSY (a number taken during a
 * generation: try again). docs/modules/conventions.md.
 */
@RestController
@RequestMapping("conventions")
@ConditionalOnInstallation(Installation.CONVENTION)
@Log4j2
public class ConventionAPI {

	/** Decision 11: the same keys on a store and a head office (no admin-headoffice- twin). */
	public static final String READ = "read:admin-conventions";
	public static final String WRITE = "write:admin-conventions";

	@Autowired
	private ConventionService service;

	@Autowired
	private ConventionCards cards;

	@Autowired
	private ConventionCardImport cardImport;

	@Autowired
	private CurrentUserProvider currentUserProvider;

	/** Step 5: the Relevé's tickets (a store's own; a head office's copies with part B3); none: 404. */
	@Autowired(required = false)
	private ConventionStatementSource statements;

	@Autowired
	private ConventionRepository conventionRepository;

	@Autowired
	private ConventionCardRepository cardRepository;

	/** 3.6.0 (ZEN): the installation's payment methods, the accepted methods' choices (absent in a context without them). */
	@Autowired(required = false)
	private PaymentMethodRepository paymentMethodRepository;

	/** 3.6.0 (ZEN): at a head office, the codes of the stores' ticket copies (none at a store). */
	@Autowired(required = false)
	private ConventionPaymentMethodSource storesPaymentMethods;

	public static final String STATEMENT_UNAVAILABLE = "CONVENTION_STATEMENT_UNAVAILABLE";
	public static final String STATEMENT_CARD_REQUIRED = "CONVENTION_STATEMENT_CARD_REQUIRED";

	// ─── The conventions (part B3) ───────────────────────────────────

	@GetMapping
	public ResponseEntity<?> list(@RequestParam(required = false) String state,
			@RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return answer(READ, () -> service.list(state, q, page, size));
	}

	@GetMapping("/{id}")
	public ResponseEntity<?> get(@PathVariable long id) {
		return answer(READ, () -> service.get(id));
	}

	@PostMapping
	public ResponseEntity<?> create(@RequestBody Form form) {
		return answer(WRITE, () -> service.create(form, user()));
	}

	@PutMapping("/{id}")
	public ResponseEntity<?> update(@PathVariable long id, @RequestBody Form form) {
		return answer(WRITE, () -> service.update(id, form, user()));
	}

	/** {status: SUSPENDED | ACTIVE}. */
	public static final class StatusForm {
		public String status;
	}

	@PutMapping("/{id}/status")
	public ResponseEntity<?> status(@PathVariable long id, @RequestBody StatusForm form) {
		return answer(WRITE, () -> service.setStatus(id, form == null ? null : form.status, user()));
	}

	@DeleteMapping("/{id}")
	public ResponseEntity<?> delete(@PathVariable long id) {
		return answer(WRITE, () -> service.delete(id));
	}

	// ─── The accepted payment methods' choices (3.6.0, ZEN) ──────────

	/**
	 * The convention form's payment methods (read right): [{code, name, source}], the installation's active methods first
	 * (source METHOD, in the till's order), then, at a head office, the codes of the stores' ticket copies it does not
	 * have as a row (source STORES, their latest name, by code). A code saved on a convention and in neither list is not
	 * here: the form shows it as typed. 3.14.0: a code a method of the head office had before is this method, so it is not a
	 * choice; while an active store manages its own payment methods it is one, as OLD_CODE with the method's name: that
	 * store still has the old code, and a convention accepts the method there by this code only.
	 */
	@GetMapping("/payment-method-choices")
	public ResponseEntity<?> paymentMethodChoices() {
		return answer(READ, () -> paymentMethodChoices(
				paymentMethodRepository == null ? Collections.<PaymentMethod>emptyList() : paymentMethodRepository.findAll(),
				storesPaymentMethods == null ? Collections.emptyMap() : storesPaymentMethods.codesUsedInStores(),
				storesPaymentMethods != null && storesPaymentMethods.storesWithOwnMethods()));
	}

	public static List<Map<String, Object>> paymentMethodChoices(List<PaymentMethod> own, Map<String, String> fromStores,
			boolean oldCodesShown) {
		List<Map<String, Object>> choices = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		List<PaymentMethod> active = new ArrayList<>();
		for (PaymentMethod method : own) {
			if (method != null && !Boolean.FALSE.equals(method.getActive()) && ConventionPaymentMethods.key(method.getCode()) != null) {
				active.add(method);
			}
		}
		active.sort(Comparator.comparing((PaymentMethod m) -> m.getDisplayOrder() == null ? 999 : m.getDisplayOrder())
				.thenComparing(m -> m.getName() == null ? "" : m.getName(), String.CASE_INSENSITIVE_ORDER));
		for (PaymentMethod method : active) {
			if (seen.add(ConventionPaymentMethods.key(method.getCode()))) {
				choices.add(choice(method.getCode().trim(), method.getName(), "METHOD"));
			}
		}
		for (PaymentMethod method : own) {
			for (String code : method == null ? Collections.<String>emptyList() : PaymentMethodOldCodes.of(method)) {
				if (seen.add(ConventionPaymentMethods.key(code)) && oldCodesShown) {
					choices.add(choice(code.trim(), method.getName(), "OLD_CODE"));
				}
			}
		}
		List<String> storeCodes = new ArrayList<>(fromStores.keySet());
		storeCodes.sort(String.CASE_INSENSITIVE_ORDER);
		for (String code : storeCodes) {
			String key = ConventionPaymentMethods.key(code);
			if (key != null && seen.add(key)) {
				choices.add(choice(code.trim(), fromStores.get(code), "STORES"));
			}
		}
		return choices;
	}

	private static Map<String, Object> choice(String code, String name, String source) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("code", code);
		m.put("name", name == null || name.trim().isEmpty() ? code : name.trim());
		m.put("source", source);
		return m;
	}

	// ─── The cards (part B4) ─────────────────────────────────────────

	@GetMapping("/{id}/cards")
	public ResponseEntity<?> cards(@PathVariable long id, @RequestParam(required = false) String status,
			@RequestParam(required = false) String q, @RequestParam(required = false) Boolean exported,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
		return answer(READ, () -> cards.list(id, status, q, exported, page, size));
	}

	/** {count}: 1 to 5,000 cards. */
	public static final class GenerateForm {
		public Integer count;
	}

	@PostMapping("/{id}/cards/generate")
	public ResponseEntity<?> generate(@PathVariable long id, @RequestBody GenerateForm form) {
		return answer(WRITE, () -> cards.generate(id, form == null ? null : form.count, user()));
	}

	@PostMapping("/{id}/cards")
	public ResponseEntity<?> addCard(@PathVariable long id, @RequestBody CardForm form) {
		return answer(WRITE, () -> cards.add(id, form, user()));
	}

	@PutMapping("/{id}/cards/status")
	public ResponseEntity<?> cardsStatus(@PathVariable long id, @RequestBody ConventionCards.StatusForm form) {
		return answer(WRITE, () -> cards.setStatus(id, form, user()));
	}

	@PutMapping("/{id}/cards/{cardId}/holder")
	public ResponseEntity<?> holder(@PathVariable long id, @PathVariable long cardId, @RequestBody CardForm form) {
		return answer(WRITE, () -> cards.holder(id, cardId, form, user()));
	}

	// ─── Excel (part B5) ─────────────────────────────────────────────

	/** The empty import file (read right): its header in French, or English with lang=en. */
	@GetMapping("/cards/template")
	public ResponseEntity<?> template(@RequestParam(required = false) String lang) {
		boolean english = "en".equalsIgnoreCase(lang);
		return file(READ, () -> new ConventionCards.ExcelFile(english ? "convention-cards-template.xlsx"
				: "modele-cartes-convention.xlsx", ConventionCardExcel.template(english), 0));
	}

	/** Multipart "file" (.xlsx): {conventionId, lines, accepted, refused: [{row, number, reason, ...}]}. */
	@PostMapping("/{id}/cards/import")
	public ResponseEntity<?> importCards(@PathVariable long id, @RequestParam("file") MultipartFile file) {
		return answer(WRITE, () -> {
			try {
				return cardImport.run(id, file.getBytes(), file.getOriginalFilename(), user());
			} catch (java.io.IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		});
	}

	/** {status: ACTIVE (default) | BLOCKED | all, onlyNeverExported}. */
	public static final class ExportForm {
		public String status;
		public Boolean onlyNeverExported;
	}

	/**
	 * The file for the card printer (write right: it stamps the cards' first export and gives the file that becomes
	 * cards). A POST: it changes the cards.
	 */
	@PostMapping("/{id}/cards/export")
	public ResponseEntity<?> export(@PathVariable long id, @RequestBody(required = false) ExportForm form) {
		ExportForm f = form == null ? new ExportForm() : form;
		return file(WRITE, () -> cards.export(id, f.status, Boolean.TRUE.equals(f.onlyNeverExported), user()));
	}

	// ─── The Relevé (step 5, part B1) ────────────────────────────────

	/**
	 * The convention's statement for a period (from, to: yyyy-MM-dd, both included; the current month by default; at
	 * most 366 days): one row per card that bought in it, with the totals (ConventionStatementSource.statement). Read
	 * right; also on a store whose conventions are the head office's (its own sales). Part B3: view=card|store (by store
	 * at a head office only), store=&lt;id&gt; (the store kept, a head office only).
	 */
	@GetMapping("/{id}/statement")
	public ResponseEntity<?> statement(@PathVariable long id, @RequestParam(required = false) String from,
			@RequestParam(required = false) String to, @RequestParam(required = false) String q,
			@RequestParam(required = false) String view, @RequestParam(required = false) Long store,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
		return answer(READ, () -> {
			Convention convention = convention(id);
			ConventionStatementPeriod period = period(from, to);
			return source().statement(convention, period, ConventionStatementQuery.of(view, store, q, page, size));
		});
	}

	/**
	 * The tickets in the period, each with its returns (read right): one card's (its number), of the store kept if any;
	 * or, at a head office, a store's whole (store without card). Neither: 400 CONVENTION_STATEMENT_CARD_REQUIRED. Paged
	 * at a head office (size 50 by default, at most 200; the totals over every page).
	 */
	@GetMapping("/{id}/statement/tickets")
	public ResponseEntity<?> statementTickets(@PathVariable long id, @RequestParam(required = false) String card,
			@RequestParam(required = false) Long store, @RequestParam(required = false) String from,
			@RequestParam(required = false) String to, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) {
		return answer(READ, () -> {
			Convention convention = convention(id);
			ConventionStatementPeriod period = period(from, to);
			boolean noCard = card == null || card.trim().isEmpty();
			ConventionCard found = store != null && noCard ? null : card(convention, card);
			return source().tickets(convention, found, store, period, Math.max(0, page),
					ConventionStatementQuery.ticketsSize(size));
		});
	}

	/**
	 * Part B4: the Relevé's Excel file for the filters on screen (period, view, store, search; {@code lang} fr, en or ar,
	 * anything else French), read right. The statement's refusals answer in JSON before any byte; then the file is
	 * written to the response as it is made (ConventionStatementExcel). A failure once the first bytes are sent cuts the
	 * download: the log names the convention, the filters and the user.
	 */
	@GetMapping("/{id}/statement/export")
	public ResponseEntity<?> statementExport(@PathVariable long id, @RequestParam(required = false) String from,
			@RequestParam(required = false) String to, @RequestParam(required = false) String q,
			@RequestParam(required = false) String view, @RequestParam(required = false) Long store,
			@RequestParam(required = false) String lang, HttpServletResponse response) {
		Lang language = ExportLabels.lang(lang);
		ResponseEntity<?> made = answer(READ, () -> {
			Convention convention = convention(id);
			ConventionStatementPeriod period = period(from, to);
			ConventionStatementQuery query = ConventionStatementQuery.of(view, store, q, 0, 1);
			ConventionStatementSource source = source();
			ConventionStatementExcel excel = new ConventionStatementExcel(convention, period, query, language,
					LocalDateTime.now());
			try {
				source.export(convention, period, query, excel.getLimit(), excel);
			} catch (RuntimeException refused) {
				closeQuietly(excel);
				throw refused;
			}
			return new StatementFile(ConventionStatementExcel.fileName(convention, period, language), excel);
		});
		if (!(made.getBody() instanceof StatementFile)) {
			return made;
		}
		StatementFile file = (StatementFile) made.getBody();
		try (ConventionStatementExcel excel = file.excel) {
			response.setContentType(ConventionCardExcel.CONTENT_TYPE);
			response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.name + "\"");
			response.setHeader(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.CONTENT_DISPOSITION);
			excel.write(response.getOutputStream());
			response.flushBuffer();
		} catch (IOException | RuntimeException e) {
			log.error("ConventionAPI: the Relevé's file " + file.name + " of the convention " + id + " was cut"
					+ (response.isCommitted() ? " after its first bytes" : " before any byte") + " (filters: from=" + from
					+ " to=" + to + " view=" + view + " store=" + store + " q=" + q + " lang=" + language + "; user "
					+ userForLog() + "): " + e.getMessage(), e);
			if (!response.isCommitted()) {
				response.reset();
				return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
						.body(Collections.singletonMap("error", e.getMessage()));
			}
		}
		return null; // the response is written
	}

	/** A Relevé file ready to be written (its rows in the workbook's temporary file). */
	private static final class StatementFile {
		final String name;
		final ConventionStatementExcel excel;

		StatementFile(String name, ConventionStatementExcel excel) {
			this.name = name;
			this.excel = excel;
		}
	}

	/** The user's login for a log line (never a failure of its own). */
	private String userForLog() {
		try {
			return currentUserProvider.getCurrentUserName();
		} catch (RuntimeException none) {
			return "?";
		}
	}

	private static void closeQuietly(ConventionStatementExcel excel) {
		try {
			excel.close();
		} catch (IOException ignored) {
			// the temporary file only
		}
	}

	private ConventionStatementSource source() {
		if (statements == null) {
			throw new ConventionException(HttpStatus.NOT_FOUND.value(), STATEMENT_UNAVAILABLE,
					"No statement on this installation yet");
		}
		return statements;
	}

	private Convention convention(long id) {
		return conventionRepository.findById(id).orElseThrow(() -> ConventionException.notFound(id));
	}

	private static ConventionStatementPeriod period(String from, String to) {
		return ConventionStatementPeriod.of(from, to, LocalDate.now());
	}

	/** The card of this convention by its number (trimmed, upper-cased); 400 without one, 404 not found or another's. */
	private ConventionCard card(Convention convention, String number) {
		String normalised = ConventionNumbers.normalise(number);
		if (normalised == null || normalised.isEmpty()) {
			throw ConventionException.refused(STATEMENT_CARD_REQUIRED, "card: the card's number is required");
		}
		return cardRepository.findByCardNumber(normalised)
				.filter(c -> c.getConvention() != null && convention.getId().equals(c.getConvention().getId()))
				.orElseThrow(() -> new ConventionException(HttpStatus.NOT_FOUND.value(), "CONVENTION_CARD_NOT_FOUND",
						"No card " + normalised + " in convention " + convention.getCode(), "number", normalised));
	}

	// ─── Rights and answers ──────────────────────────────────────────

	private String user() {
		return currentUserProvider.getCurrentUserName();
	}

	/** A file in the answer (an attachment; its card count in X-Cards-Count), or the JSON refusal. */
	private ResponseEntity<?> file(String permission, Supplier<ConventionCards.ExcelFile> call) {
		ResponseEntity<?> json = answer(permission, call::get);
		if (!(json.getBody() instanceof ConventionCards.ExcelFile)) {
			return json;
		}
		ConventionCards.ExcelFile f = (ConventionCards.ExcelFile) json.getBody();
		return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + f.name + "\"")
				.header("X-Cards-Count", String.valueOf(f.count))
				.header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.CONTENT_DISPOSITION + ", X-Cards-Count")
				.contentType(MediaType.parseMediaType(ConventionCardExcel.CONTENT_TYPE)).body(f.bytes);
	}

	private ResponseEntity<?> answer(String permission, Supplier<Object> call) {
		if (!currentUserProvider.currentUserHasPermission(permission)) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ConventionException(HttpStatus.FORBIDDEN.value(),
					"CONVENTION_FORBIDDEN", "The Conventions page needs the permission " + permission, "permission",
					permission).body());
		}
		try {
			return ResponseEntity.ok(call.get());
		} catch (ConventionException refused) {
			return ResponseEntity.status(refused.getStatus()).body(refused.body());
		} catch (RuntimeException e) {
			log.error("ConventionAPI: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Collections.singletonMap("error", e.getMessage()));
		}
	}
}
