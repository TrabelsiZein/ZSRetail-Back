package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.Arrays;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Location;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.CustomerService;
import com.digithink.zsretail.core.service.LocationService;

/**
 * 3.12.0: "set as default" writes a setting of the store (PASSENGER_CUSTOMER; DEFAULT_LOCATION, the store's code at its head office):
 * the right of the page that has the button. Before, any logged user, a cashier included.
 */
class SetDefaultAccessTest {

	private final CustomerService customers = mock(CustomerService.class);
	private final LocationService locations = mock(LocationService.class);
	private final CurrentUserProvider current = mock(CurrentUserProvider.class);
	private MockMvc mvc;

	@BeforeEach
	void setUp() throws Exception {
		Customer customer = new Customer();
		customer.setActive(true);
		when(customers.findById(3L)).thenReturn(Optional.of(customer));
		when(customers.setAsDefault(3L)).thenReturn(customer);
		when(locations.setAsDefault(3L)).thenReturn(new Location());
		CustomerAPI customerPage = new CustomerAPI();
		ReflectionTestUtils.setField(customerPage, "customerService", customers);
		ReflectionTestUtils.setField(customerPage, "users", current);
		LocationAPI locationPage = new LocationAPI(mock(ApplicationModeService.class));
		ReflectionTestUtils.setField(locationPage, "service", locations);
		ReflectionTestUtils.setField(locationPage, "users", current);
		mvc = MockMvcBuilders.standaloneSetup(customerPage, locationPage).build();
	}

	/** The answers of the customer's call, then of the location's, for a role with these rights. */
	private String statuses(String... rights) throws Exception {
		when(current.currentUserHasPermission(anyString())).thenAnswer(call -> Arrays.asList(rights).contains(call.getArgument(0)));
		return mvc.perform(put("/customer/3/set-default")).andReturn().getResponse().getStatus() + " "
				+ mvc.perform(put("/location/3/set-default")).andReturn().getResponse().getStatus();
	}

	@Test
	@DisplayName("A cashier, or a role that only reads the customers, changes neither")
	void withoutTheRight() throws Exception {
		assertEquals("403 403", statuses("read:cashier-interface", "read:home", "read:admin-customers", "read:admin-general-setup"));
		verify(customers, never()).setAsDefault(any());
		verify(locations, never()).setAsDefault(any());
	}

	@Test
	@DisplayName("Each needs the right of its own page")
	void withTheRight() throws Exception {
		assertEquals("200 403", statuses("write:admin-customers"));
		assertEquals("403 200", statuses("read:admin-locations"));
	}
}
