package com.digithink.zsretail.store.transfer.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionLineDTO;
import com.digithink.zsretail.store.transfer.model.TransferReceptionLine;

/**
 * 3.7.0, ZEN own stores (step Z10): a reception line carries its local item's variant description, so the page can tell
 * two variants of one item apart ("CHEMISE — S / Noir"); an item without variants and a line without a local item carry
 * none (the page shows what it showed before).
 */
class TransferReceptionLineDtoTest {

	@Test
	void aVariantLineCarriesTheItemsVariantDescription() {
		Item item = item("CHEMISE", "S / Noir");
		TransferReceptionLineDTO dto = TransferReceptionService.lineDto(line("1000", "S-NOIR"), item);
		assertEquals("CHEMISE", dto.getItemName());
		assertEquals("S / Noir", dto.getVariantDescription());
		assertEquals("S-NOIR", dto.getVariantCode());
	}

	@Test
	void anItemWithoutVariantsCarriesNone() {
		TransferReceptionLineDTO dto = TransferReceptionService.lineDto(line("2000", ""), item("SAVON", null));
		assertEquals("SAVON", dto.getItemName());
		assertNull(dto.getVariantDescription());
	}

	@Test
	void aLineWithoutLocalItemCarriesNone() {
		TransferReceptionLineDTO dto = TransferReceptionService.lineDto(line("3000", "M-BLEU"), null);
		assertNull(dto.getItemName());
		assertNull(dto.getVariantDescription());
		assertEquals(TransferReceptionLineDTO.ABSENT_ITEM, dto.getState());
	}

	private static Item item(String name, String variantDescription) {
		Item item = new Item();
		item.setItemCode(name);
		item.setName(name);
		item.setVariantDescription(variantDescription);
		return item;
	}

	private static TransferReceptionLine line(String itemNo, String variantCode) {
		TransferReceptionLine line = new TransferReceptionLine();
		line.setItemNo(itemNo);
		line.setVariantCode(variantCode);
		line.setDescription("ERP " + itemNo);
		line.setQtyInTransit(new BigDecimal("2"));
		line.setQtyCounted(BigDecimal.ZERO);
		return line;
	}
}
