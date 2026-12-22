package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.BarcodePool;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.enums.BarcodePoolStatus;
import com.inventory.product.domain.repository.BarcodePoolRepository;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.rest.dto.request.AttachBarcodeRequest;
import com.inventory.product.rest.dto.response.BarcodeDeleteRequestResponse;
import com.inventory.product.rest.dto.response.DeleteBarcodesResponse;
import com.inventory.product.rest.dto.response.GenerateBarcodesResponse.BarcodePoolItemDto;
import com.inventory.product.validation.ProductValidator;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.api.ShopTeam;
import com.mongodb.client.result.UpdateResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/**
 * The Barcodes page Type filter (Generated / Existing) and the delete flow: the owner deletes
 * UNUSED codes for good; anyone else asks the owner, who approves (deletes) or rejects.
 */
@ExtendWith(MockitoExtension.class)
class BarcodeServiceSourceAndDeleteTest {

  private static final String SHOP = "shop-1";
  private static final String OWNER = "owner-1";
  private static final String CASHIER = "cashier-1";

  @Mock private BarcodePoolRepository barcodePoolRepository;
  @Mock private InventoryRepository inventoryRepository;
  @Mock private ProductRepository productRepository;
  @Mock private ProductService productService;
  @Mock private ExistingBarcodeLister existingBarcodeLister;
  @Mock private ShopPermissions shopPermissions;
  @Mock private MongoTemplate mongoTemplate;
  @Mock private ShopTeam shopTeam;
  @Spy private ProductValidator productValidator = new ProductValidator();
  @InjectMocks private BarcodeService barcodeService;

  // --- list: source and status ---

  @Test
  void noSourceListsGeneratedRowsTaggedGenerated() {
    when(barcodePoolRepository.findByShopId(eq(SHOP), any(Pageable.class)))
        .thenReturn(List.of(unused("SK1")));

    List<BarcodePoolItemDto> items = barcodeService.list(SHOP, null, null, null, null).getItems();

    assertEquals("GENERATED", items.get(0).getSource());
    verifyNoInteractions(existingBarcodeLister);
  }

  @Test
  void existingSourceUsesTheExistingLister() {
    BarcodePoolItemDto row = new BarcodePoolItemDto();
    row.setCode("890");
    when(existingBarcodeLister.list(SHOP, "bal", 100)).thenReturn(List.of(row));

    assertEquals(
        List.of(row), barcodeService.list(SHOP, null, "existing", "bal", null).getItems());
    verifyNoInteractions(barcodePoolRepository);
  }

  @Test
  void existingRowsAreNeverUnusedOrAwaitingDelete() {
    assertTrue(barcodeService.list(SHOP, "UNUSED", "EXISTING", null, null).getItems().isEmpty());
    assertTrue(
        barcodeService.list(SHOP, "DELETE_REQUESTED", "EXISTING", null, null).getItems().isEmpty());
    verifyNoInteractions(existingBarcodeLister);
  }

  @Test
  void searchingDeleteRequestedRowsIsOneQuery() {
    when(barcodePoolRepository.searchDeleteRequestedByShopIdAndQuery(
            eq(SHOP), eq("SK"), any(Pageable.class)))
        .thenReturn(List.of(unused("SK1")));

    assertEquals(
        1, barcodeService.list(SHOP, "DELETE_REQUESTED", null, "SK", null).getItems().size());
    verify(barcodePoolRepository, never()).findDeleteRequestedByShopId(anyString(), any());
  }

  @Test
  void deleteRequestedListsUnusedRowsWithAPendingRequest() {
    BarcodePool asked = unused("SK1");
    asked.setDeleteRequestedAt(Instant.EPOCH);
    asked.setDeleteRequestedByName("Ravi");
    when(barcodePoolRepository.findDeleteRequestedByShopId(eq(SHOP), any(Pageable.class)))
        .thenReturn(List.of(asked));

    List<BarcodePoolItemDto> items =
        barcodeService.list(SHOP, "delete_requested", null, null, null).getItems();

    assertEquals(Instant.EPOCH, items.get(0).getDeleteRequestedAt());
    assertEquals("Ravi", items.get(0).getDeleteRequestedByName());
  }

  @Test
  void searchKeepsTheChosenStatus() {
    when(barcodePoolRepository.searchByShopIdAndStatusAndQuery(
            eq(SHOP), eq(BarcodePoolStatus.UNUSED), eq("SK"), any(Pageable.class)))
        .thenReturn(List.of(unused("SK1")));

    assertEquals(1, barcodeService.list(SHOP, "UNUSED", null, "SK", null).getItems().size());
    verify(barcodePoolRepository, never())
        .searchByShopIdAndQuery(anyString(), anyString(), any(Pageable.class));
  }

  @Test
  void anUnknownSourceOrStatusIsRejected() {
    ValidationException badSource =
        assertThrows(
            ValidationException.class, () -> barcodeService.list(SHOP, null, "ALL", null, null));
    assertEquals("source must be GENERATED or EXISTING", badSource.getMessage());
    ValidationException badStatus =
        assertThrows(
            ValidationException.class, () -> barcodeService.list(SHOP, "GONE", null, null, null));
    assertEquals("status must be UNUSED, ATTACHED or DELETE_REQUESTED", badStatus.getMessage());
  }

  // --- delete (owner) ---

  @Test
  void theOwnerDeletesOnlyUnusedCodesAndLearnsHowManyWereSkipped() {
    owner(OWNER);
    when(barcodePoolRepository.deleteByShopIdAndStatusAndCodeIn(
            eq(SHOP), eq(BarcodePoolStatus.UNUSED), anyCollection()))
        .thenReturn(1L);

    DeleteBarcodesResponse result =
        barcodeService.deleteUnused(List.of(" SK1 ", "SK2", "SK1"), SHOP, OWNER);

    assertEquals(1, result.getDeleted());
    assertEquals(1, result.getSkipped());
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<String>> codes = ArgumentCaptor.forClass(Collection.class);
    verify(barcodePoolRepository)
        .deleteByShopIdAndStatusAndCodeIn(eq(SHOP), eq(BarcodePoolStatus.UNUSED), codes.capture());
    assertEquals(List.of("SK1", "SK2"), new ArrayList<>(codes.getValue()));
  }

  @Test
  void someoneElseCannotDelete() {
    BaseException denied =
        assertThrows(
            BaseException.class, () -> barcodeService.deleteUnused(List.of("SK1"), SHOP, CASHIER));
    assertEquals(ErrorCode.ACCESS_DENIED, denied.getErrorCode());
    verify(barcodePoolRepository, never())
        .deleteByShopIdAndStatusAndCodeIn(anyString(), any(), anyCollection());
  }

  @Test
  void deleteNeedsBetweenOneAndFiveHundredCodes() {
    owner(OWNER);
    assertEquals(
        "codes is required",
        assertThrows(
                ValidationException.class,
                () -> barcodeService.deleteUnused(List.of(" "), SHOP, OWNER))
            .getMessage());
    List<String> tooMany = IntStream.range(0, 501).mapToObj(i -> "SK" + i).toList();
    assertEquals(
        "At most 500 codes per request",
        assertThrows(
                ValidationException.class,
                () -> barcodeService.deleteUnused(tooMany, SHOP, OWNER))
            .getMessage());
  }

  // --- delete requests ---

  @Test
  void anyoneCanAskTheOwnerToDeleteUnusedCodes() {
    when(shopTeam.namesOf(List.of(CASHIER))).thenReturn(Map.of(CASHIER, "Ravi"));
    when(mongoTemplate.updateMulti(any(Query.class), any(Update.class), eq(BarcodePool.class)))
        .thenReturn(UpdateResult.acknowledged(2, 2L, null));

    BarcodeDeleteRequestResponse result =
        barcodeService.requestDelete(List.of("SK1", "SK2"), SHOP, CASHIER);

    assertEquals(2, result.getRequested());
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).updateMulti(query.capture(), update.capture(), eq(BarcodePool.class));
    Document q = query.getValue().getQueryObject();
    assertEquals(SHOP, q.get("shopId"));
    assertEquals(BarcodePoolStatus.UNUSED, q.get("status"));
    // The first request stands: codes already waiting are not taken over by a second asker.
    assertTrue(q.containsKey("deleteRequestedAt"));
    assertEquals(null, q.get("deleteRequestedAt"));
    Document set = (Document) update.getValue().getUpdateObject().get("$set");
    assertEquals(CASHIER, set.get("deleteRequestedByUserId"));
    assertEquals("Ravi", set.get("deleteRequestedByName"));
  }

  @Test
  void aFailedNameLookupStillSendsTheRequestWithoutAName() {
    when(shopTeam.namesOf(List.of(CASHIER))).thenThrow(new RuntimeException("users down"));
    when(mongoTemplate.updateMulti(any(Query.class), any(Update.class), eq(BarcodePool.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));

    assertEquals(1, barcodeService.requestDelete(List.of("SK1"), SHOP, CASHIER).getRequested());
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).updateMulti(any(Query.class), update.capture(), eq(BarcodePool.class));
    Document set = (Document) update.getValue().getUpdateObject().get("$set");
    assertEquals(null, set.get("deleteRequestedByName"));
  }

  @Test
  void onlyTheOwnerRejectsARequest() {
    assertEquals(
        ErrorCode.ACCESS_DENIED,
        assertThrows(
                BaseException.class,
                () -> barcodeService.rejectDeleteRequests(List.of("SK1"), SHOP, CASHIER))
            .getErrorCode());

    owner(OWNER);
    when(mongoTemplate.updateMulti(any(Query.class), any(Update.class), eq(BarcodePool.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
    assertEquals(1, barcodeService.rejectDeleteRequests(List.of("SK1"), SHOP, OWNER).getRequested());
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).updateMulti(any(Query.class), update.capture(), eq(BarcodePool.class));
    Document unset = (Document) update.getValue().getUpdateObject().get("$unset");
    assertTrue(unset.containsKey("deleteRequestedAt"));
    assertTrue(unset.containsKey("deleteRequestedByUserId"));
  }

  @Test
  void attachingACodeClearsItsDeleteRequest() {
    BarcodePool asked = unused("SK3667ABCD");
    asked.setDeleteRequestedByUserId(CASHIER);
    asked.setDeleteRequestedByName("Ravi");
    asked.setDeleteRequestedAt(Instant.EPOCH);
    Product product = new Product();
    product.setId("p1");
    product.setName("A");
    when(productRepository.findByIdAndShopId("p1", SHOP)).thenReturn(Optional.of(product));
    when(barcodePoolRepository.findByShopIdAndCode(SHOP, "SK3667ABCD")).thenReturn(Optional.of(asked));
    when(barcodePoolRepository.save(any(BarcodePool.class))).thenAnswer(i -> i.getArgument(0));

    BarcodePoolItemDto attached =
        barcodeService.attach("SK3667ABCD", new AttachBarcodeRequest("p1"), SHOP);

    assertEquals(null, attached.getDeleteRequestedAt());
    assertEquals(null, asked.getDeleteRequestedByUserId());
    assertEquals(null, asked.getDeleteRequestedByName());
  }

  @Test
  void claimingACodeOnProductEntryClearsItsDeleteRequest() {
    BarcodePool asked = unused("SK1");
    asked.setDeleteRequestedByUserId(CASHIER);
    asked.setDeleteRequestedAt(Instant.EPOCH);
    when(barcodePoolRepository.findByShopIdAndCode(SHOP, "SK1")).thenReturn(Optional.of(asked));
    lenient().when(productRepository.findByIdAndShopId("p1", SHOP)).thenReturn(Optional.empty());

    barcodeService.claimPoolForProduct(SHOP, "p1", "SK1");

    assertEquals(null, asked.getDeleteRequestedAt());
    assertEquals(null, asked.getDeleteRequestedByUserId());
  }

  private void owner(String userId) {
    when(shopPermissions.hasOwnerAccess(SHOP, userId)).thenReturn(true);
  }

  private static BarcodePool unused(String code) {
    BarcodePool pool = new BarcodePool();
    pool.setShopId(SHOP);
    pool.setCode(code);
    pool.setStatus(BarcodePoolStatus.UNUSED);
    return pool;
  }
}
