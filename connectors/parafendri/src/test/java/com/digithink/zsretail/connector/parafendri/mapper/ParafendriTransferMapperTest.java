package com.digithink.zsretail.connector.parafendri.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Collections;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.connector.parafendri.dto.ParafendriTransferOrderLineRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriTransferOrderRow;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderLineDTO;

/** 3.6.0, Réception transfert, step C1: the rows of transferOrders to the plug's transfers. */
class ParafendriTransferMapperTest {

	private final ParafendriTransferMapper mapper = new ParafendriTransferMapper();

	@Test
	@DisplayName("Dates: yyyy-MM-dd (a time after it ignored); none, blank, 0001-01-01 or not a date: null")
	void dates() {
		assertEquals(LocalDate.of(2026, 12, 2), ParafendriTransferMapper.date("2026-12-02"));
		assertEquals(LocalDate.of(2026, 12, 2), ParafendriTransferMapper.date(" 2026-12-02T08:30:00Z "));
		assertNull(ParafendriTransferMapper.date(null));
		assertNull(ParafendriTransferMapper.date(" "));
		assertNull(ParafendriTransferMapper.date("0001-01-01"));
		assertNull(ParafendriTransferMapper.date("02/12/2026"));
	}

	@Test
	@DisplayName("Texts trimmed, blank as null (the variant code: empty); a missing quantity stays null; lines only when"
			+ " asked")
	void texts() {
		ParafendriTransferOrderLineRow lineRow = new ParafendriTransferOrderLineRow();
		lineRow.setId(" 9e41 ");
		lineRow.setItemNo(" 1000123 ");
		lineRow.setVariantCode(null);
		lineRow.setDescription(" ");
		ParafendriTransferOrderRow row = new ParafendriTransferOrderRow();
		row.setNumber(" TO-1 ");
		row.setTransferFromName("");
		row.setTransferOrderLines(Collections.singletonList(lineRow));
		ErpTransferOrderDTO withLines = mapper.transfer(row, true);
		assertEquals("TO-1", withLines.getNumber());
		assertNull(withLines.getTransferFromName());
		ErpTransferOrderLineDTO line = withLines.getLines().get(0);
		assertEquals("9e41", line.getId());
		assertEquals("1000123", line.getItemNo());
		assertEquals("", line.getVariantCode());
		assertNull(line.getDescription());
		assertNull(line.getQtyInTransit(), "never taken as 0");
		assertTrue(mapper.transfer(row, false).getLines().isEmpty());
		row.setTransferOrderLines(null);
		assertTrue(mapper.transfer(row, true).getLines().isEmpty());
	}
}
