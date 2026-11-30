package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.service.CustomerService;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.support.TestModes;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;

/**
 * 3.6.0, pos.customer-selection.enabled: a price call (POST /price-calculate, /cart-calculate) only reads, so with the
 * selection off it ignores the customer it names and prices for the default one (nothing to refuse; the save refuses
 * another customer, CustomerSelectionSaleTest). On: the customer named, as before.
 */
class CustomerSelectionPricingTest {

	private final Customer passenger = new Customer();
	private final Customer customer = new Customer();
	/** The customer each pricing call was made for, in order. */
	private final List<Customer> pricedFor = new ArrayList<>();
	private PromotionEngineFixture fixture;

	@BeforeEach
	void setUp() throws Exception {
		passenger.setId(1L);
		customer.setId(5L);
		fixture = new PromotionEngineFixture();
		fixture.item(10L, null, 10.0);
		fixture.inject("customerService", new CustomerService() {
			@Override
			public Customer getDefaultCustomer() {
				return passenger;
			}
		});
		fixture.inject("customerRepository", proxy(CustomerRepository.class, (m, a) ->
				"findById".equals(m) ? (Long.valueOf(5L).equals(a[0]) ? Optional.of(customer) : Optional.empty())
						: UNHANDLED));
		fixture.inject("pricingService", new PricingService() {
			@Override
			public PricingResult calculateItemPrice(Item item, Customer c, BigDecimal quantity, String center) {
				pricedFor.add(c);
				PricingResult r = new PricingResult();
				r.setPriceIncludesVat(false);
				r.setUnitPrice(item.getUnitPrice());
				r.setSource("BASE_PRICE");
				return r;
			}
		});
	}

	private void selection(String value) throws Exception {
		MockEnvironment env = new MockEnvironment();
		if (value != null) {
			env.setProperty("pos.customer-selection.enabled", value);
		}
		fixture.inject("applicationModeService", TestModes.of(env));
	}

	private void priceBoth(Long customerId) {
		fixture.engine.calculateItemPrice(10L, BigDecimal.ONE, customerId, Collections.emptyList());
		CartCalculateRequestDTO.CartItemDTO line = new CartCalculateRequestDTO.CartItemDTO();
		line.setItemId(10L);
		line.setQuantity(BigDecimal.ONE);
		fixture.engine.calculateCartPromotion(10.0, Collections.singletonList(line), Collections.emptyList(), customerId);
	}

	@Test
	@DisplayName("Off: the item and the cart are priced for the default customer, whatever customer the call names")
	void offPricesForTheDefault() throws Exception {
		selection(null);
		priceBoth(5L);
		assertEquals(false, pricedFor.isEmpty());
		for (Customer c : pricedFor) {
			assertSame(passenger, c);
		}
	}

	@Test
	@DisplayName("On: priced for the customer named (the default one when none)")
	void onPricesForTheCustomer() throws Exception {
		selection("true");
		priceBoth(5L);
		assertEquals(false, pricedFor.isEmpty());
		for (Customer c : pricedFor) {
			assertSame(customer, c);
		}
		pricedFor.clear();
		priceBoth(null);
		for (Customer c : pricedFor) {
			assertSame(passenger, c);
		}
	}
}
