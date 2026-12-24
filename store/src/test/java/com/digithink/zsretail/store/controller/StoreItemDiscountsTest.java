package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

import com.digithink.zsretail.core.dto.ItemCatalogueFiltersDTO;
import com.digithink.zsretail.core.dto.ItemCatalogueLineDTO;
import com.digithink.zsretail.core.dto.ItemDiscountsDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.service.ItemCatalogueService;
import com.digithink.zsretail.core.service.ItemDiscountReads;
import com.digithink.zsretail.core.support.TestModes;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 3.12.0 (ZEN): the discounts per item on the store's Articles page and in its item card, read only. */
class StoreItemDiscountsTest {

	private final ItemCatalogueService service = mock(ItemCatalogueService.class);
	private final ItemDiscountReads reads = mock(ItemDiscountReads.class);
	private final ItemRepository items = mock(ItemRepository.class);
	private final StoreItemCatalogueAPI api = new StoreItemCatalogueAPI(service, TestModes.standalone(), null, reads, items);

	@Test
	@DisplayName("The list and the Excel export ask for the filter; the lines of the page get their discount")
	void list() {
		List<ItemCatalogueLineDTO> lines = Arrays.asList(new ItemCatalogueLineDTO());
		when(service.page(any(), anyInt(), anyInt())).thenReturn(new PageImpl<>(lines));
		api.page(0, 20, null, "ACTIVE", null, null, null, null, null, null, null, null, null, "WITH");
		verify(reads).filter(any(), eq("WITH"), eq(LocalDate.now()));
		verify(reads).lines(lines, true);
		api.export(null, null, null, null, null, null, null, null, null, null, null, "PLANNED");
		verify(reads).filter(any(), eq("PLANNED"), eq(LocalDate.now()));
		verify(service).export(any(), anyBoolean(), anyInt());
	}

	@Test
	@DisplayName("The page is told only where a discount was received; without any its answer is the one of before, to the letter")
	void filters() throws Exception {
		when(service.filters()).thenAnswer(call -> new ItemCatalogueFiltersDTO());
		assertNull(api.filters().getBody().getWithItemDiscounts());
		assertFalse(new ObjectMapper().writeValueAsString(api.filters().getBody()).contains("withItemDiscounts"));
		when(reads.shown()).thenReturn(true);
		assertEquals(true, api.filters().getBody().getWithItemDiscounts());
	}

	@Test
	@DisplayName("The card: the item's discounts, its own or its number's; an empty answer without any; 404 for no item")
	void card() {
		Item item = new Item();
		item.setItemCode("N~S");
		item.setNavItemNo("N");
		when(items.findById(7L)).thenReturn(Optional.of(item));
		when(items.findById(8L)).thenReturn(Optional.empty());
		assertNull(api.discounts(7L).getBody().getCurrent());
		assertTrue(api.discounts(7L).getBody().getPlanned().isEmpty());
		ItemDiscountsDTO its = new ItemDiscountsDTO();
		its.setCurrent(new ItemDiscountsDTO.Discount(BigDecimal.TEN, LocalDate.now(), null, null, null, null));
		when(reads.of("N", Collections.singletonList("N~S"))).thenReturn(Collections.singletonMap("n~s", its));
		assertEquals(its, api.discounts(7L).getBody());
		assertEquals(404, api.discounts(8L).getStatusCodeValue());
	}
}
