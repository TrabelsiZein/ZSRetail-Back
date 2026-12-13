package com.digithink.zsretail.store.holink.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.ForeignReturnsSwitch;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.repository.SalesLineRepository;

/**
 * 3.7.0, exchange step 2, part 2b: a return's copy carries its lines' positions only while the store takes part in the
 * exchanges between stores: off, or no switch (a store not linked), nothing is read and none is sent.
 */
class SalesCopyLinePositionsTest {

	private final SalesLineRepository salesLines = mock(SalesLineRepository.class);
	private final JpaSalesDocumentSource source = new JpaSalesDocumentSource(null, salesLines, null, null, null, null, null,
			null, null, null);

	private static SalesLine line(long id) {
		SalesLine line = new SalesLine();
		line.setId(id);
		return line;
	}

	private void switchOn(Boolean on) throws Exception {
		Field field = JpaSalesDocumentSource.class.getDeclaredField("foreignReturns");
		field.setAccessible(true);
		field.set(source, on == null ? null : (ForeignReturnsSwitch) () -> on);
	}

	@Test
	@DisplayName("No switch or off: no positions, the ticket's lines not read; on: each line's number in the ticket's copy")
	void onlyWhenTakingPart() throws Exception {
		SalesHeader ticket = new SalesHeader();
		ReturnHeader header = new ReturnHeader();
		header.setOriginalSalesHeader(ticket);
		when(salesLines.findBySalesHeader(ticket)).thenReturn(Arrays.asList(line(42), line(7), line(19)));

		assertNull(source.positions(header), "no switch");
		switchOn(false);
		assertNull(source.positions(header), "off");
		verify(salesLines, never()).findBySalesHeader(any());

		switchOn(true);
		assertEquals("{7=1, 19=2, 42=3}", source.positions(header).toString(), "by id, as the ticket's copy numbers them");
		assertNull(source.positions(new ReturnHeader()), "a return without its ticket");
	}
}
