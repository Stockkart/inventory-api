package com.inventory.product.assets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.ShopAssetBlob;
import com.inventory.product.domain.repository.ShopAssetBlobRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DatabaseShopAssetStoreTest {

  private static final String KEY = "shops/shop-1/invoice/logo-1111.png";

  @Mock private ShopAssetBlobRepository repository;

  private DatabaseShopAssetStore store;

  @BeforeEach
  void setUp() {
    store = new DatabaseShopAssetStore(repository);
  }

  @Test
  void putSavesOneDocumentKeyedByTheObjectKey() {
    when(repository.save(any(ShopAssetBlob.class))).thenAnswer(inv -> inv.getArgument(0));
    Instant before = Instant.now();

    store.put(KEY, new byte[] {1, 2, 3}, "image/png");

    ArgumentCaptor<ShopAssetBlob> saved = ArgumentCaptor.forClass(ShopAssetBlob.class);
    verify(repository).save(saved.capture());
    assertThat(saved.getValue().getKey()).isEqualTo(KEY);
    assertThat(saved.getValue().getBytes()).containsExactly(1, 2, 3);
    assertThat(saved.getValue().getContentType()).isEqualTo("image/png");
    assertThat(saved.getValue().getCreatedAt()).isBetween(before, Instant.now());
  }

  @Test
  void getReturnsTheStoredBytesAndType() {
    when(repository.findById(KEY))
        .thenReturn(Optional.of(new ShopAssetBlob(KEY, new byte[] {9, 8}, "image/jpeg", Instant.now())));

    Optional<StoredAsset> found = store.get(KEY);

    assertThat(found).isPresent();
    assertThat(found.get().bytes()).containsExactly(9, 8);
    assertThat(found.get().contentType()).isEqualTo("image/jpeg");
  }

  @Test
  void getOfAMissingKeyIsEmpty() {
    when(repository.findById(KEY)).thenReturn(Optional.empty());

    assertThat(store.get(KEY)).isEmpty();
  }

  @Test
  void deleteRemovesTheDocumentAndAMissingKeyIsNotAnError() {
    store.delete(KEY);
    store.delete(KEY);

    verify(repository, org.mockito.Mockito.times(2)).deleteById(KEY);
  }
}
