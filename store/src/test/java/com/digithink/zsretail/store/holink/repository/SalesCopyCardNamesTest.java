package com.digithink.zsretail.store.holink.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.store.holink.service.SalesCopyMapper;

/**
 * 3.6.0, conventions step 6, part U1: the document source reads the names of a ticket's convention card for its copy
 * (and for the copy of a return of it): one query by the card's id, the convention fetched with it; none for a ticket
 * without a card.
 */
class SalesCopyCardNamesTest {

	private final ConventionCardRepository cards = mock(ConventionCardRepository.class);
	private final JpaSalesDocumentSource source = new JpaSalesDocumentSource(null, null, null, null, null, null, null, null,
			null, cards);

	@Test
	@DisplayName("A ticket with a card: its convention's code and its number, read in one query by the card's id")
	void namesByTheCardsId() {
		Convention convention = new Convention();
		convention.setCode("D2-SANTE");
		ConventionCard card = new ConventionCard();
		card.setId(11L);
		card.setCardNumber("D2-SANTE-00011");
		card.setConvention(convention);
		when(cards.findWithConventionByIdIn(Collections.singleton(11L))).thenReturn(Collections.singletonList(card));
		SalesHeader ticket = new SalesHeader();
		ticket.setConventionId(7L);
		ticket.setConventionCardId(11L);

		SalesCopyMapper.CardNames names = source.cardNames(ticket);

		assertEquals("D2-SANTE", names.conventionCode);
		assertEquals("D2-SANTE-00011", names.cardNumber);
		verify(cards, times(1)).findWithConventionByIdIn(any());
	}

	@Test
	@DisplayName("A ticket without a card (or no original ticket): null, and no query")
	void noCardNoQuery() {
		assertNull(source.cardNames(new SalesHeader()));
		assertNull(source.cardNames(null));
		verify(cards, never()).findWithConventionByIdIn(any());
	}

	@Test
	@DisplayName("3.7.0, exchange 2c: a return of another store's ticket (no original here): no card, no position, no query")
	void foreignReturnNoCard() {
		com.digithink.zsretail.core.model.ReturnHeader foreign = new com.digithink.zsretail.core.model.ReturnHeader();
		foreign.setId(5L);
		foreign.setOriginalStoreCode("S02");
		foreign.setOriginalSalesNumber("S02-T-1");
		assertNull(source.returnCard(foreign));
		assertNull(source.positions(foreign));
		verify(cards, never()).findWithConventionByIdIn(any());
	}

	@Test
	@DisplayName("A card not found (a damaged database): names empty, the copy is still built, never held back")
	void cardNotFound() {
		when(cards.findWithConventionByIdIn(any())).thenReturn(Collections.emptyList());
		SalesHeader ticket = new SalesHeader();
		ticket.setConventionCardId(99L);

		SalesCopyMapper.CardNames names = source.cardNames(ticket);

		assertNull(names.conventionCode);
		assertNull(names.cardNumber);
	}
}
