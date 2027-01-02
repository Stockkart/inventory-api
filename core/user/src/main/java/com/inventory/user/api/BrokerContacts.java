package com.inventory.user.api;

import java.util.Collection;
import java.util.List;

/**
 * Who a broker is, for admin lists owned by other modules (the broker course progress page). Carries
 * the sign-in email, so use it only behind the admin session; it holds no KYC or bank data.
 */
public interface BrokerContacts {

  /** The brokers that exist among {@code brokerIds}, in no particular order; unknown ids are left out. */
  List<BrokerContact> findByIds(Collection<String> brokerIds);

  record BrokerContact(String brokerId, String name, String email, BrokerStatus status) {}
}
