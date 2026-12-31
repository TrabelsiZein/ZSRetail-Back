package com.digithink.zsretail.connector.emtop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.connector.emtop.mapper.DynamicsNavMapper;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.13.1: the promotion on the whole ticket and the ticket's convention, sent by the ParaFendri and ZEN connectors, change
 * nothing for EMTOP: the headers sent to NAV are the same with and without them, a ticket's and a return's.
 */
class DynamicsNavHeaderCodesTest {

	@Test
	@DisplayName("The NAV headers of a ticket and of a return: the same with a promotion and a convention as without")
	void unchanged() throws Exception {
		DynamicsNavMapper mapper = new DynamicsNavMapper();
		ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
		ErpTicketDTO ticket = new ErpTicketDTO();
		ticket.setTicketNumber("T-1");
		ticket.setSaleDate(LocalDateTime.of(2026, 12, 31, 10, 0));
		ticket.setTotalAmount(new BigDecimal("45.000"));
		ErpReturnDTO ret = new ErpReturnDTO();
		ret.setReturnNumber("RET-1");
		ret.setReturnDate(LocalDateTime.of(2026, 12, 31, 11, 0));
		ret.setTotalReturnAmount(new BigDecimal("45.000"));
		String ticketBefore = json.writeValueAsString(mapper.toSalesOrderHeaderDTO(ticket));
		String returnBefore = json.writeValueAsString(mapper.toReturnHeaderDTO(ret));

		ticket.setPromotionCode("PANIER10");
		ticket.setConventionCode("STEG");
		ret.setPromotionCode("PANIER10");
		ret.setConventionCode("STEG");
		assertEquals(ticketBefore, json.writeValueAsString(mapper.toSalesOrderHeaderDTO(ticket)));
		assertEquals(returnBefore, json.writeValueAsString(mapper.toReturnHeaderDTO(ret)));
	}
}
