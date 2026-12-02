package com.wedbackendservice.nextgen.module.order.scheduler;

import com.wedbackendservice.nextgen.module.order.service.OrdersService;
import java.time.Duration;
import java.util.Collections;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class OrderExpirationScheduler {

  private static final String LOCK_KEY = "orders:expiration:lock";
  private static final Duration LOCK_TTL = Duration.ofSeconds(25);
  private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT =
      new DefaultRedisScript<>(
          "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
          Long.class);

  private final OrdersService ordersService;

  @Autowired(required = false)
  private StringRedisTemplate stringRedisTemplate;

  /**
   * Quét và tự động hủy các đơn hàng chờ thanh toán QR quá hạn (mặc định 30 phút), giải phóng số
   * lượng tồn kho đã giữ chỗ và hoàn lại lượt voucher. Mặc định chạy mỗi 30 giây.
   */
  @Scheduled(fixedDelayString = "${orders.cleanup-interval-ms:30000}")
  public void autoCancelExpiredOrders() {
    String lockToken = null;
    if (stringRedisTemplate != null) {
      try {
        lockToken = UUID.randomUUID().toString();
        Boolean acquired =
            stringRedisTemplate.opsForValue().setIfAbsent(LOCK_KEY, lockToken, LOCK_TTL);
        if (!Boolean.TRUE.equals(acquired)) {
          log.debug(
              "[OrderExpirationScheduler] Bỏ qua lượt quét do instance khác đang giữ Redis lock {}",
              LOCK_KEY);
          return;
        }
      } catch (Exception e) {
        log.warn(
            "[OrderExpirationScheduler] Không thể lấy Redis lock {}: {}",
            LOCK_KEY,
            e.getMessage());
        return;
      }
    }

    try {
      int cancelled = ordersService.cancelExpiredOrders();
      if (cancelled > 0) {
        log.info(
            "[OrderExpirationScheduler] Tự động hủy {} đơn hàng quá thời hạn thanh toán và giải phóng tồn kho giữ chỗ.",
            cancelled);
      }
    } catch (Exception e) {
      log.warn(
          "[OrderExpirationScheduler] Lỗi trong quá trình quét hủy đơn hàng quá hạn: {}",
          e.getMessage());
    } finally {
      if (stringRedisTemplate != null && lockToken != null) {
        try {
          stringRedisTemplate.execute(
              RELEASE_LOCK_SCRIPT, Collections.singletonList(LOCK_KEY), lockToken);
        } catch (Exception e) {
          log.warn(
              "[OrderExpirationScheduler] Lỗi giải phóng Redis lock {}: {}",
              LOCK_KEY,
              e.getMessage());
        }
      }
    }
  }
}
