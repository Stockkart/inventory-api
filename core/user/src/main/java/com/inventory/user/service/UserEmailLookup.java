package com.inventory.user.service;

import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.repository.UserAccountRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Collation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Finds a user by e-mail: exact match first, then a case-insensitive one (served by the
 * owner-created {@code email_ci} index). The fallback is used only when it is unambiguous.
 */
@Component
@Slf4j
public class UserEmailLookup {

  @Autowired
  private UserAccountRepository userAccountRepository;

  @Autowired
  private MongoTemplate mongoTemplate;

  /** The account for this e-mail; empty when none, or when only case-variant duplicates exist. */
  public Optional<UserAccount> find(String email) {
    if (email == null || email.isBlank()) {
      return Optional.empty();
    }
    String trimmed = email.trim();
    Optional<UserAccount> exact = userAccountRepository.findByEmail(trimmed);
    if (exact.isPresent()) {
      return exact;
    }
    List<UserAccount> matches = caseInsensitive(trimmed);
    if (matches.size() == 1) {
      return Optional.of(matches.get(0));
    }
    if (matches.size() > 1) {
      log.warn("Case-variant duplicate user accounts exist for a login e-mail; not resolving one");
    }
    return Optional.empty();
  }

  /** True when the e-mail is taken, including by several case variants. */
  public boolean exists(String email) {
    if (email == null || email.isBlank()) {
      return false;
    }
    String trimmed = email.trim();
    return userAccountRepository.findByEmail(trimmed).isPresent()
        || !caseInsensitive(trimmed).isEmpty();
  }

  private List<UserAccount> caseInsensitive(String email) {
    Query query = Query.query(Criteria.where("email").is(email))
        .collation(Collation.of("en").strength(Collation.ComparisonLevel.secondary()))
        .limit(2);
    return mongoTemplate.find(query, UserAccount.class);
  }
}
