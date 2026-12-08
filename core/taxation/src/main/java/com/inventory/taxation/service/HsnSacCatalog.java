package com.inventory.taxation.service;

import com.inventory.common.gst.HsnDirectory;
import com.inventory.common.util.HsnCodes;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Official HSN/SAC descriptions from {@code classpath:hsn/hsn-sac-master.json}.
 *
 * <p>The same list says which codes exist at all: a product's HSN must be one of its 4, 6 or 8
 * digit entries ({@link #isKnown}), because the portal rejects a return filed under any other.
 */
@Component
@Slf4j
public class HsnSacCatalog implements HsnDirectory {

  static final String CLASSPATH_RESOURCE = "classpath:hsn/hsn-sac-master.json";

  private final Map<String, String> byCode;

  @Autowired
  public HsnSacCatalog(ObjectMapper objectMapper, ResourceLoader resourceLoader) {
    this(load(objectMapper, resourceLoader.getResource(CLASSPATH_RESOURCE)));
  }

  HsnSacCatalog(Map<String, String> byCode) {
    this.byCode = Map.copyOf(byCode);
  }

  /** The description of the code or, when it is not listed, of its nearest listed parent. */
  public Optional<String> descriptionFor(String hsnOrSac) {
    return HsnCodes.mostSpecific(hsnOrSac, byCode::get, 2);
  }

  /**
   * Only a code of a shape a return accepts counts, so the few five- and seven-digit rows in the
   * GSTN file never make a code known; and there is no parent fallback, since the portal checks
   * the code itself.
   */
  @Override
  public boolean isKnown(String code) {
    return HsnCodes.isValid(code) && byCode.containsKey(code);
  }

  /** The description of exactly this code; empty when it is not {@linkplain #isKnown known}. */
  public Optional<String> exactDescriptionFor(String code) {
    return isKnown(code) ? Optional.ofNullable(byCode.get(code)) : Optional.empty();
  }

  private static Map<String, String> load(ObjectMapper objectMapper, Resource resource) {
    if (resource == null || !resource.exists()) {
      throw new IllegalStateException("Missing HSN/SAC master: " + CLASSPATH_RESOURCE);
    }
    try (InputStream in = resource.getInputStream()) {
      Map<String, String> loaded = objectMapper.readValue(in, new TypeReference<LinkedHashMap<String, String>>() {});
      log.info("Loaded {} HSN/SAC descriptions from {}", loaded.size(), CLASSPATH_RESOURCE);
      return loaded;
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to load " + CLASSPATH_RESOURCE, e);
    }
  }
}
