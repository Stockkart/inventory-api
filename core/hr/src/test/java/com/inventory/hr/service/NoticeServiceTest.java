package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.HrNotice;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.NoticeAudience;
import com.inventory.hr.domain.repository.HrNoticeRepository;
import com.inventory.hr.rest.dto.request.CreateNoticeRequest;
import com.inventory.hr.rest.dto.response.NoticeResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Notice checks that run before anything is read or stored (team-app-requests-notices R3.1), the
 * permission, and the read count (only recipients count). The rest is {@code NoticeServiceIT}.
 */
@ExtendWith(MockitoExtension.class)
class NoticeServiceTest {

  @Mock private HrNoticeRepository noticeRepository;
  @Mock private HrPermissionGuard guard;
  @Mock private MongoTemplate mongoTemplate;
  @InjectMocks private NoticeService service;

  private static CreateNoticeRequest notice(String title, String body, NoticeAudience audience) {
    CreateNoticeRequest r = new CreateNoticeRequest();
    r.setTitle(title);
    r.setBody(body);
    r.setAudience(audience);
    return r;
  }

  @Test
  void aTitleTheTextAndWhoItIsForAreRequiredWithinTheirLimits() {
    String ok = "Shop closed on Sunday";
    List<CreateNoticeRequest> bad = List.of(
        notice(null, "Text", NoticeAudience.EVERYONE),
        notice("   ", "Text", NoticeAudience.EVERYONE),
        notice("x".repeat(NoticeService.MAX_TITLE + 1), "Text", NoticeAudience.EVERYONE),
        notice(ok, " ", NoticeAudience.EVERYONE),
        notice(ok, "x".repeat(NoticeService.MAX_BODY + 1), NoticeAudience.EVERYONE),
        notice(ok, "Text", null));
    for (CreateNoticeRequest r : bad) {
      assertThrows(ValidationException.class, () -> service.create("u1", "s1", r));
    }
    assertThrows(ValidationException.class, () -> service.create("u1", "s1", null));
    verify(mongoTemplate, never()).find(any(), any());
    verify(noticeRepository, never()).insert(any(HrNotice.class));
  }

  @Test
  void withoutSendNoticesNothingHappens() {
    when(guard.require("u1", "s1", HrPermission.SEND_NOTICES))
        .thenThrow(new BaseException(ErrorCode.ACCESS_DENIED, "no"));

    assertThrows(BaseException.class,
        () -> service.create("u1", "s1", notice("T", "B", NoticeAudience.EVERYONE)));
    assertThrows(BaseException.class, () -> service.list("u1", "s1", 0, 20));
    assertThrows(BaseException.class, () -> service.recipients("u1", "s1"));
    assertThrows(BaseException.class, () -> service.withdraw("u1", "s1", "n1"));
    verify(noticeRepository, never()).insert(any(HrNotice.class));
  }

  @Test
  void onlyRecipientsCountAsReaders() {
    HrNotice n = new HrNotice();
    n.setRecipientUserIds(List.of("a", "b", "c"));
    n.setReadByUserIds(List.of("a", "someone-else"));

    NoticeResponse r = NoticeService.toResponse(n, null);

    assertEquals(3, r.getRecipientCount());
    assertEquals(1, r.getReadCount());
  }

  /** Team-app-fixes R12.1: the badge counts the newest 50 the page lists, unread by the caller. */
  @Test
  void unreadNoticesAreTheCallersUnopenedOnesAmongTheListedFifty() {
    HrNotice read = new HrNotice();
    read.setReadByUserIds(new java.util.ArrayList<>(List.of("w1")));
    HrNotice unread = new HrNotice();
    unread.setReadByUserIds(new java.util.ArrayList<>(List.of("someone-else")));
    HrNotice never = new HrNotice();
    never.setReadByUserIds(null);
    when(mongoTemplate.find(any(Query.class), org.mockito.ArgumentMatchers.eq(HrNotice.class)))
        .thenReturn(List.of(read, unread, never));

    assertEquals(2, service.unreadOwn("s1", "w1"));

    org.mockito.ArgumentCaptor<Query> q = org.mockito.ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).find(q.capture(), org.mockito.ArgumentMatchers.eq(HrNotice.class));
    assertEquals(NoticeService.WORKER_LIST_SIZE, q.getValue().getLimit());
    assertEquals("s1", q.getValue().getQueryObject().get("shopId"));
    assertEquals("w1", q.getValue().getQueryObject().get("recipientUserIds"));
  }
}
