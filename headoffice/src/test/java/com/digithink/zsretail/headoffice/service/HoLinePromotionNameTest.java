package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketLineCopyDTO;
import com.digithink.zsretail.core.model.PromotionTargetsScriptTest;
import com.digithink.zsretail.headoffice.model.HoTicket;

/**
 * 3.13.0: the head office keeps the name of a copied line's promotion (ho_ticket_line.promotion_name, nullable), as Hibernate
 * writes it and as db/3.13.0/update.sql section ho-line-promotion-name adds it; the copy's mapper stores it as sent.
 */
class HoLinePromotionNameTest {

	@Test
	@DisplayName("Hibernate's ho_ticket_line has the nullable column; the section adds the same, guarded")
	void column() throws Exception {
		String create = HoLineSellerColumnsTest.hibernateDdl().stream().filter(s -> s.startsWith("create table ho_ticket_line "))
				.findFirst().get();
		assertTrue(create.contains(" promotion_name nvarchar(255),"), create);
		String section = PromotionTargetsScriptTest.section("3.13.0", "ho-line-promotion-name");
		assertTrue(section.contains("if object_id(n'ho_ticket_line', n'u') is not null and col_length(n'ho_ticket_line', n'promotion_name')"
				+ " is null alter table ho_ticket_line add promotion_name nvarchar(255);"), section);
	}

	@Test
	@DisplayName("The mapper stores it as sent; none for a line without it (an older store)")
	void mapper() {
		TicketLineCopyDTO named = line(1);
		named.setPromotionName("Savons -50 %");
		TicketCopyDTO copy = new TicketCopyDTO();
		copy.setSalesNumber("S-1");
		copy.setLines(new ArrayList<>(Arrays.asList(named, line(2))));
		HoTicket ticket = new HoTicket();
		HoSalesCopyMapper.apply(ticket, copy);
		assertEquals("Savons -50 %", ticket.getLines().get(0).getPromotionName());
		assertEquals("P1", ticket.getLines().get(1).getPromotionCode());
		assertNull(ticket.getLines().get(1).getPromotionName());
	}

	private static TicketLineCopyDTO line(int no) {
		TicketLineCopyDTO line = new TicketLineCopyDTO();
		line.setLineNo(no);
		line.setQuantity(BigDecimal.ONE);
		line.setPromotionCode("P1");
		return line;
	}
}
