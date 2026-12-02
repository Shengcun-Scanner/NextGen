package com.wedbackendservice.nextgen.module.notification.service;

import com.wedbackendservice.nextgen.core.security.TokenRedisService;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class StorageCleanupScheduler {

  private static final String CLEANUP_LOCK_KEY = "lock:storage:cleanup:expired-uploads";
  private static final Duration CLEANUP_LOCK_TTL = Duration.ofMinutes(4);

  private final StorageFileService storageFileService;

  @Autowired(required = false)
  private TokenRedisService tokenRedisService;

  @Scheduled(fixedDelayString = "${minio.cleanup-interval-ms:300000}")
  public void cleanupExpiredPendingUploads() {
    String lockToken = null;
    if (tokenRedisService != null) {
      lockToken = tokenRedisService.tryAcquireDistributedLock(CLEANUP_LOCK_KEY, CLEANUP_LOCK_TTL);
      if (lockToken == null) {
        log.debug("Skipped pending MinIO upload cleanup: another instance holds the lock");
        return;
      }
    }
    try {
      int cleaned = storageFileService.cleanupExpiredPendingUploads();
      if (cleaned > 0) {
        log.info("Cleaned up {} expired pending MinIO upload sessions", cleaned);
      }
    } catch (Exception e) {
      log.debug("Skipped pending MinIO upload cleanup: {}", e.getMessage());
    } finally {
      if (tokenRedisService != null && lockToken != null) {
        try {
          tokenRedisService.releaseDistributedLock(CLEANUP_LOCK_KEY, lockToken);
        } catch (Exception e) {
          log.debug("Failed to release pending MinIO upload cleanup lock: {}", e.getMessage());
        }
      }
    }
  }
}
