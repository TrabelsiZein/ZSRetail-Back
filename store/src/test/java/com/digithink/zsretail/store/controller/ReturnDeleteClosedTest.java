package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.store.service.ReturnHeaderService;

/**
 * 3.6.0, conventions L5: DELETE /return-header/{id} answers 405 over HTTP (standalone MockMvc over the real
 * ReturnHeaderAPI, so the mapping itself is checked) and never reaches the service: a return is never deleted.
 */
class ReturnDeleteClosedTest {

	@Test
	@DisplayName("DELETE /return-header/{id}: 405, nothing deleted")
	void deleteRefused() throws Exception {
		List<Long> deleted = new ArrayList<>();
		ReturnHeaderService service = new ReturnHeaderService() {
			@Override
			public void deleteById(Long id) {
				deleted.add(id);
			}
		};
		ReturnHeaderAPI api = new ReturnHeaderAPI();
		Field field = _BaseController.class.getDeclaredField("service");
		field.setAccessible(true);
		field.set(api, service);
		MockMvc mvc = MockMvcBuilders.standaloneSetup(api).build();

		mvc.perform(delete("/return-header/28")).andExpect(status().isMethodNotAllowed())
				.andExpect(content().string("A return is never deleted"));
		assertTrue(deleted.isEmpty(), "the service was never asked");
	}
}
