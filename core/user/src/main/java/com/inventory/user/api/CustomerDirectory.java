package com.inventory.user.api;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Shop customers for other modules, which never read the {@code customers} collection themselves.
 * The implementation is {@code com.inventory.user.service.api.CustomerDirectoryImpl}.
 */
public interface CustomerDirectory {

  /** A customer of this shop's own: its id and name. */
  record Match(String id, String name) {}

  /** How to reach a customer; {@code phone} is as stored, null when they gave none. */
  record Contact(String id, String phone) {}

  /** The shop's customer with this id; empty when there is none or it is the General Customer. */
  Optional<Contact> findContact(String shopId, String customerId);

  /** The shop's customer with this phone number, if any. The shop's General Customer never matches. */
  Optional<Match> findByPhone(String shopId, String phone);

  /** {@link #findByPhone} for many phones at once, in one lookup: phone → customer; unknown phones are absent. */
  Map<String, Match> findByPhones(String shopId, Collection<String> phones);

  /**
   * The shop's customer for this name and phone: the existing one if the phone is known, otherwise
   * a new one, linked to the shop.
   */
  Match findOrCreate(String shopId, String name, String phone);
}
