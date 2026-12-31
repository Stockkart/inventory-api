package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.AuthenticationException;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.rest.dto.response.CafeCaptainChoices;
import com.inventory.product.rest.dto.response.CafeCaptainChoices.Kind;
import com.inventory.product.rest.dto.response.CafeCaptainChoices.Person;
import com.inventory.user.api.ShopTeam;
import com.inventory.user.api.port.StaffNamesPort;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/** The captain picker's names (cafe-dine-in-ux I6). */
class CafeCaptainsTest {

  private static final String SHOP = "shop-1";

  private final StaffNamesPort staff = mock(StaffNamesPort.class);
  private final ShopTeam team = mock(ShopTeam.class);
  private final MongoTemplate mongo = mock(MongoTemplate.class);
  private final CafeCaptains captains = new CafeCaptains(staff, team, mongo);

  @Test
  void employeesAndLoginsAreOneListMergedByName() {
    when(staff.activeNames(SHOP)).thenReturn(List.of("Asha", "Ravi"));
    when(team.activeLoginNames(SHOP)).thenReturn(List.of("ravi ", "Owner Sir", "Meena"));

    CafeCaptainChoices out = captains.choices(SHOP);

    assertEquals(
        List.of(
            new Person("Asha", Kind.EMPLOYEE),
            new Person("Meena", Kind.LOGIN),
            new Person("Owner Sir", Kind.LOGIN),
            new Person("Ravi", Kind.EMPLOYEE)),
        out.people(),
        "Ravi is one person, an employee who also logs in");
  }

  @Test
  void withoutHrTheLoginsAreStillListed() {
    when(staff.activeNames(SHOP)).thenReturn(List.of());
    when(team.activeLoginNames(SHOP)).thenReturn(List.of("Owner Sir"));

    assertEquals(List.of(new Person("Owner Sir", Kind.LOGIN)), captains.choices(SHOP).people());
  }

  @Test
  void recentCaptainsComeNewestFirstOnceEachAtMostFive() {
    when(mongo.find(any(Query.class), eq(CafeTableGroup.class)))
        .thenReturn(
            List.of(
                captain("Ravi"), captain("asha"), captain("RAVI"), captain("Kiran"), captain("Zoya"),
                captain("Imran"), captain("Tara")));

    assertEquals(List.of("Ravi", "asha", "Kiran", "Zoya", "Imran"), captains.choices(SHOP).recent());

    ArgumentCaptor<Query> read = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(read.capture(), eq(CafeTableGroup.class));
    Document filter = read.getValue().getQueryObject();
    assertEquals(SHOP, filter.get("shopId"), "this shop's sessions only");
    assertEquals(new Document("createdAt", -1), read.getValue().getSortObject());
    assertEquals(50, read.getValue().getLimit());
  }

  @Test
  void needsAShop() {
    assertThrows(AuthenticationException.class, () -> captains.choices(null));
    verifyNoInteractions(staff, team, mongo);
  }

  private static CafeTableGroup captain(String name) {
    CafeTableGroup g = new CafeTableGroup();
    g.setCaptainName(name);
    return g;
  }
}
