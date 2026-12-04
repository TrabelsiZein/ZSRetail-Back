package com.digithink.zsretail.store.controller;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionNumbers;
import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.store.dto.ConventionPriceInfoDTO;
import com.digithink.zsretail.store.dto.ConventionRefusalDTO;
import com.digithink.zsretail.store.holink.service.ConventionNetworkCounts;
import com.digithink.zsretail.store.service.ConventionResolver;
import com.digithink.zsretail.store.service.ConventionUsage;
import com.digithink.zsretail.store.service.ConventionResolver.Resolution;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 3, part C1: the till's card window asks whether a card gives its convention today. A store
 * only, with convention.enabled=true (Installation.CONVENTION; off: no bean, 404), any logged-in user (no right: the
 * cashier who sells). The card is read as the price calls and the sale check read it (ConventionResolver.resolveCard,
 * one query on the card's number), so the window never accepts a card the save would refuse that day. Nothing is
 * written, no event (the card set on the ticket is the till's event, part C6).
 * <ul>
 * <li>GET /conventions/till-card?number= : 200 {accepted: true, cardId, cardNumber (trimmed, upper-cased),
 * maskedNumber (ConventionNumbers.masked), conventionId, conventionCode, conventionName, acceptedPaymentMethodCodes
 * (3.6.0, ZEN: the methods the ticket may be paid with, sorted; empty: every method)};</li>
 * <li>a card refused is an answer, not an error: 200 {accepted: false, code, error (its sentence), params
 * {cardNumber, conventionCode, conventionName, startDate or endDate}}, the codes of the price answers'
 * conventionRefusal: CARD_UNKNOWN, CARD_BLOCKED, CONVENTION_SUSPENDED, CONVENTION_NOT_STARTED (startDate),
 * CONVENTION_EXPIRED (endDate); the front's sentence by its code (part C2);</li>
 * <li>no number: 400 {error, code: CONVENTION_CARD_NUMBER_REQUIRED}.</li>
 * </ul>
 * 3.6.0, step 6, part N2: at a store whose promotions are the head office's, a card of a convention with a limit asks
 * the head office for its use in the other stores (ConventionNetworkCounts, the only caller), the limit counting the
 * whole network; the kept answer's stricter status (card BLOCKED, convention SUSPENDED) refuses the card even when the
 * store's copy says active, never writing that copy.
 * Mapped beside ConventionAPI's /conventions/{id}: the literal path wins (Spring's most specific match).
 */
@RestController
@RequestMapping("conventions")
@ConditionalOnInstallation(Installation.CONVENTION)
@Log4j2
public class ConventionTillAPI {

	public static final String NUMBER_REQUIRED = "CONVENTION_CARD_NUMBER_REQUIRED";

	private final ConventionResolver resolver;

	/** 3.6.0, limits L2: the card's counts, only for a convention with a configured limit (absent in tests by hand). */
	@Autowired(required = false)
	private ConventionUsage usage;

	/** 3.6.0, N2: the network's counts, at a store whose promotions are the head office's only (absent elsewhere). */
	@Autowired(required = false)
	private ConventionNetworkCounts network;

	/** 3.6.0 (ZEN): the convention's accepted payment methods (absent in tests by hand: none said). */
	@Autowired(required = false)
	private ConventionRepository conventions;

	@Autowired
	public ConventionTillAPI(ConventionResolver resolver) {
		this.resolver = resolver;
	}

	@GetMapping("/till-card")
	public ResponseEntity<?> tillCard(@RequestParam(required = false) String number) {
		if (ConventionNumbers.normalise(number) == null) {
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("error", "A card needs its number.");
			body.put("code", NUMBER_REQUIRED);
			body.put("params", new LinkedHashMap<>());
			return ResponseEntity.badRequest().body(body);
		}
		Resolution resolution = resolver.resolveCard(number);
		ConventionRefusalDTO stricter = null;
		if (resolution.convention != null) {
			LocalDateTime now = LocalDateTime.now();
			// N2: the other stores' figures asked (or reused) for a convention with a limit, at a store whose promotions
			// are the head office's; the kept answer's stricter status wins over the store's copy (never written here)
			if (resolution.limits != null && usage != null && network != null) {
				stricter = stricter(resolution, network.ask(resolution.cardId, resolution.convention.getCode(),
						resolution.convention.getCardNumber(), resolution.limits, now));
			}
			if (stricter == null) {
				Map<String, Object> body = accepted(resolution.convention, resolution.cardId);
				// 3.6.0 (ZEN): the methods the ticket may be paid with (empty: every method); the till greys the others
				body.put("acceptedPaymentMethodCodes", conventions == null ? java.util.Collections.emptyList()
						: ConventionPaymentMethods.sorted(conventions.findAcceptedPaymentMethodCodes(resolution.convention.getId())));
				// limits L2: where the card stands against its convention's configured limits (none configured: no
				// field, no query); a limit reached is said here, the card still accepted (its tickets are priced public)
				if (resolution.limits != null && usage != null) {
					body.put("limit", usage.limitOf(resolution.cardId, resolution.limits, now));
				}
				return ResponseEntity.ok(body);
			}
		}
		ConventionRefusalDTO refusal = stricter != null ? stricter : resolution.refusal != null ? resolution.refusal
				: new ConventionRefusalDTO(ConventionResolver.CARD_UNKNOWN, ConventionNumbers.normalise(number), null,
						null, null, null);
		log.info("ConventionTillAPI: card {} refused at the till: {}", ConventionNumbers.masked(refusal.getCardNumber()),
				refusal.getCode()); // C6: never the whole number, the application's log included
		return ResponseEntity.ok(refused(refusal));
	}

	/**
	 * N2, "the stricter status wins": the card accepted by the store's copy, refused when the kept answer of the head
	 * office says its card is blocked (CARD_BLOCKED) or its convention suspended (CONVENTION_SUSPENDED); null otherwise.
	 */
	static ConventionRefusalDTO stricter(Resolution resolution, ConventionNetworkCounts.Kept kept) {
		String code = kept == null ? null : kept.stricterRefusal();
		if (code == null) {
			return null;
		}
		ConventionPriceInfoDTO c = resolution.convention;
		return new ConventionRefusalDTO(code, c.getCardNumber(), c.getCode(), c.getName(), null, null);
	}

	static Map<String, Object> accepted(ConventionPriceInfoDTO convention, Long cardId) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("accepted", true);
		body.put("cardId", cardId);
		body.put("cardNumber", convention.getCardNumber());
		body.put("maskedNumber", ConventionNumbers.masked(convention.getCardNumber()));
		body.put("conventionId", convention.getId());
		body.put("conventionCode", convention.getCode());
		body.put("conventionName", convention.getName());
		return body;
	}

	static Map<String, Object> refused(ConventionRefusalDTO refusal) {
		Map<String, Object> params = new LinkedHashMap<>();
		put(params, "cardNumber", ConventionNumbers.masked(refusal.getCardNumber())); // C6b: never the whole number
		put(params, "conventionCode", refusal.getConventionCode());
		put(params, "conventionName", refusal.getConventionName());
		put(params, "startDate", refusal.getStartDate() == null ? null : refusal.getStartDate().toString());
		put(params, "endDate", refusal.getEndDate() == null ? null : refusal.getEndDate().toString());
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("accepted", false);
		body.put("code", refusal.getCode());
		body.put("error", sentence(refusal));
		body.put("params", params);
		return body;
	}

	/**
	 * The refusal in words (English, as the server's other sentences; the till shows its own by the code). C6b: the card
	 * partly hidden.
	 */
	static String sentence(ConventionRefusalDTO r) {
		String card = ConventionNumbers.masked(r.getCardNumber());
		switch (r.getCode()) {
			case ConventionResolver.CARD_BLOCKED:
				return "The card " + card + " of the convention " + r.getConventionCode() + " is blocked.";
			case ConventionResolver.CONVENTION_SUSPENDED:
				return "The convention " + r.getConventionCode() + " of the card " + card + " is suspended.";
			case ConventionResolver.CONVENTION_NOT_STARTED:
				return "The convention " + r.getConventionCode() + " of the card " + card + " starts on "
						+ r.getStartDate() + ".";
			case ConventionResolver.CONVENTION_EXPIRED:
				return "The convention " + r.getConventionCode() + " of the card " + card + " ended on " + r.getEndDate()
						+ ".";
			default:
				return "No convention card " + card + ".";
		}
	}

	private static void put(Map<String, Object> into, String key, Object value) {
		if (value != null) {
			into.put(key, value);
		}
	}
}
