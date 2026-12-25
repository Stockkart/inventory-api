package com.inventory.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import com.inventory.metrics.MetricsWrapper;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.domain.repository.CustomerRepository;
import com.inventory.user.domain.repository.ShopCustomerRepository;
import com.inventory.user.mapper.CustomerMapperImpl;
import com.inventory.user.rest.dto.request.CreateCustomerRequest;
import com.inventory.user.validation.CustomerValidator;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Two customers can hold the same phone, email, GSTIN, PAN or DL (the Customers page does not check).
 * A bill must then use the oldest one, not fail. Needs a real MongoDB: only it raises the error.
 *
 * <pre>
 *   docker run -d --rm --name stockkart-test-mongo -p 27018:27017 --tmpfs /data/db mongo:7
 *   mvn -pl core/user -am test -Dtest='CustomerServiceDuplicatesIT' -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dstockkart.test.mongo.uri=mongodb://localhost:27018
 * </pre>
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CustomerServiceDuplicatesIT {

  private static final String DB = "customer_duplicates_it";

  private static MongoClient client;
  private static MongoTemplate template;
  private static CustomerService service;

  @BeforeAll
  static void connect() {
    client = MongoClients.create(System.getProperty("stockkart.test.mongo.uri"));
    template = new MongoTemplate(client, DB);
    MongoRepositoryFactory repositories = new MongoRepositoryFactory(template);
    service = new CustomerService();
    ReflectionTestUtils.setField(service, "customerRepository", repositories.getRepository(CustomerRepository.class));
    ReflectionTestUtils.setField(service, "shopCustomerRepository", repositories.getRepository(ShopCustomerRepository.class));
    ReflectionTestUtils.setField(service, "customerMapper", new CustomerMapperImpl());
    ReflectionTestUtils.setField(service, "customerValidator", new CustomerValidator());
    ReflectionTestUtils.setField(service, "metrics", mock(MetricsWrapper.class));
  }

  @AfterAll
  static void close() {
    template.getDb().drop();
    client.close();
  }

  @BeforeEach
  void clean() {
    template.getDb().drop();
  }

  @Test
  void aSharedPhoneUsesTheOldestCustomer() {
    assertOldestIsUsed(Customer::setPhone, CreateCustomerRequest::setPhone, "9800000001");
  }

  @Test
  void aSharedEmailUsesTheOldestCustomer() {
    assertOldestIsUsed(Customer::setEmail, CreateCustomerRequest::setEmail, "a@x.in");
  }

  @Test
  void aSharedGstinUsesTheOldestCustomer() {
    assertOldestIsUsed(Customer::setGstin, CreateCustomerRequest::setGstin, "09AABCB5502G1Z1");
  }

  @Test
  void aSharedPanUsesTheOldestCustomer() {
    assertOldestIsUsed(Customer::setPan, CreateCustomerRequest::setPan, "AABCB5502G");
  }

  @Test
  void aSharedDrugLicenceUsesTheOldestCustomer() {
    assertOldestIsUsed(Customer::setDlNo, CreateCustomerRequest::setDlNo, "DL-20B/123");
  }

  @Test
  void aNewPhoneWithASharedEmailStillSaves() {
    save("newer", "2026-05-01T00:00:00Z", Customer::setEmail, "a@x.in", "9800000002");
    save("older", "2026-01-01T00:00:00Z", Customer::setEmail, "a@x.in", "9800000001");
    CreateCustomerRequest request = request(CreateCustomerRequest::setEmail, "a@x.in");
    request.setPhone("9800000003");

    Customer result = service.findOrCreateCustomer("shop-1", request);

    assertEquals("9800000003", result.getPhone());
    assertEquals(3, template.count(new Query(), Customer.class));
  }

  private static void assertOldestIsUsed(
      BiConsumer<Customer, String> saved, BiConsumer<CreateCustomerRequest, String> typed, String value) {
    save("newer", "2026-05-01T00:00:00Z", saved, value, null);
    save("older", "2026-01-01T00:00:00Z", saved, value, null);

    assertEquals("older", service.findOrCreateCustomer("shop-1", request(typed, value)).getId());
  }

  private static void save(
      String id, String createdAt, BiConsumer<Customer, String> field, String value, String phone) {
    Customer customer = new Customer();
    customer.setId(id);
    customer.setName(id);
    customer.setPhone(phone);
    customer.setCreatedAt(Instant.parse(createdAt));
    field.accept(customer, value);
    template.save(customer);
  }

  private static CreateCustomerRequest request(BiConsumer<CreateCustomerRequest, String> field, String value) {
    CreateCustomerRequest request = new CreateCustomerRequest();
    request.setName("Priya");
    field.accept(request, value);
    return request;
  }
}
