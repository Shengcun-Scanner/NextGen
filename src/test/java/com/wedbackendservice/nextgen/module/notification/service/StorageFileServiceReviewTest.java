package com.wedbackendservice.nextgen.module.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.wedbackendservice.nextgen.core.config.MinioProperties;
import com.wedbackendservice.nextgen.core.dto.session.UploadSessionData;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.security.TokenRedisService;
import com.wedbackendservice.nextgen.module.notification.dto.portal.request.ConfirmUploadRequest;
import com.wedbackendservice.nextgen.module.notification.dto.portal.request.PresignedUploadRequest;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.PresignedUploadItemResponse;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.StorageFileResponse;
import com.wedbackendservice.nextgen.module.product.entity.Brand;
import com.wedbackendservice.nextgen.module.product.repository.BrandRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductImageRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Ảnh đánh giá (storageType = REVIEWS) trong luồng presigned. */
@ExtendWith(MockitoExtension.class)
class StorageFileServiceReviewTest {

  @Mock private MinioStorageService minioStorageService;
  @Mock private TokenRedisService tokenRedisService;
  @Mock private SecurityHelper securityHelper;
  @Mock private ProductRepository productRepository;
  @Mock private ProductImageRepository productImageRepository;

  private StorageFileService storageFileService;
  private User customer;

  @BeforeEach
  void setUp() {
    storageFileService =
        new StorageFileService(
            minioStorageService,
            tokenRedisService,
            new MinioProperties(),
            securityHelper,
            productRepository,
            productImageRepository);
    customer = User.builder().userId(7L).role(Role.CUSTOMER).build();
  }

  private PresignedUploadRequest reviewRequest(int count) {
    return PresignedUploadRequest.builder()
        .storageType("REVIEWS")
        .files(
            IntStream.range(0, count)
                .mapToObj(
                    i ->
                        PresignedUploadRequest.FileItem.builder()
                            .fileName("anh" + i + ".jpg")
                            .contentType("image/jpeg")
                            .fileSize(2048L)
                            .build())
                .toList())
        .build();
  }

  @Test
  void customerCanRequestReviewUploadUrls() {
    when(securityHelper.getCurrentUser()).thenReturn(customer);
    when(minioStorageService.generatePresignedUploadUrl(
            eq("reviews"), anyString(), eq("image/jpeg"), anyInt()))
        .thenReturn("http://localhost:9000/reviews/put-url");

    List<PresignedUploadItemResponse> items =
        storageFileService.generatePresignedUrls(reviewRequest(2));

    assertThat(items).hasSize(2);
    assertThat(items.get(0).getBucket()).isEqualTo("reviews");
    assertThat(items.get(0).getObjectKey()).startsWith("users/7/");
    verify(securityHelper, never()).authenticateStaffOrAdmin();
    verify(tokenRedisService, times(2))
        .saveUploadSession(
            anyString(),
            argThat(
                s ->
                    "REVIEWS".equals(s.getStorageType())
                        && Long.valueOf(7L).equals(s.getOwnerId())),
            any(Duration.class));
  }

  @Test
  void moreThanFiveReviewImages_isRejected() {
    when(securityHelper.getCurrentUser()).thenReturn(customer);

    assertThatThrownBy(() -> storageFileService.generatePresignedUrls(reviewRequest(6)))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.STORAGE_MAX_FILES_EXCEEDED);
    verifyNoInteractions(minioStorageService);
  }

  @Test
  void customerStillCannotUploadProductImages() {
    when(securityHelper.authenticateStaffOrAdmin())
        .thenThrow(new AppException(ErrorCode.FORBIDDEN));

    PresignedUploadRequest request = reviewRequest(1);
    request.setStorageType("PRODUCTS");

    assertThatThrownBy(() -> storageFileService.generatePresignedUrls(request))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.FORBIDDEN);
  }

  @Test
  void customerConfirmsOwnReviewUpload_keepsCompletedSession() {
    when(securityHelper.getCurrentUser()).thenReturn(customer);
    String key = "users/7/up-1-anh.jpg";
    when(tokenRedisService.getUploadSession("up-1"))
        .thenReturn(
            UploadSessionData.builder()
                .uploadId("up-1")
                .ownerId(7L)
                .storageType("REVIEWS")
                .bucket("reviews")
                .objectKey(key)
                .contentType("image/jpeg")
                .expectedSize(2048L)
                .status(UploadSessionData.STATUS_PENDING)
                .presignedExpiresAtMillis(System.currentTimeMillis() + 60_000L)
                .build());
    when(tokenRedisService.tryClaimUploadConfirm("up-1")).thenReturn(true);
    when(minioStorageService.statObject("reviews", key))
        .thenReturn(
            Optional.of(new MinioStorageService.ObjectMetadata(2048L, "etag", "image/jpeg")));
    when(minioStorageService.readObjectHeader("reviews", key, 16))
        .thenReturn(
            new byte[] {
              (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
            });

    StorageFileResponse response =
        storageFileService.confirmUpload(
            ConfirmUploadRequest.builder().uploadId("up-1").objectKey(key).build());

    assertThat(response.getStatus()).isEqualTo(UploadSessionData.STATUS_COMPLETED);
    verify(securityHelper, never()).authenticateStaffOrAdmin();
    verify(tokenRedisService)
        .saveUploadSession(
            eq("up-1"),
            argThat(s -> UploadSessionData.STATUS_COMPLETED.equals(s.getStatus())),
            eq(Duration.ofHours(2).plusMinutes(30)));
    // đưa lại vào hàng đợi dọn dẹp: hết 2 giờ mà chưa gửi đánh giá thì ảnh bị xóa
    verify(tokenRedisService)
        .addPendingUpload(
            eq("up-1"),
            longThat(
                t ->
                    Math.abs(t - (System.currentTimeMillis() + Duration.ofHours(2).toMillis()))
                        < 60_000L));
    verifyNoInteractions(productImageRepository);
  }

  private UploadSessionData completedReview(String id) {
    return UploadSessionData.builder()
        .uploadId(id)
        .ownerId(7L)
        .storageType("REVIEWS")
        .bucket("reviews")
        .objectKey("users/7/" + id + "-anh.jpg")
        .status(UploadSessionData.STATUS_COMPLETED)
        .build();
  }

  @Test
  void cleanup_deletesConfirmedReviewImageThatWasNeverUsed() {
    when(tokenRedisService.getExpiredPendingUploadIds(anyLong(), anyLong()))
        .thenReturn(java.util.Set.of("old"));
    when(tokenRedisService.getUploadSession("old")).thenReturn(completedReview("old"));

    assertThat(storageFileService.cleanupExpiredPendingUploads()).isEqualTo(1);

    verify(minioStorageService).deleteObject("reviews", "users/7/old-anh.jpg");
    verify(tokenRedisService).deleteUploadSession("old");
    verify(tokenRedisService).removePendingUpload("old");
  }

  @Test
  void cleanup_skipsReviewImageBeingSubmittedRightNow() {
    when(tokenRedisService.getExpiredPendingUploadIds(anyLong(), anyLong()))
        .thenReturn(java.util.Set.of("busy"));
    when(tokenRedisService.getUploadSession("busy")).thenReturn(completedReview("busy"));
    when(tokenRedisService.getValue(StorageFileService.REVIEW_CLAIM_PREFIX + "busy"))
        .thenReturn("1");

    storageFileService.cleanupExpiredPendingUploads();

    verify(minioStorageService, never()).deleteObject(anyString(), anyString());
    verify(tokenRedisService, never()).deleteUploadSession("busy");
    verify(tokenRedisService, never()).removePendingUpload("busy");
  }

  @Test
  void cleanup_keepsConfirmedProductImage() {
    when(tokenRedisService.getExpiredPendingUploadIds(anyLong(), anyLong()))
        .thenReturn(java.util.Set.of("p1"));
    when(tokenRedisService.getUploadSession("p1"))
        .thenReturn(
            UploadSessionData.builder()
                .uploadId("p1")
                .storageType("PRODUCTS")
                .bucket("products")
                .objectKey("x.jpg")
                .status(UploadSessionData.STATUS_COMPLETED)
                .build());

    storageFileService.cleanupExpiredPendingUploads();

    verify(minioStorageService, never()).deleteObject(anyString(), anyString());
  }

  @Test
  void customerCanRequestAndConfirmReturnEvidenceUploadUrls() {
    when(securityHelper.getCurrentUser()).thenReturn(customer);
    when(minioStorageService.generatePresignedUploadUrl(
            eq("reviews"), startsWith("returns/users/7/"), eq("image/png"), anyInt()))
        .thenReturn("http://localhost:9000/reviews/returns/put-url");

    PresignedUploadRequest req =
        PresignedUploadRequest.builder()
            .storageType("RETURNS")
            .files(
                List.of(
                    PresignedUploadRequest.FileItem.builder()
                        .fileName("proof.png")
                        .contentType("image/png")
                        .fileSize(4096L)
                        .build()))
            .build();

    List<PresignedUploadItemResponse> items = storageFileService.generatePresignedUrls(req);

    assertThat(items).hasSize(1);
    assertThat(items.get(0).getBucket()).isEqualTo("reviews");
    assertThat(items.get(0).getObjectKey()).startsWith("returns/users/7/");
    verify(tokenRedisService)
        .saveUploadSession(
            eq(items.get(0).getUploadId()),
            argThat(
                s ->
                    "RETURNS".equals(s.getStorageType())
                        && Long.valueOf(7L).equals(s.getOwnerId())),
            any(Duration.class));

    String key = items.get(0).getObjectKey();
    String upId = items.get(0).getUploadId();
    when(tokenRedisService.getUploadSession(upId))
        .thenReturn(
            UploadSessionData.builder()
                .uploadId(upId)
                .ownerId(7L)
                .storageType("RETURNS")
                .bucket("reviews")
                .objectKey(key)
                .contentType("image/png")
                .expectedSize(4096L)
                .status(UploadSessionData.STATUS_PENDING)
                .presignedExpiresAtMillis(System.currentTimeMillis() + 60_000L)
                .build());
    when(tokenRedisService.tryClaimUploadConfirm(upId)).thenReturn(true);
    when(minioStorageService.statObject("reviews", key))
        .thenReturn(Optional.of(new MinioStorageService.ObjectMetadata(4096L, "etag", "image/png")));
    when(minioStorageService.readObjectHeader("reviews", key, 16))
        .thenReturn(
            new byte[] {
              (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 0, 0, 0, 0
            });

    StorageFileResponse confirmed =
        storageFileService.confirmUpload(
            ConfirmUploadRequest.builder().uploadId(upId).objectKey(key).build());

    assertThat(confirmed.getStatus()).isEqualTo(UploadSessionData.STATUS_COMPLETED);
    verify(tokenRedisService, times(1)).addPendingUpload(eq(upId), anyLong());
  }

  @Test
  void cleanup_doesNotAutoDeleteConfirmedReturnEvidenceImage() {
    when(tokenRedisService.getExpiredPendingUploadIds(anyLong(), anyLong()))
        .thenReturn(java.util.Set.of("ret-1"));
    when(tokenRedisService.getUploadSession("ret-1"))
        .thenReturn(
            UploadSessionData.builder()
                .uploadId("ret-1")
                .ownerId(7L)
                .storageType("RETURNS")
                .bucket("reviews")
                .objectKey("returns/users/7/ret-1-proof.png")
                .status(UploadSessionData.STATUS_COMPLETED)
                .build());

    storageFileService.cleanupExpiredPendingUploads();

    verify(minioStorageService, never()).deleteObject(anyString(), anyString());
    verify(tokenRedisService, never()).deleteUploadSession("ret-1");
  }

  @Test
  void svgMimeType_isRejectedToPreventStoredXss() {
    User admin = User.builder().userId(1L).role(Role.ADMIN).build();
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(admin);

    PresignedUploadRequest svgReq =
        PresignedUploadRequest.builder()
            .storageType("PRODUCTS")
            .files(
                List.of(
                    PresignedUploadRequest.FileItem.builder()
                        .fileName("xss.svg")
                        .contentType("image/svg+xml")
                        .fileSize(512L)
                        .build()))
            .build();

    assertThatThrownBy(() -> storageFileService.generatePresignedUrls(svgReq))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.STORAGE_INVALID_FILE);
    assertThat(
            StorageFileService.isValidImageMagicBytes(
                "<svg onload=alert(1)>".getBytes(), "image/svg+xml"))
        .isFalse();
    verifyNoInteractions(minioStorageService);
  }

  @Test
  void confirmUpload_rejectsConcurrentDuplicateWhenClaimAlreadyHeld() {
    when(securityHelper.getCurrentUser()).thenReturn(customer);
    String key = "users/7/up-dup-anh.jpg";
    when(tokenRedisService.getUploadSession("up-dup"))
        .thenReturn(
            UploadSessionData.builder()
                .uploadId("up-dup")
                .ownerId(7L)
                .storageType("REVIEWS")
                .bucket("reviews")
                .objectKey(key)
                .contentType("image/jpeg")
                .expectedSize(2048L)
                .status(UploadSessionData.STATUS_PENDING)
                .presignedExpiresAtMillis(System.currentTimeMillis() + 60_000L)
                .build());
    when(tokenRedisService.tryClaimUploadConfirm("up-dup")).thenReturn(false);

    assertThatThrownBy(
            () ->
                storageFileService.confirmUpload(
                    ConfirmUploadRequest.builder().uploadId("up-dup").objectKey(key).build()))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.STORAGE_SESSION_INVALID);

    verifyNoInteractions(minioStorageService);
    verify(tokenRedisService, never()).releaseUploadConfirmClaim("up-dup");
  }

  @Test
  void confirmUpload_brandLogoReplacement_deletesOldObjectDirectlyAfterTxCommit() {
    BrandRepository brandRepository = mock(BrandRepository.class);
    StorageFileService brandStorageService =
        new StorageFileService(
            minioStorageService,
            tokenRedisService,
            new MinioProperties(),
            securityHelper,
            productRepository,
            productImageRepository,
            brandRepository);

    User admin = User.builder().userId(1L).role(Role.ADMIN).build();
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(admin);

    String newKey = "brands/5/up-brand-new.png";
    String oldLogoUrl = "http://localhost:9000/brands/brands/5/old-logo.png";
    String newCanonicalUrl = "http://localhost:9000/brands/" + newKey;

    when(tokenRedisService.getUploadSession("up-brand"))
        .thenReturn(
            UploadSessionData.builder()
                .uploadId("up-brand")
                .ownerId(1L)
                .brandId(5L)
                .storageType("BRANDS")
                .bucket("brands")
                .objectKey(newKey)
                .canonicalUrl(newCanonicalUrl)
                .contentType("image/png")
                .expectedSize(1024L)
                .status(UploadSessionData.STATUS_PENDING)
                .presignedExpiresAtMillis(System.currentTimeMillis() + 60_000L)
                .build());
    when(tokenRedisService.tryClaimUploadConfirm("up-brand")).thenReturn(true);
    when(minioStorageService.statObject("brands", newKey))
        .thenReturn(Optional.of(new MinioStorageService.ObjectMetadata(1024L, "etag", "image/png")));
    when(minioStorageService.readObjectHeader("brands", newKey, 16))
        .thenReturn(
            new byte[] {
              (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 0, 0, 0, 0
            });
    when(minioStorageService.extractObjectKey("brands", oldLogoUrl))
        .thenReturn("brands/5/old-logo.png");

    Brand brand = Brand.builder().brandId(5L).logoUrl(oldLogoUrl).build();
    when(brandRepository.findById(5L)).thenReturn(Optional.of(brand));

    StorageFileResponse res =
        brandStorageService.confirmUpload(
            ConfirmUploadRequest.builder().uploadId("up-brand").objectKey(newKey).build());

    assertThat(res.getStatus()).isEqualTo(UploadSessionData.STATUS_ATTACHED);
    assertThat(brand.getLogoUrl()).isEqualTo(newCanonicalUrl);
    verify(brandRepository).save(brand);
    verify(tokenRedisService).deleteUploadSession("up-brand");
    verify(minioStorageService).deleteObject("brands", "brands/5/old-logo.png");
  }
}
