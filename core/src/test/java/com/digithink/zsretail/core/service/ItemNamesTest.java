package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.controller.ItemAPI;
import com.digithink.zsretail.core.convention.ConventionTestBed;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.repository.ItemRepository;

/** 3.12.0: POST /item/names through the real queries over H2 (ConventionTestBed), one query per list. */
class ItemNamesTest {

	private ConventionTestBed bed;
	private MockMvc mvc;
	private ItemService service;
	private Item belt;
	private Item old;
	/** The repository's calls: the method and how many values. */
	private final List<String> calls = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		bed = new ConventionTestBed();
		bed.tx(() -> {
			belt = item("BELT", "Ceinture", null, true);
			old = item("OLD", "Ancien article", null, false);
			item("N1~M", "Chemise M", "N1", true);
			item("N1~S", "Chemise", "N1", false);
			return null;
		});
		ItemRepository real = new JpaRepositoryFactory(bed.session).getRepository(ItemRepository.class);
		ItemRepository counted = (ItemRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { ItemRepository.class }, (proxy, method, args) -> {
					calls.add(method.getName() + " " + ((Collection<?>) args[0]).size());
					try {
						return method.invoke(real, args);
					} catch (InvocationTargetException e) {
						throw e.getCause();
					}
				});
		service = new ItemService();
		set(service, ItemService.class, "itemRepository", counted);
		ItemAPI api = new ItemAPI();
		set(api, com.digithink.zsretail.core.controller._BaseController.class, "service", service);
		mvc = MockMvcBuilders.standaloneSetup(api).setMessageConverters(new MappingJackson2HttpMessageConverter()).build();
	}

	@AfterEach
	void tearDown() {
		bed.session.clear();
		bed.tx(() -> {
			bed.session.createQuery("from Item", Item.class).list().forEach(bed.session::remove);
			return null;
		});
		bed.close();
	}

	@Test
	@DisplayName("Items by their codes, inactive too; ERP numbers by their first name; a code no article has: not in the answer")
	void names() throws Exception {
		answer("{\"itemCodes\":[\"BELT\",\" OLD \",\"NONE\",\"\",null,\"belt\"],\"navItemNos\":[\"N1\",\"N9\"]}",
				"{\"items\":[{\"id\":" + belt.getId() + ",\"code\":\"BELT\",\"name\":\"Ceinture\"},{\"id\":" + old.getId() + ",\"code\":\"OLD\",\"name\":\"Ancien article\"}],"
						+ "\"navItems\":[{\"navItemNo\":\"N1\",\"name\":\"Chemise\"}]}");
		assertEquals("[findNamesByCode 3, findNavItemNames 2]", calls.toString(), "one query per list, each value once");
	}

	@Test
	@DisplayName("An absent or empty list: an empty answer, no query")
	void empty() throws Exception {
		answer("{}", "{\"items\":[],\"navItems\":[]}");
		answer("{\"itemCodes\":[],\"navItemNos\":[\" \"]}", "{\"items\":[],\"navItems\":[]}");
		assertEquals("[]", calls.toString());
		answer("{\"navItemNos\":[\"N1\"]}", "{\"items\":[],\"navItems\":[{\"navItemNo\":\"N1\",\"name\":\"Chemise\"}]}");
		assertEquals("[findNavItemNames 1]", calls.toString());
	}

	@Test
	@DisplayName("More values than SQL Server takes in one query: one query more for each 2,000")
	void manyValues() {
		List<String> codes = IntStream.range(0, 2500).mapToObj(i -> "X" + i).collect(Collectors.toList());
		codes.add("BELT");
		assertEquals(1, service.names(codes, Arrays.asList()).getItems().size());
		assertEquals("[findNamesByCode 2000, findNamesByCode 501]", calls.toString());
	}

	private void answer(String body, String expected) throws Exception {
		mvc.perform(MockMvcRequestBuilders.post("/item/names").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andExpect(content().json(expected, true));
	}

	private Item item(String code, String name, String navItemNo, boolean active) {
		Item item = new Item();
		item.setItemCode(code);
		item.setName(name);
		item.setNavItemNo(navItemNo);
		item.setActive(active);
		item.setUnitPrice(10.0);
		bed.session.persist(item);
		return item;
	}

	private static void set(Object target, Class<?> type, String name, Object value) throws Exception {
		Field field = type.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}
}
