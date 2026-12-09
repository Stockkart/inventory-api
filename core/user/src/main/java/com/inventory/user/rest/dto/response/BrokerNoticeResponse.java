package com.inventory.user.rest.dto.response;

import com.inventory.user.domain.model.BrokerNotice;
import java.time.Instant;

public record BrokerNoticeResponse(String id, String text, Instant createdAt, Instant readAt) {

  public static BrokerNoticeResponse of(BrokerNotice n) {
    return new BrokerNoticeResponse(n.getId(), n.getText(), n.getCreatedAt(), n.getReadAt());
  }
}
