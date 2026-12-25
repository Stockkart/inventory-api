package com.inventory.user.domain.repository;

import com.inventory.user.domain.model.EndedSession;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

/** Read by id (the token hash) only; written by {@code AuthService} on a Team-app sign-in. */
@Repository
public interface EndedSessionRepository extends MongoRepository<EndedSession, String> {}
