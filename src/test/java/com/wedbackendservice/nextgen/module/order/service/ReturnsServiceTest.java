package com.wedbackendservice.nextgen.module.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.outbox.service.OutboxService;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.security.TokenRedisService;
import com.wedbackendservice.nextgen.module.inventory.entity.Inventory;
import com.wedbackendservice.nextgen.module.inventory.entity.InventoryTransaction;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryTransactionRepository;
import com.wedbackendservice.nextgen.module.notification.entity.Notification;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.notification.repository.NotificationRepository;
import com.wedbackendservice.nextgen.module.order.dto.client.request.BankInfoRequest;
import com.wedbackendservice.nextgen.module.order.dto.client.request.CreateReturnRequest;
import com.wedbackendservice.nextgen.module.order.dto.client.request.ReturnItemRequest;
import com.wedbackendservice.nextgen.module.order.dto.client.response.CreateReturnResponse;
import com.wedbackendservice.nextgen.module.order.dto.portal.request.InspectReturnRequest;
import com.wedbackendservice.nextgen.module.order.dto.portal.request.RestockItemRequest;
import com.wedbackendservice.nextgen.module.order.dto.portal.response.AdminReturnItemResponse;
import com.wedbackendservice.nextgen.module.order.dto.portal.response.AdminReturnListResponse;
import com.wedbackendservice.nextgen.module.order.dto.portal.response.InspectReturnResponse;
import com.wedbackendservice.nextgen.module.order.entity.Order;
import com.wedbackendservice.nextgen.module.order.entity.OrderItem;
import com.wedbackendservice.nextgen.module.order.entity.OrderStatusHistory;
import com.wedbackendservice.nextgen.module.order.entity.ReturnRequest;
import com.wedbackendservice.nextgen.module.order.repository.OrderItemRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderStatusHistoryRepository;
import com.wedbackendservice.nextgen.module.order.repository.ReturnRequestRepository;
import com.wedbackendservice.nextgen.module.payment.entity.Payment;
import com.wedbackendservice.nextgen.module.payment.repository.PaymentRepository;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import com.wedbackendservice.nextgen.module.voucher.entity.Voucher;
import com.wedbackendservice.nextgen.module.voucher.repository.VoucherRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ReturnsServiceTest {

  @Mock private ReturnRequestRepository returnRequestRepository;

  @Mock private OrderRepository orderRepository;

  @Mock private OrderItemRepository orderItemRepository;

  @Mock private InventoryRepository inventoryRepository;

  @Mock private InventoryTransactionRepository inventoryTransactionRepository;

  @Mock private ProductVariantRepository productVariantRepository;

  @Mock private PaymentRepository paymentRepository;

  @Mock private AuditLogRepository auditLogRepository;

  @Mock private OrderStatusHistoryRepository orderStatusHistoryRepository;

  @Mock private NotificationRepository notificationRepository;

  @Mock private VoucherRepository voucherRepository;

  @Mock private SecurityHelper securityHelper;

  @Mock private OutboxService outboxService;

  @Mock private TokenRedisService tokenRedisService;

  @Spy private ObjectMapper objectMapper = new ObjectMapper();

  @InjectMocks private ReturnsService returnsService;

  private User testUser;
  private User staffUser;
  private Order testOrder;

  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(returnsService, "tokenRedisService", tokenRedisService);
    testUser =
        User.builder()
            .userId(105L)
            .fullName("Trần Thu Huyền")
            .phone("0987654321")
            .email("huyen@gmail.com")
            .role(Role.CUSTOMER)
            .build();

    staffUser =
        User.builder()
            .userId(201L)
            .fullName("Hoàng Kỹ Thuật")
            .email("hoang.kythuat@phoneshop.vn")
            .role(Role.STAFF)
            .build();

    testOrder =
        Order.builder()
            .orderId(210L)
            .orderCode("ORD-20261102-004")
            .user(testUser)
            .status("COMPLETED")
            .paymentMethod("BANK_TRANSFER")
            .paymentStatus("PAID")
            .totalAmount(BigDecimal.valueOf(29990000))
            .finalAmount(BigDecimal.valueOf(29990000))
            .completedAt(LocalDateTime.now().minusDays(5))
            .build();
    lenient().when(orderRepository.findByIdForUpdate(210L)).thenReturn(Optional.of(testOrder));
  }

  @Test
  @DisplayName("Tạo yêu cầu đổi trả thành công trong vòng 30 ngày")
  void createReturn_Success() {
    when(securityHelper.getCurrentUser()).thenReturn(testUser);
    when(orderRepository.findByIdForUpdate(210L)).thenReturn(Optional.of(testOrder));
    when(returnRequestRepository.existsByOrder_OrderIdAndStatusIn(eq(210L), anyCollection()))
        .thenReturn(false);

    ReturnRequest saved =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .reason("Màn hình xuất hiện sọc xanh sau 5 ngày sử dụng")
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();

    when(returnRequestRepository.save(any(ReturnRequest.class))).thenReturn(saved);

    CreateReturnRequest request =
        CreateReturnRequest.builder()
            .orderId(210L)
            .reason("Màn hình xuất hiện sọc xanh sau 5 ngày sử dụng")
            .evidenceImages(List.of("https://phoneshop.vn/uploads/soc.jpg"))
            .build();

    CreateReturnResponse response = returnsService.createReturn(request);

    assertThat(response).isNotNull();
    assertThat(response.getReturnId()).isEqualTo(35L);
    assertThat(response.getStatus()).isEqualTo("PENDING");
    assertThat(response.getOrderCode()).isEqualTo("ORD-20261102-004");
    assertThat(response.getRequestedBy()).isEqualTo(105L);
    verify(orderRepository).findByIdForUpdate(210L);
    verify(orderRepository, never()).findById(anyLong());
    verify(auditLogRepository, times(1))
        .log(
            eq(testUser), eq("CREATE_RETURN_REQUEST"), anyString(), eq(35L), isNull(), anyString());
  }

  @Test
  @DisplayName("Tạo yêu cầu đổi trả thất bại khi đơn hàng quá hạn 30 ngày")
  void createReturn_Expired() {
    when(securityHelper.getCurrentUser()).thenReturn(testUser);

    Order oldOrder =
        Order.builder()
            .orderId(211L)
            .user(testUser)
            .status("COMPLETED")
            .completedAt(LocalDateTime.now().minusDays(35))
            .build();
    when(orderRepository.findByIdForUpdate(211L)).thenReturn(Optional.of(oldOrder));

    CreateReturnRequest request =
        CreateReturnRequest.builder()
            .orderId(211L)
            .reason("Máy pin tụt nhanh")
            .evidenceImages(List.of("https://phoneshop.vn/uploads/pin.jpg"))
            .build();

    assertThatThrownBy(() -> returnsService.createReturn(request))
        .isInstanceOf(AppException.class)
        .satisfies(
            e ->
                assertThat(((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.RETURN_PERIOD_EXPIRED));
  }

  @Test
  @DisplayName("Tạo yêu cầu đổi trả đơn hàng COD bắt buộc có thông tin tài khoản ngân hàng")
  void createReturn_CodRequiresBankInfo() {
    when(securityHelper.getCurrentUser()).thenReturn(testUser);

    Order codOrder =
        Order.builder()
            .orderId(212L)
            .user(testUser)
            .status("COMPLETED")
            .paymentMethod("COD")
            .completedAt(LocalDateTime.now().minusDays(2))
            .build();
    when(orderRepository.findByIdForUpdate(212L)).thenReturn(Optional.of(codOrder));
    when(returnRequestRepository.existsByOrder_OrderIdAndStatusIn(eq(212L), anyCollection()))
        .thenReturn(false);

    CreateReturnRequest request =
        CreateReturnRequest.builder()
            .orderId(212L)
            .reason("Máy bị lỗi loa trong")
            .evidenceImages(List.of("https://phoneshop.vn/uploads/loa.jpg"))
            .bankInfo(null)
            .build();

    assertThatThrownBy(() -> returnsService.createReturn(request))
        .isInstanceOf(AppException.class)
        .satisfies(
            e ->
                assertThat(((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.RETURN_BANK_INFO_REQUIRED));
  }

  @Test
  @DisplayName("Tạo yêu cầu đổi trả COD hợp lệ khi có đầy đủ tài khoản ngân hàng")
  void createReturn_CodWithBankInfo_Success() {
    when(securityHelper.getCurrentUser()).thenReturn(testUser);

    Order codOrder =
        Order.builder()
            .orderId(212L)
            .orderCode("ORD-COD-001")
            .user(testUser)
            .status("COMPLETED")
            .paymentMethod("COD")
            .completedAt(LocalDateTime.now().minusDays(2))
            .build();
    when(orderRepository.findByIdForUpdate(212L)).thenReturn(Optional.of(codOrder));
    when(returnRequestRepository.existsByOrder_OrderIdAndStatusIn(eq(212L), anyCollection()))
        .thenReturn(false);

    ReturnRequest saved =
        ReturnRequest.builder()
            .returnId(36L)
            .order(codOrder)
            .requestedBy(testUser)
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();
    when(returnRequestRepository.save(any(ReturnRequest.class))).thenReturn(saved);

    CreateReturnRequest request =
        CreateReturnRequest.builder()
            .orderId(212L)
            .reason("Máy bị lỗi loa trong")
            .evidenceImages(List.of("https://phoneshop.vn/uploads/loa.jpg"))
            .bankInfo(
                BankInfoRequest.builder()
                    .bankName("Vietcombank")
                    .accountNumber("0123456789")
                    .accountHolder("TRAN THU HUYEN")
                    .build())
            .build();

    CreateReturnResponse response = returnsService.createReturn(request);

    assertThat(response).isNotNull();
    assertThat(response.getReturnId()).isEqualTo(36L);
  }

  @Test
  @DisplayName(
      "Tạo yêu cầu đổi trả cho sản phẩm thứ 2 thành công khi sản phẩm thứ 1 đã có phiếu hoàn")
  void createReturn_SecondItem_Success() {
    when(securityHelper.getCurrentUser()).thenReturn(testUser);
    when(orderRepository.findByIdForUpdate(210L)).thenReturn(Optional.of(testOrder));
    ProductVariant v102 = ProductVariant.builder().variantId(102L).sku("IP15PM-256-TI").build();
    when(orderItemRepository.findByOrderId(210L))
        .thenReturn(
            List.of(
                OrderItem.builder()
                    .orderItemId(2L)
                    .order(testOrder)
                    .variant(v102)
                    .productNameSnapshot("iPhone 15 Pro Max")
                    .skuSnapshot("IP15PM-256-TI")
                    .price(BigDecimal.valueOf(28990000))
                    .quantity(1)
                    .build()));

    ReturnRequest firstItemReturn =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .reason("[Yêu cầu hoàn trả một phần: Điện thoại iphone 19 (x1)] - Lỗi màn hình")
            .requestedItems(
                "[{\"variantId\":101,\"productName\":\"Điện thoại iphone 19\",\"sku\":\"IPS3\",\"quantity\":1,\"unitPrice\":28000000}]")
            .status("APPROVED")
            .createdAt(LocalDateTime.now().minusDays(1))
            .build();

    when(returnRequestRepository.findByOrder_OrderIdInOrderByCreatedAtDesc(anyCollection()))
        .thenReturn(List.of(firstItemReturn));

    ReturnRequest secondItemReturn =
        ReturnRequest.builder()
            .returnId(36L)
            .order(testOrder)
            .requestedBy(testUser)
            .reason("[Yêu cầu hoàn trả một phần: iPhone 15 Pro Max (x1)] - Lỗi pin")
            .requestedItems(
                "[{\"variantId\":102,\"productName\":\"iPhone 15 Pro Max\",\"sku\":\"IP15PM-256-TI\",\"quantity\":1,\"unitPrice\":28990000}]")
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();

    when(returnRequestRepository.save(any(ReturnRequest.class))).thenReturn(secondItemReturn);

    CreateReturnRequest request =
        CreateReturnRequest.builder()
            .orderId(210L)
            .reason("[Yêu cầu hoàn trả một phần: iPhone 15 Pro Max (x1)] - Lỗi pin")
            .evidenceImages(List.of("https://phoneshop.vn/uploads/pin.jpg"))
            .items(
                List.of(
                    com.wedbackendservice.nextgen.module.order.dto.client.request.ReturnItemRequest
                        .builder()
                        .variantId(102L)
                        .productName("iPhone 15 Pro Max")
                        .sku("IP15PM-256-TI")
                        .quantity(1)
                        .unitPrice(BigDecimal.valueOf(28990000))
                        .build()))
            .build();

    CreateReturnResponse response = returnsService.createReturn(request);

    assertThat(response).isNotNull();
    assertThat(response.getReturnId()).isEqualTo(36L);
    assertThat(response.getStatus()).isEqualTo("PENDING");
  }

  @Test
  @DisplayName("Tạo yêu cầu đổi trả thành công khi yêu cầu trước đó đã bị bác bỏ (REJECTED)")
  void createReturn_AfterRejected_Success() {
    when(securityHelper.getCurrentUser()).thenReturn(testUser);
    when(orderRepository.findByIdForUpdate(210L)).thenReturn(Optional.of(testOrder));
    ProductVariant v102 = ProductVariant.builder().variantId(102L).sku("IP15PM-256-TI").build();
    when(orderItemRepository.findByOrderId(210L))
        .thenReturn(
            List.of(
                OrderItem.builder()
                    .orderItemId(2L)
                    .order(testOrder)
                    .variant(v102)
                    .productNameSnapshot("iPhone 15 Pro Max")
                    .skuSnapshot("IP15PM-256-TI")
                    .price(BigDecimal.valueOf(28990000))
                    .quantity(1)
                    .build()));

    ReturnRequest rejectedReturn =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .reason("[Yêu cầu hoàn trả một phần: iPhone 15 Pro Max (x1)] - Lỗi pin")
            .requestedItems(
                "[{\"variantId\":102,\"productName\":\"iPhone 15 Pro Max\",\"sku\":\"IP15PM-256-TI\",\"quantity\":1,\"unitPrice\":28990000}]")
            .status("REJECTED")
            .rejectReason("Chưa cung cấp đủ video mở hộp")
            .createdAt(LocalDateTime.now().minusDays(1))
            .build();

    when(returnRequestRepository.findByOrder_OrderIdInOrderByCreatedAtDesc(anyCollection()))
        .thenReturn(List.of(rejectedReturn));

    ReturnRequest newReturn =
        ReturnRequest.builder()
            .returnId(37L)
            .order(testOrder)
            .requestedBy(testUser)
            .reason(
                "[Yêu cầu hoàn trả một phần: iPhone 15 Pro Max (x1)] - Lỗi pin (đã bổ sung video)")
            .requestedItems(
                "[{\"variantId\":102,\"productName\":\"iPhone 15 Pro Max\",\"sku\":\"IP15PM-256-TI\",\"quantity\":1,\"unitPrice\":28990000}]")
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();

    when(returnRequestRepository.save(any(ReturnRequest.class))).thenReturn(newReturn);

    CreateReturnRequest request =
        CreateReturnRequest.builder()
            .orderId(210L)
            .reason(
                "[Yêu cầu hoàn trả một phần: iPhone 15 Pro Max (x1)] - Lỗi pin (đã bổ sung video)")
            .evidenceImages(List.of("https://phoneshop.vn/uploads/pin2.jpg"))
            .items(
                List.of(
                    com.wedbackendservice.nextgen.module.order.dto.client.request.ReturnItemRequest
                        .builder()
                        .variantId(102L)
                        .productName("iPhone 15 Pro Max")
                        .sku("IP15PM-256-TI")
                        .quantity(1)
                        .unitPrice(BigDecimal.valueOf(28990000))
                        .build()))
            .build();

    CreateReturnResponse response = returnsService.createReturn(request);

    assertThat(response).isNotNull();
    assertThat(response.getReturnId()).isEqualTo(37L);
    assertThat(response.getStatus()).isEqualTo("PENDING");
  }

  @Test
  @DisplayName(
      "Thẩm định Chấp thuận (APPROVED): Cập nhật trạng thái, Hoàn kho MB04 và Kích hoạt hoàn tiền")
  void inspectReturn_Approved_With_MB04_And_Refund() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);

    ReturnRequest pendingReturn =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .status("PENDING")
            .build();

    when(returnRequestRepository.findByIdForUpdate(35L)).thenReturn(Optional.of(pendingReturn));

    ProductVariant variant = ProductVariant.builder().variantId(101L).sku("IP15PM-256-TI").build();
    when(productVariantRepository.findById(101L)).thenReturn(Optional.of(variant));

    OrderItem orderItem =
        OrderItem.builder().orderItemId(1L).order(testOrder).variant(variant).quantity(1).build();
    when(orderItemRepository.findByOrderId(210L)).thenReturn(List.of(orderItem));

    Inventory inventory =
        Inventory.builder()
            .inventoryId(1L)
            .variant(variant)
            .quantity(8)
            .reservedQuantity(5)
            .minThreshold(5)
            .build();
    when(inventoryRepository.findWithLockByVariantId(101L)).thenReturn(Optional.of(inventory));
    when(inventoryRepository.increaseQuantityAtomic(eq(101L), eq(1), any(LocalDateTime.class)))
        .thenReturn(1);

    InspectReturnRequest request =
        InspectReturnRequest.builder()
            .status("APPROVED")
            .inspectionResult("Xác nhận lỗi panel")
            .refundAmount(BigDecimal.valueOf(29990000))
            .restockItems(List.of(RestockItemRequest.builder().variantId(101L).quantity(1).build()))
            .build();

    InspectReturnResponse response = returnsService.inspectReturn(35L, request);

    assertThat(response).isNotNull();
    assertThat(response.getStatus()).isEqualTo("APPROVED");
    assertThat(response.getInspectedBy()).isEqualTo("hoang.kythuat@phoneshop.vn");
    assertThat(response.getRefundAmount()).isEqualByComparingTo(BigDecimal.valueOf(29990000));
    assertThat(response.getInventoryRestock()).isNotNull();
    assertThat(response.getInventoryRestock().getFormCode()).isEqualTo("MB04");
    assertThat(response.getInventoryRestock().getTxnType()).isEqualTo("RETURN");
    assertThat(response.getInventoryRestock().getRestockedItems()).hasSize(1);
    assertThat(response.getInventoryRestock().getRestockedItems().get(0).getNewOnHandQty())
        .isEqualTo(9);
    assertThat(response.getInventoryRestock().getRestockedItems().get(0).getNewAvailableQty())
        .isEqualTo(4);

    verify(returnRequestRepository).findByIdForUpdate(35L);
    verify(returnRequestRepository, never()).findById(anyLong());
    verify(returnRequestRepository, times(1)).saveAndFlush(pendingReturn);
    verify(inventoryRepository, times(1))
        .increaseQuantityAtomic(eq(101L), eq(1), any(LocalDateTime.class));
    verify(inventoryTransactionRepository, times(1)).save(any(InventoryTransaction.class));
    verify(paymentRepository, times(1)).save(any(Payment.class));
    verify(orderStatusHistoryRepository, times(1)).save(any(OrderStatusHistory.class));
    verify(notificationRepository, times(1)).save(any(Notification.class));
  }

  @Test
  @DisplayName("Thẩm định Chấp thuận thất bại khi số tiền hoàn vượt quá giá trị đơn hàng")
  void inspectReturn_RefundExceedsOrderFinalAmount() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);

    ReturnRequest pendingReturn =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .status("PENDING")
            .build();
    when(returnRequestRepository.findByIdForUpdate(35L)).thenReturn(Optional.of(pendingReturn));

    InspectReturnRequest request =
        InspectReturnRequest.builder()
            .status("APPROVED")
            .inspectionResult("Lỗi nhà sản xuất")
            .refundAmount(BigDecimal.valueOf(50000000)) // exceeds testOrder finalAmount 29990000
            .restockItems(List.of(RestockItemRequest.builder().variantId(101L).quantity(1).build()))
            .build();

    assertThatThrownBy(() -> returnsService.inspectReturn(35L, request))
        .isInstanceOf(AppException.class)
        .satisfies(
            e ->
                assertThat(((AppException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
  }

  @Test
  @DisplayName(
      "Thẩm định Chấp thuận thất bại khi số tiền hoàn vượt quá số tiền còn lại sau lần hoàn trước")
  void inspectReturn_RefundExceedsCumulativeRemaining_ThrowsException() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);

    // Đơn hàng 29.990.000đ, đã hoàn 20.000.000đ ở phiếu khác (returnId 34)
    ReturnRequest previousApprovedReturn =
        ReturnRequest.builder()
            .returnId(34L)
            .order(testOrder)
            .status("APPROVED")
            .refundAmount(BigDecimal.valueOf(20000000))
            .build();
    when(returnRequestRepository.findByOrder_OrderIdInOrderByCreatedAtDesc(List.of(210L)))
        .thenReturn(List.of(previousApprovedReturn));

    ReturnRequest pendingReturn =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .status("PENDING")
            .build();
    when(returnRequestRepository.findByIdForUpdate(35L)).thenReturn(Optional.of(pendingReturn));

    // Yêu cầu hoàn thêm 15.000.000đ (20tr + 15tr = 35tr > 29.99tr)
    InspectReturnRequest request =
        InspectReturnRequest.builder()
            .status("APPROVED")
            .inspectionResult("Lỗi camera")
            .refundAmount(BigDecimal.valueOf(15000000))
            .restockItems(List.of(RestockItemRequest.builder().variantId(101L).quantity(1).build()))
            .build();

    assertThatThrownBy(() -> returnsService.inspectReturn(35L, request))
        .isInstanceOf(AppException.class)
        .satisfies(
            e ->
                assertThat(((AppException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
  }

  @Test
  @DisplayName("Thẩm định Chấp thuận hoàn toàn bộ đơn có voucher thì không hoàn lại lượt dùng voucher")
  void inspectReturn_FullRefund_DoesNotDecrementVoucherCount() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);

    Voucher testVoucher =
        Voucher.builder().voucherId(99L).voucherCode("GIAM200K").usedCount(5).build();
    testOrder.setVoucher(testVoucher);

    ReturnRequest pendingReturn =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .status("PENDING")
            .build();
    when(returnRequestRepository.findByIdForUpdate(35L)).thenReturn(Optional.of(pendingReturn));
    when(returnRequestRepository.findByOrder_OrderIdInOrderByCreatedAtDesc(List.of(210L)))
        .thenReturn(List.of(pendingReturn));

    ProductVariant variant = ProductVariant.builder().variantId(101L).sku("IP15PM").build();
    OrderItem orderItem = OrderItem.builder().variant(variant).quantity(1).build();
    when(orderItemRepository.findByOrderId(210L)).thenReturn(List.of(orderItem));
    when(productVariantRepository.findById(101L)).thenReturn(Optional.of(variant));

    Inventory inv = Inventory.builder().quantity(10).reservedQuantity(0).build();
    when(inventoryRepository.findWithLockByVariantId(101L)).thenReturn(Optional.of(inv));
    when(inventoryRepository.increaseQuantityAtomic(eq(101L), eq(1), any(LocalDateTime.class)))
        .thenReturn(1);

    InspectReturnRequest request =
        InspectReturnRequest.builder()
            .status("APPROVED")
            .inspectionResult("Lỗi màn hình hoàn toàn bộ")
            .refundAmount(BigDecimal.valueOf(29990000)) // Hoàn 100%
            .restockItems(List.of(RestockItemRequest.builder().variantId(101L).quantity(1).build()))
            .build();

    InspectReturnResponse response = returnsService.inspectReturn(35L, request);

    assertThat(response).isNotNull();
    assertThat(response.getStatus()).isEqualTo("APPROVED");
    verify(voucherRepository, never()).decrementUsedCountAtomic(anyLong());
  }

  @Test
  @DisplayName("Thẩm định Chấp thuận thất bại khi sản phẩm hoàn kho không có trong đơn hàng")
  void inspectReturn_VariantNotInOrder() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);

    ReturnRequest pendingReturn =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .status("PENDING")
            .build();
    when(returnRequestRepository.findByIdForUpdate(35L)).thenReturn(Optional.of(pendingReturn));

    ProductVariant variant101 = ProductVariant.builder().variantId(101L).build();
    OrderItem orderItem =
        OrderItem.builder()
            .orderItemId(1L)
            .order(testOrder)
            .variant(variant101)
            .quantity(1)
            .build();
    when(orderItemRepository.findByOrderId(210L)).thenReturn(List.of(orderItem));

    InspectReturnRequest request =
        InspectReturnRequest.builder()
            .status("APPROVED")
            .inspectionResult("Lỗi")
            .refundAmount(BigDecimal.valueOf(1000000))
            .restockItems(List.of(RestockItemRequest.builder().variantId(999L).quantity(1).build()))
            .build();

    assertThatThrownBy(() -> returnsService.inspectReturn(35L, request))
        .isInstanceOf(AppException.class)
        .satisfies(
            e ->
                assertThat(((AppException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
  }

  @Test
  @DisplayName("Thẩm định Từ chối (REJECTED) không tác động kho")
  void inspectReturn_Rejected() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);

    ReturnRequest pendingReturn =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .status("PENDING")
            .build();

    when(returnRequestRepository.findByIdForUpdate(35L)).thenReturn(Optional.of(pendingReturn));

    InspectReturnRequest request =
        InspectReturnRequest.builder()
            .status("REJECTED")
            .inspectionResult("Máy có dấu hiệu rơi vỡ, nứt kính lưng và cấn móp nặng góc máy")
            .rejectReason("Lỗi do người sử dụng làm rơi vỡ, từ chối chính sách bảo hành/đổi trả.")
            .build();

    InspectReturnResponse response = returnsService.inspectReturn(35L, request);

    assertThat(response).isNotNull();
    assertThat(response.getStatus()).isEqualTo("REJECTED");
    assertThat(response.getRejectReason()).contains("rơi vỡ");
    assertThat(response.getInventoryRestocked()).isFalse();

    verifyNoInteractions(inventoryRepository);
    verifyNoInteractions(paymentRepository);
    verify(returnRequestRepository).findByIdForUpdate(35L);
    verify(returnRequestRepository, never()).findById(anyLong());
    verify(returnRequestRepository, times(1)).saveAndFlush(pendingReturn);
    verify(orderStatusHistoryRepository, times(1)).save(any(OrderStatusHistory.class));
    verify(notificationRepository, times(1)).save(any(Notification.class));
    verify(auditLogRepository, times(1))
        .log(eq(staffUser), eq("RETURN_REJECTED"), anyString(), eq(35L), anyString(), anyString());
  }

  @Test
  @DisplayName("Không được phép thẩm định lại yêu cầu đổi trả đã kết luận")
  void inspectReturn_AlreadyProcessed() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);

    ReturnRequest approvedReturn = ReturnRequest.builder().returnId(35L).status("APPROVED").build();

    when(returnRequestRepository.findByIdForUpdate(35L)).thenReturn(Optional.of(approvedReturn));

    InspectReturnRequest request =
        InspectReturnRequest.builder()
            .status("REJECTED")
            .inspectionResult("Từ chối lại")
            .rejectReason("Lý do khác")
            .build();

    assertThatThrownBy(() -> returnsService.inspectReturn(35L, request))
        .isInstanceOf(AppException.class)
        .satisfies(
            e ->
                assertThat(((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.RETURN_ALREADY_PROCESSED));

    verify(returnRequestRepository).findByIdForUpdate(35L);
    verify(returnRequestRepository, never()).findById(anyLong());
    verify(returnRequestRepository, never()).saveAndFlush(any());
    verifyNoInteractions(inventoryRepository);
    verifyNoInteractions(paymentRepository);
  }

  @Test
  @DisplayName("Lấy danh sách yêu cầu đổi trả phân trang và thống kê")
  void getAdminReturns_Success() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);

    ReturnRequest ret =
        ReturnRequest.builder()
            .returnId(35L)
            .order(testOrder)
            .requestedBy(testUser)
            .reason("Màn hình sọc")
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();

    when(returnRequestRepository.findAll(any(Specification.class), any(Pageable.class)))
        .thenReturn(new PageImpl<>(List.of(ret)));
    when(returnRequestRepository.countByStatusGrouped())
        .thenReturn(
            List.of(
                new Object[] {"PENDING", 3L},
                new Object[] {"INSPECTING", 2L},
                new Object[] {"APPROVED", 42L},
                new Object[] {"REJECTED", 8L}));

    AdminReturnListResponse response =
        returnsService.getAdminReturns(1, 20, "PENDING", null, "createdAt", "desc");

    assertThat(response).isNotNull();
    assertThat(response.getItems()).hasSize(1);
    assertThat(response.getSummary().getTotalPending()).isEqualTo(5L);
    assertThat(response.getSummary().getTotalApproved()).isEqualTo(42L);
    assertThat(response.getSummary().getTotalRejected()).isEqualTo(8L);
    assertThat(response.getPagination().getTotalItems()).isEqualTo(1L);
  }

  @Test
  @DisplayName(
      "Hoàn trả 60% giá trị đơn không bị double-count khi repository trả về bản ghi vừa flush APPROVED, và vẫn cho phép trả tiếp 40% còn lại")
  void inspectReturn_Partial60PercentThenRemaining40Percent_DoesNotDoubleCount() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);

    Order order30M =
        Order.builder()
            .orderId(300L)
            .orderCode("ORD-30M")
            .user(testUser)
            .status("COMPLETED")
            .paymentMethod("BANK_TRANSFER")
            .paymentStatus("PAID")
            .totalAmount(BigDecimal.valueOf(30_000_000))
            .finalAmount(BigDecimal.valueOf(30_000_000))
            .completedAt(LocalDateTime.now().minusDays(2))
            .build();

    ProductVariant variant1 = ProductVariant.builder().variantId(101L).sku("SKU-1").build();
    ProductVariant variant2 = ProductVariant.builder().variantId(102L).sku("SKU-2").build();

    when(orderRepository.findByIdForUpdate(300L)).thenReturn(Optional.of(order30M));
    when(orderItemRepository.findByOrderId(300L))
        .thenReturn(
            List.of(
                OrderItem.builder().orderItemId(1L).order(order30M).variant(variant1).quantity(1).build(),
                OrderItem.builder().orderItemId(2L).order(order30M).variant(variant2).quantity(1).build()));
    when(productVariantRepository.findById(101L)).thenReturn(Optional.of(variant1));
    when(productVariantRepository.findById(102L)).thenReturn(Optional.of(variant2));
    when(inventoryRepository.findWithLockByVariantId(anyLong()))
        .thenReturn(
            Optional.of(Inventory.builder().inventoryId(1L).quantity(5).reservedQuantity(0).build()));
    when(inventoryRepository.increaseQuantityAtomic(anyLong(), eq(1), any(LocalDateTime.class)))
        .thenReturn(1);

    ReturnRequest firstReturn =
        ReturnRequest.builder()
            .returnId(1010L)
            .order(order30M)
            .requestedBy(testUser)
            .requestedItems(
                "[{\"variantId\":101,\"productName\":\"SP1\",\"sku\":\"SKU-1\",\"quantity\":1,\"unitPrice\":18000000}]")
            .status("PENDING")
            .build();
    when(returnRequestRepository.findByIdForUpdate(1010L)).thenReturn(Optional.of(firstReturn));
    // Simulate DB flush visibility: query returns the current return after saveAndFlush mutated it to APPROVED
    when(returnRequestRepository.findByOrder_OrderIdInOrderByCreatedAtDesc(List.of(300L)))
        .thenAnswer(inv -> List.of(firstReturn));

    InspectReturnResponse firstResp =
        returnsService.inspectReturn(
            1010L,
            InspectReturnRequest.builder()
                .status("APPROVED")
                .inspectionResult("Lỗi SP1")
                .refundAmount(BigDecimal.valueOf(18_000_000)) // 60%
                .restockItems(List.of(RestockItemRequest.builder().variantId(101L).quantity(1).build()))
                .build());

    assertThat(firstResp.getStatus()).isEqualTo("APPROVED");
    assertThat(order30M.getPaymentStatus()).isEqualTo("PARTIALLY_REFUNDED");

    // Customer creates second return for remaining 40% item
    when(securityHelper.getCurrentUser()).thenReturn(testUser);
    when(orderRepository.findByIdForUpdate(300L)).thenReturn(Optional.of(order30M));
    ReturnRequest secondReturn =
        ReturnRequest.builder()
            .returnId(1011L)
            .order(order30M)
            .requestedBy(testUser)
            .requestedItems(
                "[{\"variantId\":102,\"productName\":\"SP2\",\"sku\":\"SKU-2\",\"quantity\":1,\"unitPrice\":12000000}]")
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();
    when(returnRequestRepository.save(any(ReturnRequest.class))).thenReturn(secondReturn);

    CreateReturnResponse createdSecond =
        returnsService.createReturn(
            CreateReturnRequest.builder()
                .orderId(300L)
                .reason("Hoàn trả sản phẩm còn lại SP2 do lỗi")
                .evidenceImages(List.of("https://minio.local/reviews/returns/users/105/sp2.jpg"))
                .items(
                    List.of(
                        com.wedbackendservice.nextgen.module.order.dto.client.request.ReturnItemRequest
                            .builder()
                            .variantId(102L)
                            .productName("SP2")
                            .sku("SKU-2")
                            .quantity(1)
                            .unitPrice(BigDecimal.valueOf(12_000_000))
                            .build()))
                .build());
    assertThat(createdSecond.getReturnId()).isEqualTo(1011L);

    when(returnRequestRepository.findByIdForUpdate(1011L)).thenReturn(Optional.of(secondReturn));
    when(returnRequestRepository.findByOrder_OrderIdInOrderByCreatedAtDesc(List.of(300L)))
        .thenAnswer(inv -> List.of(secondReturn, firstReturn));

    InspectReturnResponse secondResp =
        returnsService.inspectReturn(
            1011L,
            InspectReturnRequest.builder()
                .status("APPROVED")
                .inspectionResult("Lỗi SP2")
                .refundAmount(BigDecimal.valueOf(12_000_000)) // remaining 40%
                .restockItems(List.of(RestockItemRequest.builder().variantId(102L).quantity(1).build()))
                .build());

    assertThat(secondResp.getStatus()).isEqualTo("APPROVED");
    assertThat(order30M.getPaymentStatus()).isEqualTo("REFUNDED");
  }

  @Test
  @DisplayName("Khách hàng xem danh sách yêu cầu đổi trả của chính mình qua getMyReturns")
  void getMyReturns_returnsCustomerRequestsWithoutCustomerPiiBlock() {
    when(securityHelper.getCurrentUser()).thenReturn(testUser);

    ReturnRequest ret =
        ReturnRequest.builder()
            .returnId(88L)
            .order(testOrder)
            .requestedBy(testUser)
            .reason("Lỗi màn hình")
            .evidenceImages("[\"https://minio.local/reviews/returns/users/105/img.jpg\"]")
            .status("APPROVED")
            .refundAmount(BigDecimal.valueOf(15_000_000))
            .inspectedBy(staffUser)
            .createdAt(LocalDateTime.now())
            .build();
    when(returnRequestRepository.findByRequestedBy_UserIdOrOrder_User_UserIdOrderByCreatedAtDesc(
            105L, 105L))
        .thenReturn(List.of(ret));
    when(orderItemRepository.findByOrderIdIn(List.of(210L))).thenReturn(List.of());

    List<AdminReturnItemResponse> myReturns = returnsService.getMyReturns();

    assertThat(myReturns).hasSize(1);
    assertThat(myReturns.get(0).getReturnId()).isEqualTo(88L);
    assertThat(myReturns.get(0).getOrderCode()).isEqualTo("ORD-20261102-004");
    assertThat(myReturns.get(0).getCustomer()).isNull();
    assertThat(myReturns.get(0).getRefundAmount()).isEqualByComparingTo(BigDecimal.valueOf(15_000_000));
  }

  @Test
  @DisplayName("createReturn dọn phiên upload evidenceUploadIds khi tokenRedisService có mặt")
  void createReturn_withEvidenceUploadIds_cleansUpRedisUploadSessions() {
    when(securityHelper.getCurrentUser()).thenReturn(testUser);
    when(orderRepository.findByIdForUpdate(210L)).thenReturn(Optional.of(testOrder));
    when(returnRequestRepository.existsByOrder_OrderIdAndStatusIn(eq(210L), anyCollection()))
        .thenReturn(false);

    ReturnRequest saved =
        ReturnRequest.builder()
            .returnId(90L)
            .order(testOrder)
            .requestedBy(testUser)
            .status("PENDING")
            .createdAt(LocalDateTime.now())
            .build();
    when(returnRequestRepository.save(any(ReturnRequest.class))).thenReturn(saved);

    CreateReturnRequest request =
        CreateReturnRequest.builder()
            .orderId(210L)
            .reason("Sản phẩm bị lỗi hiển thị khi nhận")
            .evidenceImages(List.of("http://localhost:9000/reviews/returns/users/105/up-1-a.jpg"))
            .evidenceUploadIds(List.of("up-1", "up-2", "up-1"))
            .build();

    CreateReturnResponse response = returnsService.createReturn(request);

    assertThat(response.getReturnId()).isEqualTo(90L);
    verify(tokenRedisService).deleteUploadSession("up-1");
    verify(tokenRedisService).deleteUploadSession("up-2");
    verify(tokenRedisService).removePendingUpload("up-1");
    verify(tokenRedisService).removePendingUpload("up-2");
  }

  @Test
  @DisplayName("Bug #9: validateApproval trừ số lượng đã restock của phiếu APPROVED trước đó")
  void inspectReturn_PartialRma_SubtractsPreviouslyRestockedQuantity() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);
    when(orderRepository.findByIdForUpdate(210L)).thenReturn(Optional.of(testOrder));

    ReturnRequest prevApproved =
        ReturnRequest.builder()
            .returnId(10L)
            .order(testOrder)
            .status("APPROVED")
            .refundAmount(BigDecimal.valueOf(10000000))
            .restockedItems("[{\"variantId\":1001,\"quantity\":1}]")
            .build();
    ReturnRequest currentPending =
        ReturnRequest.builder()
            .returnId(11L)
            .order(testOrder)
            .requestedBy(testUser)
            .status("PENDING")
            .build();

    when(returnRequestRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(currentPending));
    when(returnRequestRepository.findByOrder_OrderIdInOrderByCreatedAtDesc(List.of(210L)))
        .thenReturn(List.of(prevApproved, currentPending));

    ProductVariant v = ProductVariant.builder().variantId(1001L).sku("SKU-1001").build();
    OrderItem oi =
        OrderItem.builder()
            .orderItemId(1L)
            .order(testOrder)
            .variant(v)
            .quantity(2)
            .price(BigDecimal.valueOf(10000000))
            .build();
    when(orderItemRepository.findByOrderId(210L)).thenReturn(List.of(oi));

    InspectReturnRequest request =
        InspectReturnRequest.builder()
            .status("APPROVED")
            .refundAmount(BigDecimal.valueOf(10000000))
            .restockItems(List.of(RestockItemRequest.builder().variantId(1001L).quantity(2).build()))
            .build();

    assertThatThrownBy(() -> returnsService.inspectReturn(11L, request))
        .isInstanceOf(AppException.class)
        .extracting("errorCode")
        .isEqualTo(ErrorCode.INVALID_REQUEST);
  }

  @Test
  @DisplayName("Bug #23: createReturn đối chiếu OrderItem từ DB, từ chối variant ngoài đơn hoặc vượt số lượng")
  void createReturn_WithItems_SanitizesFromDbAndRejectsInvalidItems() {
    when(securityHelper.getCurrentUser()).thenReturn(testUser);
    when(orderRepository.findByIdForUpdate(210L)).thenReturn(Optional.of(testOrder));

    ProductVariant v = ProductVariant.builder().variantId(1001L).sku("SKU-REAL").build();
    OrderItem dbItem =
        OrderItem.builder()
            .orderItemId(1L)
            .order(testOrder)
            .variant(v)
            .productNameSnapshot("iPhone 15 Real")
            .skuSnapshot("SKU-REAL")
            .price(BigDecimal.valueOf(20000000))
            .quantity(1)
            .build();
    when(orderItemRepository.findByOrderId(210L)).thenReturn(List.of(dbItem));

    CreateReturnRequest badVariantReq =
        CreateReturnRequest.builder()
            .orderId(210L)
            .reason("Lỗi sản phẩm")
            .items(
                List.of(
                    ReturnItemRequest.builder()
                        .variantId(9999L)
                        .quantity(1)
                        .unitPrice(BigDecimal.valueOf(99999999))
                        .build()))
            .build();

    assertThatThrownBy(() -> returnsService.createReturn(badVariantReq))
        .isInstanceOf(AppException.class)
        .extracting("errorCode")
        .isEqualTo(ErrorCode.INVALID_REQUEST);

    when(returnRequestRepository.findByOrder_OrderIdInOrderByCreatedAtDesc(List.of(210L)))
        .thenReturn(List.of());
    when(returnRequestRepository.save(any(ReturnRequest.class)))
        .thenAnswer(
            inv -> {
              ReturnRequest r = inv.getArgument(0);
              r.setReturnId(91L);
              return r;
            });

    CreateReturnRequest tamperedReq =
        CreateReturnRequest.builder()
            .orderId(210L)
            .reason("Lỗi sản phẩm")
            .items(
                List.of(
                    ReturnItemRequest.builder()
                        .variantId(1001L)
                        .productName("Fake Name")
                        .sku("FAKE-SKU")
                        .quantity(1)
                        .unitPrice(BigDecimal.valueOf(99999999))
                        .build()))
            .build();

    CreateReturnResponse response = returnsService.createReturn(tamperedReq);
    assertThat(response.getReturnId()).isEqualTo(91L);

    ArgumentCaptor<ReturnRequest> captor = ArgumentCaptor.forClass(ReturnRequest.class);
    verify(returnRequestRepository).save(captor.capture());
    assertThat(captor.getValue().getRequestedItems()).contains("iPhone 15 Real");
    assertThat(captor.getValue().getRequestedItems()).contains("SKU-REAL");
    assertThat(captor.getValue().getRequestedItems()).contains("20000000");
    assertThat(captor.getValue().getRequestedItems()).doesNotContain("Fake Name");
  }
}
