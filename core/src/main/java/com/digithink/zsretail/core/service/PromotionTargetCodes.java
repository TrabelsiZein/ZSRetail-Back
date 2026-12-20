package com.digithink.zsretail.core.service;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.repository.PromotionRepository;

import lombok.RequiredArgsConstructor;

/**
 * 3.10.0: the targets of the promotions on several families, sub-families, catégories or sections are kept by code
 * (promotion_target). A record whose code changes (a store's page, an ERP import) takes its targets along, in the same
 * transaction, as a promotion on one record follows it by its id; a record that is a target is not deleted, as the foreign
 * key refuses it for a promotion on one record. Also for a promotion used in a sale: its target is the same record.
 */
@Component
@RequiredArgsConstructor
public class PromotionTargetCodes {

	private final PromotionRepository promotions;

	/** After the save of a record of this level; nothing when its code did not change (from null: a new record). */
	public void renamed(PromotionScope level, String from, String to) {
		if (from != null && to != null && !from.equals(to)) {
			promotions.renameTargets(level.name(), from, to);
		}
	}

	/** Before the delete of a record of this level: IllegalStateException when a promotion on several targets names it. */
	public void refuseIfUsed(PromotionScope level, String code) {
		if (code != null && promotions.countTargets(level.name(), code) > 0) {
			throw new IllegalStateException(level.getDisplayName() + " " + code
					+ " is a target of a promotion: take it off the promotion first.");
		}
	}
}
