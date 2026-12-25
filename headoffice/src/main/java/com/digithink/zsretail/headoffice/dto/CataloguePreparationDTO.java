package com.digithink.zsretail.headoffice.dto;

import com.digithink.zsretail.headoffice.model.HoCataloguePreparation;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** 3.12.0: how far the head office is with a store's catalogue (HoCataloguePreparations): items recorded of all its items. */
@Getter
@AllArgsConstructor
public class CataloguePreparationDTO {

	private final long done;
	private final long total;

	/** Why it is stopped (tried again every minute); null while it goes on. */
	private final String failure;

	public static CataloguePreparationDTO of(HoCataloguePreparation preparation) {
		return new CataloguePreparationDTO(preparation.getDoneItems(), preparation.getTotalItems(), preparation.getFailure());
	}
}
