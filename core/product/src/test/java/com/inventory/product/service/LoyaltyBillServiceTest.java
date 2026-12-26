package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.loyalty.api.LoyaltyPoints;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.rest.dto.response.BillLoyaltyResponse;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LoyaltyBillServiceTest {

  @Mock private LoyaltyPoints loyalty;
  @Mock private PurchaseRepository purchases;
  @Mock private PurchaseTargetedWriter writer;
  @Mock private CustomerDirectory customers;
  @InjectMocks private LoyaltyBillService service;

  private final Purchase bill = new Purchase();

  @BeforeEach
  void setUp() {
    bill.setId("p-1");
    bill.setShopId("shop-1");
    bill.setCustomerId("c-1");
    bill.setUserId("staff-1");
    bill.setStatus(PurchaseStatus.CREATED);
    lenient().when(purchases.findById("p-1")).thenReturn(Optional.of(bill));
    lenient().when(writer.snapshot(bill)).thenReturn(new Document());
    lenient().when(writer.writeChangedFields(any(), any(), any())).thenReturn(1L);
    lenient().when(customers.phoneOf("c-1")).thenReturn(Optional.of("9876543210"));
  }

  @Test
  void aMatchIsKeptOnTheBillForThatCustomer() {
    when(loyalty.match("shop-1", "9876543210", "a@b.com"))
        .thenReturn(new LoyaltyPoints.Match(LoyaltyPoints.Status.MATCHED, "m-1"));
    when(loyalty.balance("shop-1", "m-1")).thenReturn(12);

    BillLoyaltyResponse response = service.attach("shop-1", "staff-1", "p-1", "a@b.com");

    assertEquals(12, response.getBalance());
    assertEquals("m-1", bill.getLoyaltyMemberId());
    assertEquals("c-1", bill.getLoyaltyCustomerId());
  }

  @Test
  void aWrongEmailTakesTheMemberOffAndSaysSo() {
    bill.setLoyaltyMemberId("m-1");
    when(loyalty.match("shop-1", "9876543210", "x@y.com"))
        .thenReturn(new LoyaltyPoints.Match(LoyaltyPoints.Status.EMAIL_MISMATCH, null));

    BillLoyaltyResponse response = service.attach("shop-1", "staff-1", "p-1", "x@y.com");

    assertEquals("EMAIL_MISMATCH", response.getStatus());
    assertNull(response.getBalance());
    assertNull(bill.getLoyaltyMemberId());
  }

  @Test
  void anotherShopsBillIsNotFound() {
    assertThrows(ResourceNotFoundException.class, () -> service.attach("shop-2", "staff-1", "p-1", "a@b.com"));
  }

  @Test
  void itEarnsOnTheGoodsWithTheirGstButNotOnCharges() {
    bill.setLoyaltyMemberId("m-1");
    bill.setLoyaltyCustomerId("c-1");
    bill.setSubTotal(new BigDecimal("1000"));
    bill.setTaxTotal(new BigDecimal("59"));
    bill.setChargesTax(new BigDecimal("9"));
    bill.setSaleAdditionalDiscountTotal(new BigDecimal("100"));
    bill.setLoyaltyMatchedBy("staff-1");
    when(loyalty.earn("shop-1", "m-1", "p-1", new BigDecimal("950"), "staff-1")).thenReturn(9);
    when(loyalty.balance("shop-1", "m-1")).thenReturn(21);

    service.earn("shop-1", bill);

    assertEquals(9, bill.getLoyaltyPointsEarned());
    assertEquals(21, bill.getLoyaltyBalance());
  }

  @Test
  void paisaThatTheBillRoundsUpStillCount() {
    bill.setSubTotal(new BigDecimal("1428.57"));
    bill.setTaxTotal(new BigDecimal("71.42"));

    assertEquals(new BigDecimal("1500"), LoyaltyBillService.goodsAmount(bill));
  }

  @Test
  void aBillWhoseCustomerChangedAfterTheMatchEarnsNothing() {
    bill.setLoyaltyMemberId("m-1");
    bill.setLoyaltyCustomerId("c-other");

    service.earn("shop-1", bill);

    assertNull(bill.getLoyaltyPointsEarned());
    verify(loyalty, never()).earn(any(), any(), any(), any(), any());
  }

  @Test
  void everyReturnAsksTheLedgerWhateverTheBillSays() {
    service.takeBack("shop-1", bill, "r-1", BigDecimal.TEN, true, "staff-2");

    verify(loyalty).takeBack("shop-1", "p-1", "r-1", BigDecimal.TEN, true, "staff-2");
  }

  @Test
  void anotherCashiersBillOrAnEstimateCannotBeMatched() {
    assertThrows(ResourceNotFoundException.class,
        () -> service.attach("shop-1", "staff-2", "p-1", "a@b.com"));
    bill.setDocumentType(DocumentType.ESTIMATE);
    assertThrows(ValidationException.class,
        () -> service.attach("shop-1", "staff-1", "p-1", "a@b.com"));
  }

  @Test
  void loyaltyNeverStopsTheBill() {
    bill.setLoyaltyMemberId("m-1");
    bill.setLoyaltyCustomerId("c-1");
    when(loyalty.earn(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("bug"));

    service.earn("shop-1", bill);

    assertNull(bill.getLoyaltyPointsEarned());
  }
}
