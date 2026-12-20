package com.digithink.zsretail.core.service;

import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.enumeration.CatalogueKind;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;
import com.digithink.zsretail.core.repository._BaseRepository;

@Service
public class ItemSubFamilyService extends _BaseService<ItemSubFamily, Long> {

	@Autowired
	private ItemSubFamilyRepository itemSubFamilyRepository;

	/** Step 6: a head office that sends its catalogue records each change; no bean on a store. */
	@Autowired(required = false)
	private ObjectProvider<CatalogueHeadOfficeHooks> catalogueHooks;

	/** 3.10.0: the promotions on several targets name it by code (null in the tests that build the service by hand). */
	@Autowired(required = false)
	private PromotionTargetCodes promotionTargets;

	@Override
	protected _BaseRepository<ItemSubFamily, Long> getRepository() {
		return itemSubFamilyRepository;
	}

	public List<ItemSubFamily> findByFamily(ItemFamily family) {
		return itemSubFamilyRepository.findByItemFamily(family);
	}

	@Override
	@Transactional
	public ItemSubFamily save(ItemSubFamily subFamily) throws Exception {
		String before = promotionTargets == null || subFamily.getId() == null ? null
				: itemSubFamilyRepository.findById(subFamily.getId()).map(ItemSubFamily::getCode).orElse(null);
		ItemSubFamily saved = CatalogueHookCalls.save(CatalogueHookCalls.hooks(catalogueHooks), CatalogueKind.SUBFAMILY, subFamily,
				id -> itemSubFamilyRepository.findById(id).map(ItemSubFamily::getCode), super::save);
		if (promotionTargets != null) {
			promotionTargets.renamed(PromotionScope.ITEM_SUBFAMILY, before, saved.getCode());
		}
		return saved;
	}

	@Override
	@Transactional
	public void deleteById(Long id) {
		if (promotionTargets != null) {
			itemSubFamilyRepository.findById(id)
					.ifPresent(subFamily -> promotionTargets.refuseIfUsed(PromotionScope.ITEM_SUBFAMILY, subFamily.getCode()));
		}
		CatalogueHeadOfficeHooks hooks = CatalogueHookCalls.hooks(catalogueHooks);
		if (hooks != null) {
			itemSubFamilyRepository.findById(id)
					.ifPresent(subFamily -> hooks.beforeDelete(CatalogueKind.SUBFAMILY, subFamily));
		}
		super.deleteById(id);
	}
}
