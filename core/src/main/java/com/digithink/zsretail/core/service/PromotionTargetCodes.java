package com.digithink.zsretail.core.service;

import java.util.Collections;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.Promotion;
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

	/** On a head office only: the stores of the promotions get the change. */
	private final ObjectProvider<PromotionHeadOfficeHooks> headOfficeHooks;

	/**
	 * After the save of a record of this level; nothing when its code did not change (from null: a new record). On a head
	 * office its promotions are sent again: their copy names the targets by code.
	 */
	public void renamed(PromotionScope level, String from, String to) {
		if (from == null || to == null || from.equals(to)) {
			return;
		}
		PromotionHeadOfficeHooks hooks = headOfficeHooks.getIfAvailable();
		List<Promotion> changed = hooks == null ? Collections.emptyList() : promotions.findByTarget(level, from);
		promotions.renameTargets(level.name(), from, to);
		changed.forEach(promotion -> hooks.afterSave(promotion.getCode(), promotion));
	}

	/** Before the delete of a record of this level: IllegalStateException when a promotion on several targets names it. */
	public void refuseIfUsed(PromotionScope level, String code) {
		if (code != null && promotions.countTargets(level.name(), code) > 0) {
			throw new IllegalStateException(level.getDisplayName() + " " + code
					+ " is a target of a promotion: take it off the promotion first.");
		}
	}
}
