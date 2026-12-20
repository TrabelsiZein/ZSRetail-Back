package com.digithink.zsretail.core.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.enumeration.CatalogueKind;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository._BaseRepository;

@Service
public class ItemFamilyService extends _BaseService<ItemFamily, Long> {

	@Autowired
	private ItemFamilyRepository itemFamilyRepository;

	/** Step 6: a head office that sends its catalogue records each change; no bean on a store. */
	@Autowired(required = false)
	private ObjectProvider<CatalogueHeadOfficeHooks> catalogueHooks;

	/** 3.10.0: the promotions on several targets name it by code (null in the tests that build the service by hand). */
	@Autowired(required = false)
	private PromotionTargetCodes promotionTargets;

	@Override
	protected _BaseRepository<ItemFamily, Long> getRepository() {
		return itemFamilyRepository;
	}

	@Override
	@Transactional
	public ItemFamily save(ItemFamily family) throws Exception {
		String before = promotionTargets == null || family.getId() == null ? null
				: itemFamilyRepository.findById(family.getId()).map(ItemFamily::getCode).orElse(null);
		ItemFamily saved = CatalogueHookCalls.save(CatalogueHookCalls.hooks(catalogueHooks), CatalogueKind.FAMILY, family,
				id -> itemFamilyRepository.findById(id).map(ItemFamily::getCode), super::save);
		if (promotionTargets != null) {
			promotionTargets.renamed(PromotionScope.ITEM_FAMILY, before, saved.getCode());
		}
		return saved;
	}

	@Override
	@Transactional
	public void deleteById(Long id) {
		if (promotionTargets != null) {
			itemFamilyRepository.findById(id)
					.ifPresent(family -> promotionTargets.refuseIfUsed(PromotionScope.ITEM_FAMILY, family.getCode()));
		}
		CatalogueHeadOfficeHooks hooks = CatalogueHookCalls.hooks(catalogueHooks);
		if (hooks != null) {
			itemFamilyRepository.findById(id).ifPresent(family -> hooks.beforeDelete(CatalogueKind.FAMILY, family));
		}
		super.deleteById(id);
	}
}
