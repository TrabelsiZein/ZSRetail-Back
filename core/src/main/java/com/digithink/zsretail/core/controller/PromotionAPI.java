package com.digithink.zsretail.core.controller;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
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

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.service.PromotionConventionRule;
import com.digithink.zsretail.core.dto.PromotionExampleDTO;
import com.digithink.zsretail.core.dto.PromotionExampleRequestDTO;
import com.digithink.zsretail.core.dto.PromotionListFilter;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.service.PromotionExample;
import com.digithink.zsretail.core.service.PromotionService;

import lombok.extern.log4j.Log4j2;

@RestController
@RequestMapping("promotion")
@Log4j2
public class PromotionAPI extends _CrudController<Promotion, Long, PromotionService> {

	/** Head office plan, task 3.2: a store whose promotions are owned by the head office only consults them. */
	static final String OWNED_BY_HEAD_OFFICE = "Promotions are managed by the head office: on this store they can only "
			+ "be consulted.";

	@Autowired
	private PromotionService promotionService;

	@Autowired
	private ApplicationModeService applicationModeService;

	/**
	 * Get paginated promotions with optional search.
	 * GET /promotion/paginated?page=0&size=20&search=term&active=true|false (no active: all)
	 * &convention=public|members|reserved|<convention id> (3.6.0; none: all; the last two only while convention.enabled)
	 * 3.10.0: a promotion on a group of items comes with their number (groupCount), not the items: GET /promotion/{id}.
	 * 3.11.0, each optional, all together: &from=&to= (yyyy-MM-dd: valid at least one day of the period)
	 * &type=SIMPLE_DISCOUNT|QUANTITY_PROMOTION|CART_DISCOUNT &scope=<target level> &clearance=ALL|CLEARANCE_ONLY|NOT_CLEARANCE
	 * &requiresCode=true|false &storeId= (a head office only) &itemId=<item> or &navItemNo=<ERP item number, every variant>
	 * (the promotions that reach it). A value it cannot read, or a period that ends before it starts: 400.
	 */
	@GetMapping("/paginated")
	public ResponseEntity<?> getAllPaginated(
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size,
			PromotionListFilter filter) {
		try {
			String convention = filter.getConvention();
			log.info("PromotionAPI::getAllPaginated::page={}, size={}, {}", page, size, filter);
			// 3.6.0, conventions step 2, F1: convention=reserved|<id>, only while the module is on (else ignored); 3.10.0,
			// F3: public and members with or without it (the promotions for loyalty members)
			PromotionConventionRule rule = promotionService.getConventionRule();
			filter.setConvention(PromotionService.filterWithoutConventions(convention) || (rule != null && rule.enabled())
					? convention : null);
			Page<Promotion> promotions = promotionService.findAllPaginated(page, size, filter);
			if (rule != null) {
				rule.label(promotions.getContent()); // 3.6.0: "Réservée à" shown
			}
			return ResponseEntity.ok(promotionService.forList(promotions));
		} catch (ConventionException e) {
			log.warn("PromotionAPI::getAllPaginated:refused: {} {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (IllegalArgumentException e) { // 3.11.0: the period
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("PromotionAPI::getAllPaginated:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * GET /promotion/{id}/usage-count
	 * Returns how many sales lines + headers reference this promotion.
	 * Frontend uses this to decide which edit fields to disable.
	 */
	@GetMapping("/{id}/usage-count")
	public ResponseEntity<?> getUsageCount(@PathVariable Long id) {
		try {
			long count = promotionService.getUsageCount(id);
			return ResponseEntity.ok(count);
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("PromotionAPI::getUsageCount:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * 3.11.0: POST /promotion/example — what the offer being typed gives on a few carts (PromotionExample), on a store and on
	 * a head office, also where the promotions are only consulted. It saves nothing and reads no table; the right of the
	 * other reads of this API (a logged user). A draft not finished: 200, no row.
	 */
	@PostMapping("/example")
	public ResponseEntity<PromotionExampleDTO> example(@RequestBody(required = false) PromotionExampleRequestDTO draft) {
		return ResponseEntity.ok(PromotionExample.of(draft));
	}

	/**
	 * POST /promotion
	 * The generic create, guarded (task 3.2): 409 when promotions are owned by the head office. The origin is never taken
	 * from the request: a new promotion is local, a body with the id of an existing one keeps that one's origin.
	 */
	/** 3.4.0, event log step 9: a promotion created, changed (its values before → after) or deleted. */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.core.eventlog.service.AdminEvents adminEvents;

	@Override
	@PostMapping
	public ResponseEntity<?> create(@RequestBody Promotion promotion) {
		try {
			if (applicationModeService.isPromotionsOwnedByHeadOffice()) {
				return conflict(OWNED_BY_HEAD_OFFICE);
			}
			Optional<Promotion> existing = promotion.getId() == null ? Optional.empty()
					: promotionService.findById(promotion.getId());
			promotion.setOrigin(existing.map(Promotion::getOrigin).orElse(null)); // new: local
			java.util.Map<String, String> before = existing.map(this::labelled)
					.map(com.digithink.zsretail.core.eventlog.service.AdminEvents::describe).orElse(null); // 3.4.0
			Promotion saved = labelled(promotionService.save(promotion));
			if (adminEvents != null) adminEvents.promotionSaved(before, saved); // 3.4.0, event log step 9
			return ResponseEntity.status(HttpStatus.CREATED).body(saved);
		} catch (ConventionException e) {
			// 3.6.0, conventions step 2: "Réservée à" refused ({error, code, params}, the front's serverErrors.<code>)
			log.warn("PromotionAPI::create:refused: {} {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (IllegalArgumentException e) {
			// 3.1.0: a target refused by the save rules (PromotionService.normalise), as the head office answers it
			log.warn("PromotionAPI::create:refused: {}", e.getMessage());
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("PromotionAPI::create:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * DELETE /promotion/{id}
	 * Blocked with 409 + friendly message if the promotion has been used in sales.
	 * Task 3.2: 409 when promotions are owned by the head office. Otherwise the store owns every promotion of its table,
	 * whatever its origin (step 3, rule fix).
	 */
	@Override
	@DeleteMapping("/{id}")
	public ResponseEntity<?> deleteById(@PathVariable Long id) {
		try {
			if (applicationModeService.isPromotionsOwnedByHeadOffice()) {
				return conflict(OWNED_BY_HEAD_OFFICE);
			}
			long usageCount = promotionService.getUsageCount(id);
			if (usageCount > 0) {
				return ResponseEntity.status(HttpStatus.CONFLICT)
						.body("This promotion has been used in " + usageCount
								+ " sale(s) and cannot be deleted. Deactivate it instead.");
			}
			Promotion gone = adminEvents != null ? promotionService.findById(id).map(this::labelled).orElse(null) : null; // 3.4.0; 3.6.0 its convention's code
			if (gone != null) com.digithink.zsretail.core.service.PromotionTargetRule.hasTargets(gone); // 3.10.0: read before it is gone
			promotionService.deleteById(id);
			if (gone != null) adminEvents.promotionDeleted(gone); // 3.4.0, event log step 9
			return ResponseEntity.noContent().build();
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("PromotionAPI::deleteById:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * PUT /promotion/{id}
	 * Validates that locked fields are not changed when the promotion has been used in sales.
	 * Returns 409 with list of violated fields if check fails.
	 * Task 3.2: 409 when promotions are owned by the head office (deactivating included). Otherwise every promotion is
	 * edited as before, whatever its origin, which is kept (information for a badge).
	 */
	@Override
	@PutMapping("/{id}")
	public ResponseEntity<?> update(@PathVariable Long id, @RequestBody Promotion promotion) {
		try {
			Optional<Promotion> existing = promotionService.findById(id);
			if (!existing.isPresent()) {
				return ResponseEntity.notFound().build();
			}
			if (applicationModeService.isPromotionsOwnedByHeadOffice()) {
				return conflict(OWNED_BY_HEAD_OFFICE);
			}
			promotionService.validateUpdateAllowed(id, promotion);
			java.util.Map<String, String> before = com.digithink.zsretail.core.eventlog.service.AdminEvents.describe(labelled(existing.get())); // 3.4.0: before the merge
			promotion.setId(id);
			promotion.setOrigin(existing.get().getOrigin());
			Promotion updated = labelled(promotionService.save(promotion));
			if (adminEvents != null) adminEvents.promotionSaved(before, updated); // 3.4.0, event log step 9
			return ResponseEntity.ok(updated);
		} catch (ConventionException e) {
			// 3.6.0, conventions step 2: "Réservée à" refused ({error, code, params})
			log.warn("PromotionAPI::update:refused for id={}: {} {}", id, e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (IllegalStateException e) {
			log.warn("PromotionAPI::update: locked field violation for id={}: {}", id, e.getMessage());
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
		} catch (IllegalArgumentException e) {
			log.warn("PromotionAPI::update:refused for id={}: {}", id, e.getMessage());
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("PromotionAPI::update:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * 3.6.0, conventions step 2, part B1: GET /promotion/convention-choices?promotionId= — the conventions the promotion
	 * form offers for "Réservée à" (PromotionConventionRule.choices: in force or to come, then the promotion's own whatever
	 * its state). The promotion API's rights (a logged user), not the Conventions page's. 404 while convention.enabled is
	 * off (the field is not shown).
	 */
	@GetMapping("/convention-choices")
	public ResponseEntity<?> conventionChoices(@RequestParam(required = false) Long promotionId) {
		PromotionConventionRule rule = promotionService.getConventionRule();
		if (rule == null || !rule.enabled()) {
			return ResponseEntity.notFound().build();
		}
		Long current = promotionId == null ? null
				: promotionService.findById(promotionId).map(Promotion::getConventionId).orElse(null);
		return ResponseEntity.ok(rule.choices(current));
	}

	/** The promotion with its convention's code (read only: the list, the event log) and its levels' names (the event log). */
	private Promotion labelled(Promotion promotion) {
		PromotionConventionRule rule = promotionService.getConventionRule();
		if (promotionService.getMemberRule() != null) {
			promotionService.getMemberRule().label(promotion); // 3.10.0
		}
		return rule == null ? promotion : rule.label(promotion);
	}

	private static ResponseEntity<?> conflict(String message) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(message);
	}

	/** 3.12.0: closed, the page reads /promotion/paginated. */
	@Override
	@GetMapping
	public ResponseEntity<?> getAll() {
		return closed("GET /promotion");
	}
}
