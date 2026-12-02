package com.wedbackendservice.nextgen.module.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.module.inventory.entity.Inventory;
import com.wedbackendservice.nextgen.module.inventory.entity.InventoryTransaction;
import com.wedbackendservice.nextgen.module.inventory.entity.StockReservation;
import com.wedbackendservice.nextgen.module.inventory.enums.InventoryTransactionType;
import com.wedbackendservice.nextgen.module.inventory.enums.ReservationStatus;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryTransactionRepository;
import com.wedbackendservice.nextgen.module.inventory.repository.StockReservationRepository;
import com.wedbackendservice.nextgen.module.order.entity.Order;
import com.wedbackendservice.nextgen.module.order.entity.OrderItem;
import com.wedbackendservice.nextgen.module.order.repository.OrderItemRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderRepository;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

  @Mock private InventoryRepository inventoryRepository;
  @Mock private StockReservationRepository stockReservationRepository;
  @Mock private InventoryTransactionRepository inventoryTransactionRepository;
  @Mock private ProductVariantRepository productVariantRepository;
  @Mock private OrderRepository orderRepository;
  @Mock private OrderItemRepository orderItemRepository;

  @InjectMocks private InventoryService inventoryService;

  private Order order;
  private User operator;

  @BeforeEach
  void setUp() {
    order = Order.builder().orderId(500L).orderCode("ORD-500").status("CONFIRMED").build();
    operator = User.builder().userId(10L).fullName("Staff Kho").build();
  }

  @Test
  @DisplayName(
      "exportStockForOrder ném INSUFFICIENT_STOCK và không ghi MB03 / không xác nhận reservation khi deductStockAndReservedAtomic trả về 0")
  void exportStockForOrder_WhenDeductReturnsZero_ThrowsInsufficientStockAndDoesNotWriteMb03() {
    ProductVariant variant = ProductVariant.builder().variantId(101L).sku("SKU-101").build();
    StockReservation reservation =
        StockReservation.builder()
            .reservationId(1L)
            .order(order)
            .variant(variant)
            .quantity(2)
            .status(ReservationStatus.RESERVED)
            .build();
    Inventory inv =
        Inventory.builder().inventoryId(1L).variant(variant).quantity(1).reservedQuantity(2).build();

    when(orderRepository.findByIdForUpdate(500L)).thenReturn(Optional.of(order));
    when(inventoryTransactionRepository.existsByOrder_OrderIdAndTransactionType(
            500L, InventoryTransactionType.EXPORT.name()))
        .thenReturn(false);
    when(stockReservationRepository.findByOrder_OrderIdAndStatus(500L, ReservationStatus.RESERVED))
        .thenReturn(List.of(reservation));
    when(inventoryRepository.findWithLockByVariantId(101L)).thenReturn(Optional.of(inv));
    when(inventoryRepository.deductStockAndReservedAtomic(
            eq(101L), eq(2), any(LocalDateTime.class)))
        .thenReturn(0);

    assertThatThrownBy(() -> inventoryService.exportStockForOrder(500L, operator, "Xuất kho MB03"))
        .isInstanceOf(AppException.class)
        .satisfies(
            e ->
                assertThat(((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INSUFFICIENT_STOCK));

    assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.RESERVED);
    verify(stockReservationRepository, never()).save(any(StockReservation.class));
    verify(inventoryTransactionRepository, never()).save(any(InventoryTransaction.class));
  }

  @Test
  @DisplayName(
      "exportStockForOrder khóa tồn kho theo variantId tăng dần, xác nhận reservation và ghi MB03 khi deductStockAndReservedAtomic trả về 1")
  void exportStockForOrder_WhenDeductReturnsOne_LocksInAscendingOrderAndWritesMb03() {
    ProductVariant variant200 = ProductVariant.builder().variantId(200L).sku("SKU-200").build();
    ProductVariant variant100 = ProductVariant.builder().variantId(100L).sku("SKU-100").build();
    StockReservation res200 =
        StockReservation.builder()
            .reservationId(2L)
            .order(order)
            .variant(variant200)
            .quantity(1)
            .status(ReservationStatus.RESERVED)
            .build();
    StockReservation res100 =
        StockReservation.builder()
            .reservationId(1L)
            .order(order)
            .variant(variant100)
            .quantity(3)
            .status(ReservationStatus.RESERVED)
            .build();

    Inventory inv100 =
        Inventory.builder().inventoryId(10L).variant(variant100).quantity(10).reservedQuantity(3).build();
    Inventory inv200 =
        Inventory.builder().inventoryId(20L).variant(variant200).quantity(5).reservedQuantity(1).build();

    when(orderRepository.findByIdForUpdate(500L)).thenReturn(Optional.of(order));
    when(inventoryTransactionRepository.existsByOrder_OrderIdAndTransactionType(
            500L, InventoryTransactionType.EXPORT.name()))
        .thenReturn(false);
    when(stockReservationRepository.findByOrder_OrderIdAndStatus(500L, ReservationStatus.RESERVED))
        .thenReturn(List.of(res200, res100));
    when(inventoryRepository.findWithLockByVariantId(100L)).thenReturn(Optional.of(inv100));
    when(inventoryRepository.findWithLockByVariantId(200L)).thenReturn(Optional.of(inv200));
    when(inventoryRepository.deductStockAndReservedAtomic(
            anyLong(), anyInt(), any(LocalDateTime.class)))
        .thenReturn(1);

    boolean result = inventoryService.exportStockForOrder(500L, operator, "Xuất kho giao hàng");

    assertThat(result).isTrue();
    assertThat(res100.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    assertThat(res200.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);

    InOrder lockOrder = inOrder(inventoryRepository);
    lockOrder.verify(inventoryRepository).findWithLockByVariantId(100L);
    lockOrder
        .verify(inventoryRepository)
        .deductStockAndReservedAtomic(eq(100L), eq(3), any(LocalDateTime.class));
    lockOrder.verify(inventoryRepository).findWithLockByVariantId(200L);
    lockOrder
        .verify(inventoryRepository)
        .deductStockAndReservedAtomic(eq(200L), eq(1), any(LocalDateTime.class));

    verify(stockReservationRepository, times(2)).save(any(StockReservation.class));

    ArgumentCaptor<InventoryTransaction> txnCaptor =
        ArgumentCaptor.forClass(InventoryTransaction.class);
    verify(inventoryTransactionRepository, times(2)).save(txnCaptor.capture());
    List<InventoryTransaction> savedTxns = txnCaptor.getAllValues();
    assertThat(savedTxns).hasSize(2);
    assertThat(savedTxns.get(0).getFormCode()).isEqualTo("MB03");
    assertThat(savedTxns.get(0).getTransactionType())
        .isEqualTo(InventoryTransactionType.EXPORT.name());
    assertThat(savedTxns.get(0).getVariant().getVariantId()).isEqualTo(100L);
    assertThat(savedTxns.get(0).getQtyBefore()).isEqualTo(10);
    assertThat(savedTxns.get(0).getQtyAfter()).isEqualTo(7);
    assertThat(savedTxns.get(1).getVariant().getVariantId()).isEqualTo(200L);
    assertThat(savedTxns.get(1).getQtyBefore()).isEqualTo(5);
    assertThat(savedTxns.get(1).getQtyAfter()).isEqualTo(4);
  }

  @Test
  @DisplayName(
      "exportStockForOrder nhánh fallback không có reservation ném INSUFFICIENT_STOCK và không ghi MB03 khi deduct trả về 0")
  void exportStockForOrder_FallbackBranch_WhenDeductReturnsZero_ThrowsInsufficientStock() {
    ProductVariant variant = ProductVariant.builder().variantId(301L).sku("SKU-301").build();
    OrderItem item = OrderItem.builder().orderItemId(1L).order(order).variant(variant).quantity(2).build();
    Inventory inv =
        Inventory.builder().inventoryId(3L).variant(variant).quantity(1).reservedQuantity(0).build();

    when(orderRepository.findByIdForUpdate(500L)).thenReturn(Optional.of(order));
    when(inventoryTransactionRepository.existsByOrder_OrderIdAndTransactionType(
            500L, InventoryTransactionType.EXPORT.name()))
        .thenReturn(false);
    when(stockReservationRepository.findByOrder_OrderIdAndStatus(500L, ReservationStatus.RESERVED))
        .thenReturn(List.of());
    when(orderItemRepository.findByOrderId(500L)).thenReturn(List.of(item));
    when(inventoryRepository.findWithLockByVariantId(301L)).thenReturn(Optional.of(inv));
    when(inventoryRepository.deductAvailableStockAtomic(
            eq(301L), eq(2), any(LocalDateTime.class)))
        .thenReturn(0);

    assertThatThrownBy(() -> inventoryService.exportStockForOrder(500L, operator, null))
        .isInstanceOf(AppException.class)
        .satisfies(
            e ->
                assertThat(((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INSUFFICIENT_STOCK));

    verify(inventoryTransactionRepository, never()).save(any(InventoryTransaction.class));
  }

  @Test
  @DisplayName(
      "restockReturnOrder khóa Order và khóa Inventory theo variantId tăng dần trước khi nhập hoàn kho")
  void restockReturnOrder_LocksOrderAndVariantsInAscendingVariantIdOrder() {
    ProductVariant variant200 = ProductVariant.builder().variantId(200L).sku("SKU-200").build();
    ProductVariant variant100 = ProductVariant.builder().variantId(100L).sku("SKU-100").build();
    OrderItem item200 = OrderItem.builder().orderItemId(2L).order(order).variant(variant200).quantity(1).build();
    OrderItem item100 = OrderItem.builder().orderItemId(1L).order(order).variant(variant100).quantity(2).build();
    Inventory inv100 = Inventory.builder().inventoryId(10L).variant(variant100).quantity(5).build();
    Inventory inv200 = Inventory.builder().inventoryId(20L).variant(variant200).quantity(3).build();

    when(orderRepository.findByIdForUpdate(500L)).thenReturn(Optional.of(order));
    when(inventoryTransactionRepository.existsByOrder_OrderIdAndTransactionType(
            500L, InventoryTransactionType.RETURN.name()))
        .thenReturn(false);
    when(inventoryTransactionRepository.existsByOrder_OrderIdAndTransactionType(
            500L, InventoryTransactionType.EXPORT.name()))
        .thenReturn(true);
    when(orderItemRepository.findByOrderId(500L)).thenReturn(List.of(item200, item100));
    when(inventoryRepository.findWithLockByVariantId(100L)).thenReturn(Optional.of(inv100));
    when(inventoryRepository.findWithLockByVariantId(200L)).thenReturn(Optional.of(inv200));

    int count = inventoryService.restockReturnOrder(500L, operator, "Hoàn hàng", true);

    assertThat(count).isEqualTo(2);
    InOrder lockOrder = inOrder(orderRepository, inventoryRepository);
    lockOrder.verify(orderRepository).findByIdForUpdate(500L);
    lockOrder.verify(inventoryRepository).findWithLockByVariantId(100L);
    lockOrder.verify(inventoryRepository).increaseQuantityAtomic(eq(100L), eq(2), any(LocalDateTime.class));
    lockOrder.verify(inventoryRepository).findWithLockByVariantId(200L);
    lockOrder.verify(inventoryRepository).increaseQuantityAtomic(eq(200L), eq(1), any(LocalDateTime.class));
  }
}
