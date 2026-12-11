package com.inventory.product.assets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@ExtendWith(MockitoExtension.class)
class R2ShopAssetStoreTest {

  private static final String BUCKET = "shop-assets-test";
  private static final String KEY = "shops/shop-1/invoice/logo-1111.png";

  @Mock private S3Client s3;

  private R2ShopAssetStore store;

  @BeforeEach
  void setUp() {
    store = new R2ShopAssetStore(s3, BUCKET);
  }

  @Test
  void putSendsTheBucketKeyContentTypeAndBytes() throws Exception {
    store.put(KEY, new byte[] {1, 2, 3, 4}, "image/png");

    ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
    ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
    verify(s3).putObject(request.capture(), body.capture());
    assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
    assertThat(request.getValue().key()).isEqualTo(KEY);
    assertThat(request.getValue().contentType()).isEqualTo("image/png");
    assertThat(request.getValue().acl()).as("no ACL: the object stays private").isNull();
    assertThat(body.getValue().contentStreamProvider().newStream().readAllBytes())
        .containsExactly(1, 2, 3, 4);
  }

  @Test
  void getReturnsTheBytesAndTheStoredType() {
    when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
        .thenReturn(
            ResponseBytes.fromByteArray(
                GetObjectResponse.builder().contentType("image/jpeg").build(), new byte[] {7, 7}));

    Optional<StoredAsset> found = store.get(KEY);

    ArgumentCaptor<GetObjectRequest> request = ArgumentCaptor.forClass(GetObjectRequest.class);
    verify(s3).getObjectAsBytes(request.capture());
    assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
    assertThat(request.getValue().key()).isEqualTo(KEY);
    assertThat(found).isPresent();
    assertThat(found.get().bytes()).containsExactly(7, 7);
    assertThat(found.get().contentType()).isEqualTo("image/jpeg");
  }

  @Test
  void aMissingKeyIsEmpty() {
    when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
        .thenThrow(NoSuchKeyException.builder().message("no such key").build());

    assertThat(store.get(KEY)).isEmpty();
  }

  @Test
  void aPlain404IsEmpty() {
    when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
        .thenThrow(S3Exception.builder().statusCode(404).message("Not Found").build());

    assertThat(store.get(KEY)).isEmpty();
  }

  @Test
  void otherFailuresAreNotHidden() {
    when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
        .thenThrow(S3Exception.builder().statusCode(403).message("Access Denied").build());

    assertThatThrownBy(() -> store.get(KEY)).isInstanceOf(S3Exception.class);
  }

  @Test
  void deleteCallsDeleteObject() {
    store.delete(KEY);

    ArgumentCaptor<DeleteObjectRequest> request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
    verify(s3).deleteObject(request.capture());
    assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
    assertThat(request.getValue().key()).isEqualTo(KEY);
  }

  @Test
  void deletingAMissingKeyIsNotAnError() {
    when(s3.deleteObject(any(DeleteObjectRequest.class)))
        .thenThrow(NoSuchKeyException.builder().message("no such key").build());

    assertThatCode(() -> store.delete(KEY)).doesNotThrowAnyException();
  }

  @Test
  void closingTheStoreClosesTheClient() {
    store.close();

    verify(s3).close();
  }
}
