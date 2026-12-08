package com.inventory.user.domain.repository;

import com.inventory.user.domain.model.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerUserRepository extends MongoRepository<BrokerUser, String> {

  Optional<BrokerUser> findByEmail(String email);

  Optional<BrokerUser> findByInviteTokenHash(String inviteTokenHash);

  Optional<BrokerUser> findByResetTokenHash(String resetTokenHash);

  List<BrokerUser> findByParentBrokerId(String parentBrokerId);

  /** Every descendant of the broker, at any depth. */
  List<BrokerUser> findByAncestorIdsContaining(String brokerId);

  List<BrokerUser> findByStatus(BrokerStatus status);
}
