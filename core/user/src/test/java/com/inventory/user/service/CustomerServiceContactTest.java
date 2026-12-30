package com.inventory.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.metrics.MetricsWrapper;
import com.inventory.user.api.PurchaseCustomer;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.domain.repository.CustomerRepository;
import com.inventory.user.domain.repository.ShopCustomerRepository;
import com.inventory.user.mapper.CustomerMapperImpl;
import com.inventory.user.rest.dto.request.CreateCustomerRequest;
import com.inventory.user.rest.dto.response.CustomerDto;
import com.inventory.user.validation.CustomerValidator;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

/** A bill fills a customer's empty email or phone, never replaces a saved one, and says so. */
@ExtendWith(MockitoExtension.class)
class CustomerServiceContactTest {

  private static final String SHOP = "shop-1";
  private static final String PHONE = "9800000001";
  private static final String NEW_PHONE = "9800000002";
  private static final String GSTIN = "09AABCB5502G1Z1";

  @Mock private CustomerRepository customerRepository;
  @Mock private ShopCustomerRepository shopCustomerRepository;
  @Mock private MetricsWrapper metrics;
  @Mock private ShopPartySearch shopPartySearch;
  @Spy private CustomerMapperImpl customerMapper;
  @Spy private CustomerValidator customerValidator;
  @InjectMocks private CustomerService customerService;

  @BeforeEach
  void setUp() {
    lenient().when(customerRepository.save(any(Customer.class))).thenAnswer(i -> {
      Customer customer = i.getArgument(0);
      if (customer.getId() == null) {
        customer.setId("new");
      }
      return customer;
    });
  }

  @Test
  void aKnownPhoneKeepsItsSavedEmail() {
    Customer c1 = saved(PHONE, "old@x.in");

    assertEquals(new PurchaseCustomer("c1", true, false), bill(typed(PHONE, "new@x.in")));
    assertEquals("old@x.in", c1.getEmail());
  }

  @Test
  void aKnownPhoneFillsAnEmptyEmail() {
    Customer c1 = saved(PHONE, null);

    assertEquals(new PurchaseCustomer("c1", false, false), bill(typed(PHONE, " new@x.in ")));
    assertEquals("new@x.in", c1.getEmail());
  }

  @Test
  void anEmailAnotherCustomerHasIsNotFilled() {
    Customer c1 = saved(PHONE, null);
    when(customerRepository.existsByEmail("taken@x.in")).thenReturn(true);

    assertEquals(new PurchaseCustomer("c1", true, false), bill(typed(PHONE, "taken@x.in")));
    assertNull(c1.getEmail());
  }

  @Test
  void aNewPhoneWithAKnownEmailMakesANewCustomer() {
    Customer c1 = saved(PHONE, "a@x.in");
    when(customerRepository.existsByEmail("a@x.in")).thenReturn(true);

    assertEquals(new PurchaseCustomer("new", true, false), bill(typed(NEW_PHONE, "a@x.in")));

    ArgumentCaptor<Customer> created = ArgumentCaptor.forClass(Customer.class);
    verify(customerRepository).save(created.capture());
    assertEquals(NEW_PHONE, created.getValue().getPhone());
    assertNull(created.getValue().getEmail());
    assertEquals(PHONE, c1.getPhone());
  }

  @Test
  void aNewCustomerKeepsAnUnusedEmail() {
    assertEquals(new PurchaseCustomer("new", false, false), bill(typed(NEW_PHONE, "b@x.in")));

    ArgumentCaptor<Customer> created = ArgumentCaptor.forClass(Customer.class);
    verify(customerRepository).save(created.capture());
    assertEquals("b@x.in", created.getValue().getEmail());
  }

  @Test
  void aNewPhoneFillsTheEmailOwnersEmptyPhone() {
    Customer c1 = saved(null, "a@x.in");

    assertEquals(new PurchaseCustomer("c1", false, false), bill(typed(NEW_PHONE, "a@x.in")));
    assertEquals(NEW_PHONE, c1.getPhone());
  }

  @Test
  void aKnownGstinStillFindsTheBusiness() {
    Customer c1 = saved(PHONE, "old@x.in");
    c1.setGstin(GSTIN);
    when(customerRepository.findFirstByGstinOrderByCreatedAtAsc(GSTIN)).thenReturn(Optional.of(c1));
    CreateCustomerRequest request = typed(NEW_PHONE, "new@x.in");
    request.setGstin(GSTIN);

    assertEquals(new PurchaseCustomer("c1", true, true), bill(request));
    assertEquals(PHONE, c1.getPhone());
    assertEquals("old@x.in", c1.getEmail());
  }

  @Test
  void anEmailAloneStillFindsItsCustomer() {
    saved(PHONE, "a@x.in");

    assertEquals(new PurchaseCustomer("c1", false, false), bill(typed(null, "a@x.in")));
  }

  @Test
  void letterCaseIsNotAMismatch() {
    Customer c1 = saved(PHONE, "a@x.in");

    assertFalse(bill(typed(PHONE, " A@X.in ")).emailNotSaved());
    assertEquals("a@x.in", c1.getEmail());
  }

  @Test
  void aGivenCustomerIdFillsAnEmptyEmail() {
    Customer c1 = linked(saved(PHONE, null));

    assertEquals(new PurchaseCustomer("c1", false, false), billFor("c1", typed(PHONE, "new@x.in")));
    assertEquals("new@x.in", c1.getEmail());
    verify(customerRepository, times(1)).save(c1);
  }

  @Test
  void aGivenCustomerIdKeepsADifferentEmail() {
    Customer c1 = linked(saved(PHONE, "old@x.in"));

    assertEquals(new PurchaseCustomer("c1", true, false), billFor("c1", typed(PHONE, "new@x.in")));
    assertEquals("old@x.in", c1.getEmail());
    verify(customerRepository, never()).save(any());
  }

  @Test
  void aGivenCustomerIdWithNothingNewSavesNothing() {
    linked(saved(PHONE, "old@x.in"));

    assertEquals(new PurchaseCustomer("c1", false, false), billFor("c1", typed(PHONE, "old@x.in")));
    verify(customerRepository, never()).save(any());
  }

  @Test
  void aGivenCustomerIdAloneIsEnough() {
    linked(saved(PHONE, "old@x.in"));

    assertEquals(new PurchaseCustomer("c1", false, false), billFor("c1", null));
  }

  @Test
  void theWalkInPlaceholderIsNeverFilled() {
    Customer general = linked(saved(null, null));
    general.setIsGeneral(true);

    assertEquals(new PurchaseCustomer("c1", false, false), billFor("c1", typed(PHONE, "new@x.in")));
    assertNull(general.getEmail());
    assertNull(general.getPhone());
    verify(customerRepository, never()).save(any());
  }

  @Test
  void addingACustomerReportsAnUnsavedEmail() {
    saved(PHONE, "old@x.in");

    CustomerDto dto = customerService.createCustomerDto(SHOP, typed(PHONE, "new@x.in"));

    assertTrue(dto.getEmailNotSaved());
    assertNull(dto.getPhoneNotSaved());
    assertEquals("old@x.in", dto.getEmail());
  }

  private PurchaseCustomer bill(CreateCustomerRequest request) {
    return billFor(null, request);
  }

  private PurchaseCustomer billFor(String customerId, CreateCustomerRequest request) {
    return customerService.resolvePurchaseCustomer(SHOP, customerId, request);
  }

  /** A stored customer "c1", found by whichever of phone and email it has. */
  private Customer saved(String phone, String email) {
    Customer customer = new Customer();
    customer.setId("c1");
    customer.setName("Priya");
    customer.setPhone(phone);
    customer.setEmail(email);
    if (phone != null) {
      lenient().when(customerRepository.findFirstByPhoneOrderByCreatedAtAsc(phone)).thenReturn(Optional.of(customer));
    }
    if (email != null) {
      lenient().when(customerRepository.findFirstByEmailOrderByCreatedAtAsc(email)).thenReturn(Optional.of(customer));
    }
    return customer;
  }

  private Customer linked(Customer customer) {
    when(shopCustomerRepository.existsByShopIdAndCustomerId(SHOP, "c1")).thenReturn(true);
    when(customerRepository.findById("c1")).thenReturn(Optional.of(customer));
    return customer;
  }

  private static CreateCustomerRequest typed(String phone, String email) {
    CreateCustomerRequest request = new CreateCustomerRequest();
    request.setName("Priya");
    request.setPhone(phone);
    request.setEmail(email);
    return request;
  }
}
