package com.digithink.zsretail.connector.zen.mapper;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import com.digithink.zsretail.connector.zen.dto.ZenTransferOrderLineRow;
import com.digithink.zsretail.connector.zen.dto.ZenTransferOrderRow;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderLineDTO;

/**
 * 3.7.0, ZEN own stores (step Z9), copied from ParafendriTransferMapper (3.6.0, Réception transfert): the rows of
 * transferOrders (and their transferOrderLines) to the ERP plug's transfers. Each line keeps its itemNo and variantCode
 * apart, as ParaFendri's: the store finds its item by NAV item number and variant (item.nav_item_no, item.variant_code,
 * written by the catalogue import), the code itemNo~variantCode being the same item. Texts trimmed (blank: null; a
 * blank variant code: empty, an item without variants); dates yyyy-MM-dd, Business Central's empty date 0001-01-01 or a
 * text that is not a date: null; quantities as given (a missing one stays null, never taken as 0). Every line is
 * kept, also one with nothing in transit: the application decides what it shows.
 */
public class ZenTransferMapper {

	/** Business Central's empty date. */
	static final LocalDate EMPTY_DATE = LocalDate.of(1, 1, 1);

	/** The transfer, its lines only when withLines (else an empty list, the headers read without $expand). */
	public ErpTransferOrderDTO transfer(ZenTransferOrderRow row, boolean withLines) {
		ErpTransferOrderDTO transfer = new ErpTransferOrderDTO();
		transfer.setId(trimmedOrNull(row.getId()));
		transfer.setNumber(trimmedOrNull(row.getNumber()));
		transfer.setTransferFromCode(trimmedOrNull(row.getTransferFromCode()));
		transfer.setTransferFromName(trimmedOrNull(row.getTransferFromName()));
		transfer.setTransferToCode(trimmedOrNull(row.getTransferToCode()));
		transfer.setTransferToName(trimmedOrNull(row.getTransferToName()));
		transfer.setPostingDate(date(row.getPostingDate()));
		transfer.setShipmentDate(date(row.getShipmentDate()));
		transfer.setReceiptDate(date(row.getReceiptDate()));
		if (withLines && row.getTransferOrderLines() != null) {
			for (ZenTransferOrderLineRow line : row.getTransferOrderLines()) {
				transfer.getLines().add(line(line));
			}
		}
		return transfer;
	}

	ErpTransferOrderLineDTO line(ZenTransferOrderLineRow row) {
		ErpTransferOrderLineDTO line = new ErpTransferOrderLineDTO();
		line.setId(trimmedOrNull(row.getId()));
		line.setLineNo(row.getLineNo());
		line.setItemNo(trimmedOrNull(row.getItemNo()));
		line.setVariantCode(row.getVariantCode() == null ? "" : row.getVariantCode().trim());
		line.setDescription(trimmedOrNull(row.getDescription()));
		line.setUnitOfMeasureCode(trimmedOrNull(row.getUnitOfMeasureCode()));
		line.setQuantity(row.getQuantity());
		line.setQuantityShipped(row.getQuantityShipped());
		line.setQuantityReceived(row.getQuantityReceived());
		line.setQtyInTransit(row.getQtyInTransit());
		line.setQtyToReceive(row.getQtyToReceive());
		return line;
	}

	/** yyyy-MM-dd; null for none, 0001-01-01 or a text that is not a date. */
	static LocalDate date(String value) {
		String text = value == null ? "" : value.trim();
		if (text.isEmpty()) {
			return null;
		}
		try {
			LocalDate date = LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
			return EMPTY_DATE.equals(date) ? null : date;
		} catch (DateTimeParseException e) {
			return null;
		}
	}

	private static String trimmedOrNull(String value) {
		String text = value == null ? "" : value.trim();
		return text.isEmpty() ? null : text;
	}
}
