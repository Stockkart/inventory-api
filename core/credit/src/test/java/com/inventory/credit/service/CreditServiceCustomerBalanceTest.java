package com.inventory.credit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

import com.inventory.credit.api.CreditBalanceStatus;
import com.inventory.credit.api.CreditPartyType;
import com.inventory.credit.domain.model.CreditAccount;
import com.inventory.credit.domain.repository.CreditAccountRepository;
import com.inventory.credit.rest.dto.response.CustomerBalanceResponse;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** The balance the Sell screen shows for the picked customer. */
@ExtendWith(MockitoExtension.class)
class CreditServiceCustomerBalanceTest {

  @Mock private CreditAccountRepository creditAccountRepository;
  @InjectMocks private CreditService service;

  private CustomerBalanceResponse balanceOf(String stored) {
    CreditAccount account = new CreditAccount();
    account.setCurrentBalance(stored == null ? null : new BigDecimal(stored));
    when(creditAccountRepository.findByShopIdAndPartyTypeAndPartyRefId("shop-1", CreditPartyType.CUSTOMER, "c1"))
        .thenReturn(Optional.of(account));
    return service.customerBalance("shop-1", "c1");
  }

  private static void assertBalance(CreditBalanceStatus status, String amount, CustomerBalanceResponse got) {
    assertEquals(status, got.getStatus());
    assertEquals(new BigDecimal(amount), got.getAmount());
    assertThat(got.getCustomerId()).isEqualTo("c1");
  }

  @Test
  void whatTheCustomerOwesIsDue() {
    assertBalance(CreditBalanceStatus.DUE, "1250.50", balanceOf("1250.5"));
  }

  @Test
  void whatTheShopOwesIsAnAdvanceStatedAsAPositiveAmount() {
    assertBalance(CreditBalanceStatus.ADVANCE, "40.00", balanceOf("-40"));
  }

  @Test
  void lessThanAPaisaIsClear() {
    assertBalance(CreditBalanceStatus.CLEAR, "0.00", balanceOf("0.004"));
    assertBalance(CreditBalanceStatus.CLEAR, "0.00", balanceOf("-0.004"));
    assertBalance(CreditBalanceStatus.CLEAR, "0.00", balanceOf(null));
  }

  @Test
  void aCustomerWithNoAccountInThisShopIsClear() {
    when(creditAccountRepository.findByShopIdAndPartyTypeAndPartyRefId("shop-1", CreditPartyType.CUSTOMER, "c1"))
        .thenReturn(Optional.empty());
    assertBalance(CreditBalanceStatus.CLEAR, "0.00", service.customerBalance("shop-1", "c1"));
  }
}
