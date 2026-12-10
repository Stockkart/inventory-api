package com.inventory.user.service.api;

import com.inventory.user.api.VendorDirectory;
import com.inventory.user.domain.model.Vendor;
import com.inventory.user.domain.repository.VendorRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** {@link VendorDirectory} over the vendor repository: one read per call. */
@Service
public class VendorDirectoryImpl implements VendorDirectory {

  private final VendorRepository vendorRepository;

  public VendorDirectoryImpl(VendorRepository vendorRepository) {
    this.vendorRepository = vendorRepository;
  }

  @Override
  public Map<String, String> namesOf(Collection<String> vendorIds) {
    if (vendorIds == null || vendorIds.isEmpty()) {
      return Map.of();
    }
    Set<String> ids = new LinkedHashSet<>();
    for (String id : vendorIds) {
      if (StringUtils.hasText(id)) {
        ids.add(id);
      }
    }
    Map<String, String> names = new HashMap<>();
    if (ids.isEmpty()) {
      return names;
    }
    for (Vendor vendor : vendorRepository.findAllById(ids)) {
      String name = StringUtils.hasText(vendor.getName()) ? vendor.getName() : vendor.getCompanyName();
      if (StringUtils.hasText(name)) {
        names.put(vendor.getId(), name.trim());
      }
    }
    return names;
  }
}
