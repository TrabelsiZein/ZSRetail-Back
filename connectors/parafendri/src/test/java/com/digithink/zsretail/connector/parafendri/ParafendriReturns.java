package com.digithink.zsretail.connector.parafendri;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnLineDTO;

/**
 * 3.6.0, the tests' return as ReturnExportService hands it: two lines of ticket PV-GREMDA251031001 returned (one with
 * a line discount and a promotion), the sale's ticket-wide reduction of 4.10959 %. totalReturnAmount is the TTC
 * refunded (the lines' TTC 72.0 less that reduction = 69.041), the HT of the lines being 60.504.
 */
public final class ParafendriReturns {

	public static final String RETURN_NO = "RET-202611-000001";

	private ParafendriReturns() {
	}

	public static ErpReturnDTO ret() {
		ErpReturnDTO ret = new ErpReturnDTO();
		ret.setReturnNumber(RETURN_NO);
		ret.setReturnDate(LocalDateTime.of(2026, 11, 2, 16, 40, 5));
		ret.setOriginalSalesNumber(ParafendriTickets.TICKET_NO);
		ret.setCustomerExternalId("PASSAGER");
		ret.setLocationExternalId("PV-GREMDA");
		ret.setCashierSessionId("SES-0051");
		ret.setTotalReturnAmount(new BigDecimal("69.041"));
		ret.setDiscountPercentage(3.0 / 73.0 * 100.0);
		ret.getLines().add(line("COS-COF-PAR-0001", "1", "18.90756", "22.5", null, null));
		ret.getLines().add(line("COS-PAR-HOM-0007", "2", "25.21008", "54.0", "10.0", "PROMO10"));
		return ret;
	}

	public static ErpReturnLineDTO line(String item, String quantity, String unitPrice, String ttc, String discount,
			String promotion) {
		ErpReturnLineDTO line = new ErpReturnLineDTO();
		line.setItemExternalId(item);
		line.setQuantity(new BigDecimal(quantity));
		line.setUnitPrice(new BigDecimal(unitPrice));
		line.setLineTotalIncludingVat(new BigDecimal(ttc));
		line.setDiscountPercentage(discount == null ? null : new BigDecimal(discount));
		line.setPromotionCode(promotion);
		line.setLocationCode("PV-GREMDA");
		return line;
	}
}
