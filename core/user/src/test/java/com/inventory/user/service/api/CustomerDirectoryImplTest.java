package com.inventory.user.service.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.user.api.CustomerDirectory.Contact;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.service.CustomerService;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CustomerDirectoryImplTest {

  private final CustomerService service = mock(CustomerService.class);
  private final CustomerDirectoryImpl directory = new CustomerDirectoryImpl(service);

  @Test
  void theGeneralCustomerIsNobody() {
    Customer asha = new Customer();
    asha.setId("c1");
    asha.setPhone("9876543210");
    Customer general = mock(Customer.class);
    when(general.isGeneralCustomer()).thenReturn(true);
    when(service.getCustomerById("c1")).thenReturn(Optional.of(asha));
    when(service.getCustomerById("general")).thenReturn(Optional.of(general));
    when(service.getCustomerById(null)).thenReturn(Optional.empty());

    assertEquals(Optional.of(new Contact("c1", "9876543210")), directory.findContact("c1"));
    assertTrue(directory.findContact("general").isEmpty());
    assertTrue(directory.findContact(null).isEmpty());
  }
}
