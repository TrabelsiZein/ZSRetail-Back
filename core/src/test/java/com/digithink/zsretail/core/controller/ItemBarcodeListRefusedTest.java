package com.digithink.zsretail.core.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.service.ItemBarcodeService;

/** 3.12.0: every barcode in one answer is refused, nothing is read; the message names the list by pages. */
class ItemBarcodeListRefusedTest {

	@Test
	@DisplayName("GET /item-barcode without a page: 400 at once, no barcode read")
	void everyBarcode() throws Exception {
		ItemBarcodeAPI api = new ItemBarcodeAPI();
		ItemBarcodeService service = mock(ItemBarcodeService.class);
		ReflectionTestUtils.setField(api, "service", service);
		ReflectionTestUtils.setField(api, "itemBarcodeService", service);
		MockMvcBuilders.standaloneSetup(api).build().perform(get("/item-barcode")).andExpect(status().isBadRequest())
				.andExpect(content().string(ItemBarcodeAPI.ALL_REFUSED));
		verifyNoInteractions(service);
	}
}
