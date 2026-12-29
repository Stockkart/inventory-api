package com.inventory.user.service.api;

import com.inventory.user.api.CustomerDirectory;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.rest.dto.request.CreateCustomerRequest;
import com.inventory.user.service.CustomerService;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class CustomerDirectoryImpl implements CustomerDirectory {

  private final CustomerService customerService;

  public CustomerDirectoryImpl(CustomerService customerService) {
    this.customerService = customerService;
  }

  @Override
  public Optional<Contact> findContact(String shopId, String customerId) {
    return customerService
        .getShopCustomerById(shopId, customerId)
        .filter(c -> !c.isGeneralCustomer())
        .map(c -> new Contact(c.getId(), c.getPhone()));
  }

  @Override
  public Optional<Match> findByPhone(String shopId, String phone) {
    return customerService
        .searchCustomerByPhone(phone, shopId)
        .filter(c -> !c.isGeneralCustomer())
        .map(CustomerDirectoryImpl::match);
  }

  @Override
  public Map<String, Match> findByPhones(String shopId, Collection<String> phones) {
    Map<String, Match> out = new HashMap<>();
    customerService.searchCustomersByPhones(phones, shopId).forEach((phone, c) -> out.put(phone, match(c)));
    return out;
  }

  @Override
  public Match findOrCreate(String shopId, String name, String phone) {
    CreateCustomerRequest request = new CreateCustomerRequest();
    request.setName(name);
    request.setPhone(phone);
    return match(customerService.findOrCreateCustomer(shopId, request));
  }

  private static Match match(Customer customer) {
    return new Match(customer.getId(), customer.getName());
  }
}
