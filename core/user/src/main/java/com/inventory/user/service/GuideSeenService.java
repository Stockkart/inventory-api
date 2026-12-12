package com.inventory.user.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.domain.model.UserAccount;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Remembers which page tours and checklists a user has finished or dismissed (guided-tour R4).
 *
 * <p>One conditional {@code findAndModify} on {@code users} per call: it adds the id to {@code
 * seenGuides} only, so the user's sessions ({@code tokens}) and everything else on the account are
 * never written. A whole-document save here could drop a session issued in between.
 *
 * <p>The update bypasses the repository save events, so the write evicts {@link AuthCache} for the
 * user itself ({@code AuthCacheEvictionListener} does not see {@code findAndModify}); otherwise
 * {@code GET /auth/me} would answer the old list for up to the cache's lifetime.
 */
@Service
public class GuideSeenService {

  /** Lower-case letters, digits, dots and hyphens; e.g. {@code scan-sell}, {@code get-started.<shopId>}. */
  static final Pattern GUIDE_ID = Pattern.compile("^[a-z0-9][a-z0-9.-]{0,63}$");

  /** Most ids one account keeps; the next new id is refused. */
  static final int MAX_SEEN_GUIDES = 50;

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired(required = false)
  private AuthCache authCache;

  /**
   * Adds {@code guideId} to the list of the account {@code userId}; a second call with the same id
   * changes nothing.
   *
   * @param userId the caller, taken from the session by the controller and never from the request
   * @return the account's full list after the call
   * @throws ValidationException when the id is not a guide id, or the account already holds {@link
   *     #MAX_SEEN_GUIDES} other ids
   * @throws AuthenticationException when there is no such account
   */
  public List<String> markSeen(String userId, String guideId) {
    if (!StringUtils.hasText(userId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated");
    }
    if (guideId == null || !GUIDE_ID.matcher(guideId).matches()) {
      throw new ValidationException("Guide id is not valid");
    }
    // Already listed, or room for one more: the cap holds even when two calls race.
    Query room = Query.query(Criteria.where("_id").is(userId)
        .orOperator(
            Criteria.where("seenGuides").is(guideId),
            Criteria.where("seenGuides." + (MAX_SEEN_GUIDES - 1)).exists(false)));
    room.fields().include("seenGuides");
    UserAccount updated = mongoTemplate.findAndModify(
        room,
        new Update().addToSet("seenGuides", guideId),
        FindAndModifyOptions.options().returnNew(true),
        UserAccount.class);
    if (updated == null) {
      if (mongoTemplate.exists(Query.query(Criteria.where("_id").is(userId)), UserAccount.class)) {
        throw new ValidationException("Too many guides are marked as seen");
      }
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated");
    }
    if (authCache != null) {
      authCache.evictUser(userId);
    }
    return List.copyOf(updated.getSeenGuides());
  }
}
