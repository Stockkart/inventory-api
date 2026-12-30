package com.inventory.user.service;

import com.inventory.user.api.PurchaseCustomer;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.domain.model.ShopCustomer;
import com.inventory.user.domain.model.enums.CustomerPartyType;
import com.inventory.user.domain.repository.CustomerRepository;
import com.inventory.user.domain.repository.ShopCustomerRepository;
import com.inventory.user.mapper.CustomerMapper;
import com.inventory.user.rest.dto.request.CreateCustomerRequest;
import com.inventory.user.rest.dto.request.UpdateCustomerRequest;
import com.inventory.user.rest.dto.response.CustomerDto;
import com.inventory.user.rest.dto.response.CustomerListResponse;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.gst.Gstin;
import com.inventory.common.gst.GstinDirectory;
import com.inventory.common.gst.PostalAddress;
import com.inventory.user.utils.TextUtils;
import com.inventory.user.validation.CustomerValidator;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.user.utils.constants.UserMetricsConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Slf4j
@Transactional
public class CustomerService {

  public static final String GENERAL_CUSTOMER_NAME = "General Customer";

  /** User-facing label when no named customer is on the bill. */
  public static final String GUEST_CUSTOMER_DISPLAY_NAME = "Guest";

  @Autowired
  private CustomerRepository customerRepository;

  @Autowired
  private ShopCustomerRepository shopCustomerRepository;

  @Autowired
  private CustomerMapper customerMapper;

  @Autowired
  private CustomerValidator customerValidator;

  @Autowired
  private MetricsWrapper metrics;

  /** Absent when the taxation module is not on the classpath; customers then stay unverified. */
  @Autowired
  private ShopPartySearch shopPartySearch;

  @Autowired(required = false)
  private GstinDirectory gstinDirectory;

  public CustomerDto createCustomerDto(String shopId, CreateCustomerRequest request) {
    Customer customer = findOrCreateCustomer(shopId, request);
    CustomerDto dto = customerMapper.toDto(customer);
    PurchaseCustomer contact = purchaseCustomer(request, customer);
    dto.setEmailNotSaved(contact.emailNotSaved() ? true : null);
    dto.setPhoneNotSaved(contact.phoneNotSaved() ? true : null);
    metrics.record(
        UserMetricsConstants.CUSTOMERS_TOTAL,
        1,
        "module",
        UserMetricsConstants.MODULE,
        "operation",
        "create");
    return dto;
  }

  @Transactional(readOnly = true)
  public CustomerDto searchCustomer(String shopId, String phone, String email) {
    customerValidator.validateShopId(shopId);
    customerValidator.validateCustomerSearchParams(phone, email);

    String normalizedPhone = TextUtils.trimToNull(phone);
    String normalizedEmail = TextUtils.trimToNull(email);
    boolean searchByPhone = StringUtils.hasText(normalizedPhone);
    String searchValue = searchByPhone ? normalizedPhone : normalizedEmail;

    Customer customer = (searchByPhone
        ? searchCustomerByPhone(normalizedPhone, shopId)
        : searchCustomerByEmail(normalizedEmail, shopId))
        .filter(c -> !c.isGeneralCustomer())
        .orElseThrow(() -> new ResourceNotFoundException(
            "Customer",
            searchByPhone ? "phone" : "email",
            "No customer found with " + (searchByPhone ? "phone " : "email ") + searchValue + " for shop " + shopId));

    return customerMapper.toDto(customer);
  }

  /**
   * Create or reuse a unique customer (requires phone/email/GSTIN/PAN/DL). A reused customer's empty
   * email or phone is filled; a saved one is never replaced.
   */
  public Customer findOrCreateCustomer(String shopId, CreateCustomerRequest request) {
    customerValidator.validateShopId(shopId);
    customerValidator.validateCreateRequest(request);

    Customer customer = findByUniqueKeys(request).orElse(null);

    if (customer != null && customer.isGeneralCustomer()) {
      customer = null;
    }

    if (customer == null) {
      customer = customerMapper.toCustomer(request);
      if (customer.getEmail() != null && customerRepository.existsByEmail(customer.getEmail())) {
        customer.setEmail(null);
      }
      verifyGstin(customer);
      customer = customerRepository.save(customer);
      log.info("Created new customer with ID: {}", customer.getId());
    } else {
      updateExistingCustomerFromCreateRequest(request, customer);
    }

    linkCustomerToShopIfNeeded(shopId, customer.getId());
    return customer;
  }

  /**
   * Resolve customer for cart / quotation / estimate.
   * Prefer an explicit shop-linked {@code customerId}; otherwise find-or-create by unique keys;
   * otherwise attach the shop General Customer placeholder.
   */
  public PurchaseCustomer resolvePurchaseCustomer(
      String shopId,
      String customerId,
      CreateCustomerRequest identity) {
    customerValidator.validateShopId(shopId);

    if (StringUtils.hasText(customerId)) {
      String id = customerId.trim();
      if (shopCustomerRepository.existsByShopIdAndCustomerId(shopId, id)) {
        Optional<Customer> existing = customerRepository.findById(id);
        if (existing.isPresent()) {
          Customer customer = existing.get();
          if (fillEmptyContact(identity, customer)) {
            customer.setUpdatedAt(Instant.now());
            customerRepository.save(customer);
          }
          return purchaseCustomer(identity, customer);
        }
      }
    }

    boolean hasUnique =
        identity != null
            && CustomerValidator.hasUniqueIdentifier(
                identity.getPhone(),
                identity.getEmail(),
                identity.getGstin(),
                identity.getPan(),
                identity.getDlNo());

    if (hasUnique) {
      if (!StringUtils.hasText(identity.getName())) {
        identity.setName("Customer");
      }
      CustomerPartyType partyType =
          identity.getPartyType() != null ? identity.getPartyType() : CustomerPartyType.CONSUMER;
      if (partyType != CustomerPartyType.CONSUMER
          && !CustomerValidator.hasUniqueIdentifier(
              identity.getPhone(),
              identity.getEmail(),
              identity.getGstin(),
              identity.getPan(),
              identity.getDlNo())) {
        throw new ValidationException(
            "Retailer, distributor, and wholesaler customers require phone, email, GSTIN, PAN, or DL");
      }
      identity.setPartyType(partyType);
      return purchaseCustomer(identity, findOrCreateCustomer(shopId, identity));
    }

    return purchaseCustomer(identity, getOrCreateGeneralCustomer(shopId));
  }

  /** One General Customer placeholder per shop for name/address-only (and empty) buyers. */
  public Customer getOrCreateGeneralCustomer(String shopId) {
    customerValidator.validateShopId(shopId);

    List<String> shopCustomerIds = shopCustomerRepository.findByShopId(shopId).stream()
        .map(ShopCustomer::getCustomerId)
        .toList();
    if (!shopCustomerIds.isEmpty()) {
      for (Customer c : customerRepository.findAllById(shopCustomerIds)) {
        if (c.isGeneralCustomer()) {
          return c;
        }
      }
    }

    Customer general = new Customer();
    general.setName(GENERAL_CUSTOMER_NAME);
    general.setPartyType(CustomerPartyType.CONSUMER);
    general.setIsGeneral(true);
    Instant now = Instant.now();
    general.setCreatedAt(now);
    general.setUpdatedAt(now);
    general = customerRepository.save(general);
    linkCustomerToShopIfNeeded(shopId, general.getId());
    log.info("Created general customer {} for shop {}", general.getId(), shopId);
    return general;
  }

  private Optional<Customer> findByUniqueKeys(CreateCustomerRequest request) {
    String phone = TextUtils.trimToNull(request.getPhone());
    String email = TextUtils.trimToNull(request.getEmail());
    String gstin = TextUtils.trimToNull(Gstin.normalize(request.getGstin()));
    String pan = TextUtils.trimToNull(request.getPan());
    String dlNo = TextUtils.trimToNull(request.getDlNo());

    if (StringUtils.hasText(phone)) {
      Optional<Customer> byPhone = customerRepository.findFirstByPhoneOrderByCreatedAtAsc(phone);
      if (byPhone.isPresent()) {
        return byPhone;
      }
    }
    if (StringUtils.hasText(email)) {
      Optional<Customer> byEmail = customerRepository.findFirstByEmailOrderByCreatedAtAsc(email);
      // a new phone is a new customer, unless the email's owner has no phone yet
      if (byEmail.isPresent() && (phone == null || !StringUtils.hasText(byEmail.get().getPhone()))) {
        return byEmail;
      }
    }
    if (StringUtils.hasText(gstin)) {
      Optional<Customer> byGstin = customerRepository.findFirstByGstinOrderByCreatedAtAsc(gstin);
      if (byGstin.isPresent()) {
        return byGstin;
      }
    }
    if (StringUtils.hasText(pan)) {
      Optional<Customer> byPan = customerRepository.findFirstByPanOrderByCreatedAtAsc(pan);
      if (byPan.isPresent()) {
        return byPan;
      }
    }
    if (StringUtils.hasText(dlNo)) {
      return customerRepository.findFirstByDlNoOrderByCreatedAtAsc(dlNo);
    }
    return Optional.empty();
  }

  private void updateExistingCustomerFromCreateRequest(CreateCustomerRequest request, Customer customer) {
    String before = customer.getGstin();
    customerMapper.applyCreateRequest(request, customer);
    fillEmptyContact(request, customer);
    if (!Objects.equals(before, customer.getGstin())) {
      verifyGstin(customer);
    }
    customerRepository.save(customer);
    log.info("Updated customer with ID: {}", customer.getId());
  }

  /**
   * Fills an empty email or phone from the request, unless another customer has that value.
   *
   * @return true when something was filled
   */
  private boolean fillEmptyContact(CreateCustomerRequest request, Customer customer) {
    if (request == null || customer.isGeneralCustomer()) {
      return false;
    }
    boolean filled = false;
    String email = TextUtils.trimToNull(request.getEmail());
    if (email != null && !StringUtils.hasText(customer.getEmail()) && !customerRepository.existsByEmail(email)) {
      customer.setEmail(email);
      filled = true;
    }
    String phone = TextUtils.trimToNull(request.getPhone());
    if (phone != null && !StringUtils.hasText(customer.getPhone()) && !customerRepository.existsByPhone(phone)) {
      customer.setPhone(phone);
      filled = true;
    }
    return filled;
  }

  /** The billed customer, with what was typed compared to what is saved. */
  private static PurchaseCustomer purchaseCustomer(CreateCustomerRequest request, Customer customer) {
    if (request == null || customer.isGeneralCustomer()) {
      return new PurchaseCustomer(customer.getId(), false, false);
    }
    String email = TextUtils.trimToNull(request.getEmail());
    String phone = TextUtils.trimToNull(request.getPhone());
    return new PurchaseCustomer(
        customer.getId(),
        email != null && !email.equalsIgnoreCase(TextUtils.trimToNull(customer.getEmail())),
        phone != null && !phone.equals(TextUtils.trimToNull(customer.getPhone())));
  }

  private void linkCustomerToShopIfNeeded(String shopId, String customerId) {
    if (!shopCustomerRepository.existsByShopIdAndCustomerId(shopId, customerId)) {
      ShopCustomer shopCustomer = customerMapper.toShopCustomer(shopId, customerId);
      shopCustomerRepository.save(shopCustomer);
      log.info("Linked customer {} to shop {}", customerId, shopId);
    }
  }

  @Transactional(readOnly = true)
  public Optional<Customer> getCustomerById(String customerId) {
    if (!StringUtils.hasText(customerId)) {
      return Optional.empty();
    }
    return customerRepository.findById(customerId.trim());
  }

  /**
   * Customers for many ids in one query (list screens), keyed by id. Blank ids are ignored; ids with
   * no customer are absent from the map.
   */
  @Transactional(readOnly = true)
  public Map<String, Customer> getCustomersByIds(Collection<String> customerIds) {
    if (customerIds == null || customerIds.isEmpty()) {
      return Map.of();
    }
    Set<String> ids = new LinkedHashSet<>();
    for (String id : customerIds) {
      if (StringUtils.hasText(id)) {
        ids.add(id.trim());
      }
    }
    if (ids.isEmpty()) {
      return Map.of();
    }
    Map<String, Customer> byId = new HashMap<>();
    for (Customer c : customerRepository.findAllById(ids)) {
      byId.put(c.getId(), c);
    }
    return byId;
  }

  @Transactional(readOnly = true)
  public Optional<Customer> searchCustomerByPhone(String phone, String shopId) {
    return customerRepository.findFirstByPhoneOrderByCreatedAtAsc(phone.trim())
        .filter(c -> !c.isGeneralCustomer())
        .filter(c -> shopCustomerRepository.existsByShopIdAndCustomerId(shopId, c.getId()));
  }

  /** Phone → the shop's customer with that phone, for many phones in two queries (not one per phone). */
  @Transactional(readOnly = true)
  public Map<String, Customer> searchCustomersByPhones(Collection<String> phones, String shopId) {
    List<String> trimmed = phones.stream().filter(StringUtils::hasText).map(String::trim).distinct().toList();
    if (trimmed.isEmpty()) {
      return Map.of();
    }
    List<Customer> found =
        customerRepository.findByPhoneIn(trimmed).stream().filter(c -> !c.isGeneralCustomer()).toList();
    Set<String> linked =
        shopCustomerRepository
            .findByShopIdAndCustomerIdIn(shopId, found.stream().map(Customer::getId).toList())
            .stream()
            .map(ShopCustomer::getCustomerId)
            .collect(Collectors.toSet());
    Map<String, Customer> out = new HashMap<>();
    for (Customer c : found) {
      if (linked.contains(c.getId())) {
        out.putIfAbsent(c.getPhone(), c);
      }
    }
    return out;
  }

  @Transactional(readOnly = true)
  public Optional<Customer> searchCustomerByEmail(String email, String shopId) {
    return customerRepository.findFirstByEmailOrderByCreatedAtAsc(email.trim())
        .filter(c -> !c.isGeneralCustomer())
        .filter(c -> shopCustomerRepository.existsByShopIdAndCustomerId(shopId, c.getId()));
  }

  @Transactional(readOnly = true)
  public CustomerListResponse listCustomers(String shopId, Integer page, Integer limit, String q) {
    customerValidator.validateShopId(shopId);
    customerValidator.validateListParams(page, limit);
    int pageNum = (page != null && page >= 0) ? page : 0;
    int pageSize = (limit != null && limit > 0 && limit <= 100) ? limit : 20;
    return getCustomers(shopId, pageNum, pageSize, q);
  }

  @Transactional(readOnly = true)
  public CustomerListResponse getCustomers(String shopId, int page, int limit, String query) {
    Pageable pageable = PageRequest.of(page, limit, Sort.by(Sort.Direction.DESC, "createdAt"));

    if (StringUtils.hasText(query)) {
      return getCustomersByQuery(shopId, page, limit, query.trim(), pageable);
    }

    Page<ShopCustomer> shopCustomerPage =
        shopCustomerRepository.findByShopIdOrderByCreatedAtDesc(shopId, pageable);
    List<String> customerIds = shopCustomerPage.getContent().stream()
        .map(ShopCustomer::getCustomerId)
        .toList();
    if (customerIds.isEmpty()) {
      return new CustomerListResponse(List.of(), page, limit, 0, 0);
    }
    List<Customer> customers = customerRepository.findAllById(customerIds).stream()
        .filter(c -> !c.isGeneralCustomer())
        .toList();
    // Page totals may include general — re-filter content only for list UX
    List<CustomerDto> dtos = customers.stream().map(customerMapper::toDto).toList();
    return new CustomerListResponse(
        dtos,
        shopCustomerPage.getNumber(),
        shopCustomerPage.getSize(),
        shopCustomerPage.getTotalElements(),
        shopCustomerPage.getTotalPages());
  }

  private CustomerListResponse getCustomersByQuery(
      String shopId, int page, int limit, String query, Pageable pageable) {
    // matched, ordered and paged in MongoDB over this shop's customers only
    ShopPartySearch.CustomerPage found = shopPartySearch.customersMatching(shopId, query, page, limit);
    if (found.total() == 0) {
      return new CustomerListResponse(List.of(), page, limit, 0, 0);
    }
    int totalPages = (int) Math.ceil((double) found.total() / limit);
    List<CustomerDto> dtos = found.customers().stream().map(customerMapper::toDto).toList();
    return new CustomerListResponse(dtos, page, limit, found.total(), totalPages);
  }

  public CustomerDto updateCustomer(String customerId, String shopId, UpdateCustomerRequest request) {
    customerValidator.validateShopId(shopId);
    customerValidator.validateCustomerId(customerId);
    customerValidator.validateUpdateRequest(request);

    if (!shopCustomerRepository.existsByShopIdAndCustomerId(shopId, customerId)) {
      throw new ResourceNotFoundException("Customer", "id", "Customer not found or not linked to your shop");
    }
    Customer customer = customerRepository.findById(customerId)
        .orElseThrow(() -> new ResourceNotFoundException("Customer", "id", customerId));

    if (customer.isGeneralCustomer()) {
      throw new ValidationException("The general customer placeholder cannot be edited");
    }

    String gstinBefore = customer.getGstin();
    customerMapper.applyUpdate(request, customer);
    if (!Objects.equals(gstinBefore, customer.getGstin())) {
      verifyGstin(customer);
    }

    boolean stillHasUnique =
        CustomerValidator.hasUniqueIdentifier(
            customer.getPhone(),
            customer.getEmail(),
            customer.getGstin(),
            customer.getPan(),
            customer.getDlNo());
    if (!stillHasUnique) {
      throw new ValidationException(
          "A unique customer must keep at least one of phone, email, GSTIN, PAN, or DL");
    }
    CustomerPartyType partyType = customer.resolvedPartyType();
    if (partyType != CustomerPartyType.CONSUMER && !stillHasUnique) {
      throw new ValidationException(
          "Retailer, distributor, and wholesaler customers require phone, email, GSTIN, PAN, or DL");
    }

    customer = customerRepository.save(customer);
    log.info("Updated customer with ID: {}", customer.getId());
    metrics.record(
        UserMetricsConstants.CUSTOMERS_TOTAL,
        1,
        "module",
        UserMetricsConstants.MODULE,
        "operation",
        "update");
    return customerMapper.toDto(customer);
  }

  /** Shop-scoped customer ids whose name, phone, email, GST, PAN, or DL match {@code query}. */
  @Transactional(readOnly = true)
  public List<String> findShopCustomerIdsMatchingQuery(String shopId, String query) {
    if (!StringUtils.hasText(query)) {
      return List.of();
    }
    return shopPartySearch.customerIdsMatching(shopId, query.trim(), false);
  }

  /**
   * Shop-scoped customer ids matching {@code query}, the walk-in placeholder included (what the
   * bill-history customer filter has always matched).
   */
  @Transactional(readOnly = true)
  public List<String> findShopCustomerIdsMatchingQueryIncludingGeneral(String shopId, String query) {
    if (!StringUtils.hasText(query)) {
      return List.of();
    }
    return shopPartySearch.customerIdsMatching(shopId, query.trim(), true);
  }

  /**
   * Records what the GST network says about the customer's GSTIN, when a registry is wired and the
   * GSTIN is valid. Never blocks the save: an unreachable network leaves the customer unverified.
   */
  private void verifyGstin(Customer customer) {
    customer.setGstinVerifiedAt(null);
    customer.setGstinStatus(null);
    if (gstinDirectory == null || !Gstin.isValid(customer.getGstin())) {
      return;
    }
    try {
      gstinDirectory.lookup(customer.getGstin()).ifPresent(reg -> {
        customer.setGstinVerifiedAt(reg.lastCheckedAt() != null ? reg.lastCheckedAt() : Instant.now());
        customer.setGstinStatus(reg.status());
        // the registry knows the state better than a typed address does
        if (StringUtils.hasText(reg.stateCode())) {
          PostalAddress address =
              customer.getPostalAddress() == null ? new PostalAddress() : customer.getPostalAddress();
          if (!address.hasState()) {
            address.setStateCode(reg.stateCode());
            customer.setPostalAddress(address);
          }
        }
      });
    } catch (RuntimeException e) {
      log.warn("GSTIN verification skipped for customer {}: {}", customer.getName(), e.getMessage());
    }
  }
}
