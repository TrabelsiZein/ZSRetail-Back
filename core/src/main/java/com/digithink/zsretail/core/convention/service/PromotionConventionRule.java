package com.digithink.zsretail.core.convention.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;

/**
 * 3.6.0, conventions step 2, part B1 (docs/modules/promotion.md, "Réservée à"): a promotion reserved to a convention,
 * its save rules. Always present, the module on or off: off, the value a request sends is ignored and the stored one
 * kept (a full PUT from a form without the field never clears it), so a promotion keeps its reservation while the module
 * is off and the engine never applies it to anybody. On:
 * <ul>
 * <li>the convention exists (CONVENTION_PROMOTION_UNKNOWN), whatever its state: a suspended, upcoming or expired one
 * keeps its promotions, the engine ignores them while it is not in force;</li>
 * <li>never a free promotion ("buy N, get M free": FREE_QUANTITY) nor a cross-product one ("buy A, get B": a benefit
 * item or ERP item number): CONVENTION_PROMOTION_KIND;</li>
 * <li>never on a head office before step 6 (its promotions go down to the stores, the conventions do not yet):
 * CONVENTION_PROMOTION_HEAD_OFFICE.</li>
 * </ul>
 * Locked once the promotion is used in a sale (PromotionService.validateUpdateAllowed, with {@link #wanted}). Also the
 * convention's code on promotions shown ({@link #label}) and the promotion form's choices ({@link #choices}).
 */
@Component
public class PromotionConventionRule {

	private final ConventionRepository conventions;
	private final BooleanSupplier enabled;
	private final BooleanSupplier headOffice;
	private final Supplier<LocalDate> today;

	@Autowired
	public PromotionConventionRule(ConventionRepository conventions, ApplicationModeService mode) {
		this(conventions, mode::isConventionEnabled, mode::isHeadOffice, LocalDate::now);
	}

	/** Tests: the module, the installation and the day given. */
	public PromotionConventionRule(ConventionRepository conventions, BooleanSupplier enabled, BooleanSupplier headOffice,
			Supplier<LocalDate> today) {
		this.conventions = conventions;
		this.enabled = enabled;
		this.headOffice = headOffice;
		this.today = today;
	}

	/** convention.enabled=true on this installation. */
	public boolean enabled() {
		return enabled.getAsBoolean();
	}

	/** The reservation a save gives: the one sent while the module is on; the stored one (null: new) while it is off. */
	public Long wanted(Long sent, Long stored) {
		return enabled() ? sent : stored;
	}

	/**
	 * Before a save (PromotionService.save, every path: POST and PUT /promotion, the head office's creation with its
	 * stores): the reservation set from {@link #wanted}, then checked. stored: the promotion as saved before, null for a
	 * new one.
	 */
	public void apply(Promotion promotion, Promotion stored) {
		Long wanted = wanted(promotion.getConventionId(), stored == null ? null : stored.getConventionId());
		promotion.setConventionId(wanted);
		promotion.setConventionCode(null);
		if (wanted == null || !enabled()) {
			return;
		}
		if (headOffice.getAsBoolean()) {
			throw ConventionException.refused("CONVENTION_PROMOTION_HEAD_OFFICE", "A promotion of the head office cannot be"
					+ " reserved to a convention yet: the conventions do not go down to the stores before step 6.");
		}
		Optional<Convention> convention = conventions.findById(wanted);
		if (!convention.isPresent()) {
			throw ConventionException.refused("CONVENTION_PROMOTION_UNKNOWN", "No convention number " + wanted + ".", "id",
					wanted);
		}
		if (promotion.getBenefitType() == PromotionBenefitType.FREE_QUANTITY) {
			throw ConventionException.refused("CONVENTION_PROMOTION_KIND", "A free-piece promotion (buy N, get M free) cannot"
					+ " be reserved to a convention.", "kind", "FREE_QUANTITY");
		}
		if (promotion.getGetItem() != null || (promotion.getGetNavItemNo() != null && !promotion.getGetNavItemNo().trim()
				.isEmpty())) {
			throw ConventionException.refused("CONVENTION_PROMOTION_KIND", "A promotion on another item (buy A, get B)"
					+ " cannot be reserved to a convention.", "kind", "CROSS_PRODUCT");
		}
		promotion.setConventionCode(convention.get().getCode());
	}

	/** The convention's code on each promotion reserved to one (read only: the list, the event log). */
	public void label(Collection<Promotion> promotions) {
		if (promotions == null) {
			return;
		}
		List<Long> ids = promotions.stream().filter(Objects::nonNull).map(Promotion::getConventionId)
				.filter(Objects::nonNull).distinct().collect(Collectors.toList());
		Map<Long, String> codes = new HashMap<>();
		if (!ids.isEmpty()) {
			conventions.findCodes(ids).forEach(row -> codes.put(((Number) row[0]).longValue(), (String) row[1]));
		}
		promotions.stream().filter(Objects::nonNull).forEach(p -> p.setConventionCode(
				p.getConventionId() == null ? null : codes.get(p.getConventionId())));
	}

	/** {@link #label(Collection)} for one promotion; the promotion itself. */
	public Promotion label(Promotion promotion) {
		if (promotion != null) {
			label(java.util.Collections.singletonList(promotion));
		}
		return promotion;
	}

	/**
	 * The promotion form's choices: the conventions in force or to come, by code, then the current one (currentId, the
	 * promotion's) whatever its state, when not among them. Each: id, code, name, organisation, recognition, state (of
	 * today, the server's date).
	 */
	public List<Map<String, Object>> choices(Long currentId) {
		LocalDate day = today.get();
		List<Convention> found = new ArrayList<>(conventions.findChoosable(day));
		if (currentId != null && found.stream().noneMatch(c -> currentId.equals(c.getId()))) {
			conventions.findById(currentId).ifPresent(found::add);
		}
		return found.stream().map(c -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", c.getId());
			m.put("code", c.getCode());
			m.put("name", c.getName());
			m.put("organisation", c.getOrganisation());
			m.put("recognition", c.getRecognition());
			m.put("state", c.stateOn(day));
			return m;
		}).collect(Collectors.toList());
	}
}
