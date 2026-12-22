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
 * 3.11.0 (ZEN, docs/modules/promotion.md, "Remise supplémentaire", B4): the head office keeps the extra percentage of a
 * copied line's promotion and what it took (ho_ticket_line, two nullable columns), as Hibernate writes them and as
 * db/3.11.0/update.sql section promotion-extra adds them; the copy's mapper stores them as sent.
 */
class HoPromotionExtraColumnsTest {

	@Test
	@DisplayName("Hibernate's ho_ticket_line has the two nullable columns; the section adds the same, guarded")
	void columns() throws Exception {
		String create = HoLineSellerColumnsTest.hibernateDdl().stream().filter(s -> s.startsWith("create table ho_ticket_line "))
				.findFirst().get();
		String section = PromotionTargetsScriptTest.section("3.11.0", "promotion-extra");
		for (String name : new String[] { "promotion_extra_percentage", "promotion_extra_amount" }) {
			assertTrue(create.contains(" " + name + " double precision,"), create);
			assertTrue(section.contains("if object_id(n'ho_ticket_line', n'u') is not null and col_length(n'ho_ticket_line', n'"
					+ name + "') is null alter table ho_ticket_line add " + name + " double precision;"), section);
		}
	}

	@Test
	@DisplayName("The mapper stores them as sent; none for a line, or a store, without them")
	void mapper() {
		TicketLineCopyDTO with = line(1);
		with.setPromotionExtraPercentage(20.0);
		with.setPromotionExtraAmount(10.0);
		TicketCopyDTO copy = new TicketCopyDTO();
		copy.setSalesNumber("S-1");
		copy.setLines(new ArrayList<>(Arrays.asList(with, line(2))));
		HoTicket ticket = new HoTicket();
		HoSalesCopyMapper.apply(ticket, copy);
		assertEquals(20.0, ticket.getLines().get(0).getPromotionExtraPercentage());
		assertEquals(10.0, ticket.getLines().get(0).getPromotionExtraAmount());
		assertNull(ticket.getLines().get(1).getPromotionExtraPercentage());
		assertNull(ticket.getLines().get(1).getPromotionExtraAmount());
	}

	private static TicketLineCopyDTO line(int no) {
		TicketLineCopyDTO line = new TicketLineCopyDTO();
		line.setLineNo(no);
		line.setQuantity(BigDecimal.ONE);
		return line;
	}
}
