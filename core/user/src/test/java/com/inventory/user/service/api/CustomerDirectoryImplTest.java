package com.inventory.user.service.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.user.api.CustomerDirectory.Contact;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.domain.repository.CustomerRepository;
import com.inventory.user.domain.repository.ShopCustomerRepository;
import com.inventory.user.service.CustomerService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class CustomerDirectoryImplTest {

  private final CustomerRepository customers = mock(CustomerRepository.class);
  private final ShopCustomerRepository links = mock(ShopCustomerRepository.class);
  private final CustomerService service = new CustomerService();
  private final CustomerDirectoryImpl directory = new CustomerDirectoryImpl(service);

  @Test
  void findsOnlyThisShopsNamedCustomers() {
    ReflectionTestUtils.setField(service, "customerRepository", customers);
    ReflectionTestUtils.setField(service, "shopCustomerRepository", links);
    Customer asha = new Customer();
    asha.setId("c1");
    asha.setPhone("9876543210");
    Customer general = mock(Customer.class);
    when(general.getId()).thenReturn("general");
    when(general.isGeneralCustomer()).thenReturn(true);
    when(customers.findById("c1")).thenReturn(Optional.of(asha));
    when(customers.findById("general")).thenReturn(Optional.of(general));
    when(links.existsByShopIdAndCustomerId("shop-1", "c1")).thenReturn(true);
    when(links.existsByShopIdAndCustomerId("shop-1", "general")).thenReturn(true);

    assertEquals(Optional.of(new Contact("c1", "9876543210")), directory.findContact("shop-1", "c1"));
    assertTrue(directory.findContact("shop-2", "c1").isEmpty());
    assertTrue(directory.findContact("shop-1", "general").isEmpty());
    assertTrue(directory.findContact("shop-1", null).isEmpty());
  }
}
