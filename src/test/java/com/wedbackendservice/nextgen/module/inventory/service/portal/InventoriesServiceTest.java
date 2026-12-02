package com.wedbackendservice.nextgen.module.inventory.service.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.inventory.dto.portal.request.InventoryAdjustmentRequest;
import com.wedbackendservice.nextgen.module.inventory.dto.portal.response.AdminInventoryDetailResponse;
import com.wedbackendservice.nextgen.module.inventory.dto.portal.response.InventoryAdjustmentResponse;
import com.wedbackendservice.nextgen.module.inventory.entity.Inventory;
import com.wedbackendservice.nextgen.module.inventory.entity.InventoryTransaction;
import com.wedbackendservice.nextgen.module.inventory.enums.InventoryTransactionType;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryTransactionRepository;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.product.entity.Product;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class InventoriesServiceTest {

  @Mock private SecurityHelper securityHelper;

  @Mock private InventoryRepository inventoryRepository;

  @Mock private InventoryTransactionRepository inventoryTransactionRepository;

  @Mock private ProductVariantRepository productVariantRepository;

  @Mock private AuditLogRepository auditLogRepository;

  @InjectMocks private InventoriesService inventoriesService;

  private User staffUser;
  private Product product;
  private ProductVariant variant;
  private Inventory inventory;

  @BeforeEach
  void setUp() {
    staffUser = User.builder().userId(1L).fullName("Thủ Kho Test").role(Role.STAFF).build();

    product = Product.builder().productId(10L).productName("iPhone 15 Pro Max").build();

    variant =
        ProductVariant.builder()
            .variantId(100L)
            .product(product)
            .sku("IP15PM-256-NAT")
            .price(BigDecimal.valueOf(30000000))
            .build();

    inventory =
        Inventory.builder()
            .inventoryId(50L)
            .variant(variant)
            .quantity(20)
            .reservedQuantity(5)
            .minThreshold(5)
            .build();
  }

  @Test
  void adjustInventory_Success() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);
    when(productVariantRepository.findById(100L)).thenReturn(Optional.of(variant));
    when(inventoryRepository.findWithLockByVariantId(100L)).thenReturn(Optional.of(inventory));
    when(inventoryTransactionRepository.save(any(InventoryTransaction.class)))
        .thenAnswer(
            inv -> {
              InventoryTransaction t = inv.getArgument(0);
              t.setTxnId(999L);
              return t;
            });

    InventoryAdjustmentRequest req =
        InventoryAdjustmentRequest.builder()
            .variantId(100L)
            .actualCount(25)
            .reason("Kiểm kê thực tế dư 5 máy")
            .build();

    InventoryAdjustmentResponse res = inventoriesService.adjustInventory(req);

    assertThat(res).isNotNull();
    assertThat(res.getVariantId()).isEqualTo(100L);
    assertThat(res.getQtyBefore()).isEqualTo(20);
    assertThat(res.getQtyActual()).isEqualTo(25);
    assertThat(res.getQuantityChange()).isEqualTo(5);
    assertThat(res.getAvailableQty()).isEqualTo(20);

    verify(inventoryRepository).setQuantityAtomic(eq(100L), eq(25), any());
    verify(inventoryRepository, never()).save(any(Inventory.class));
    ArgumentCaptor<InventoryTransaction> txnCaptor =
        ArgumentCaptor.forClass(InventoryTransaction.class);
    verify(inventoryTransactionRepository).save(txnCaptor.capture());
    assertThat(txnCaptor.getValue().getTransactionType())
        .isEqualTo(InventoryTransactionType.ADJUST.name());
    verify(auditLogRepository)
        .log(
            eq(staffUser),
            eq("INVENTORY_ADJUSTMENT"),
            eq("Inventories"),
            eq(50L),
            anyString(),
            anyString());
  }

  @Test
  void adjustInventory_ActualCountLessThanReserved_ThrowsException() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);
    when(productVariantRepository.findById(100L)).thenReturn(Optional.of(variant));
    when(inventoryRepository.findWithLockByVariantId(100L)).thenReturn(Optional.of(inventory));

    InventoryAdjustmentRequest req =
        InventoryAdjustmentRequest.builder()
            .variantId(100L)
            .actualCount(3)
            .reason("Kiểm kê thực tế")
            .build();

    assertThatThrownBy(() -> inventoriesService.adjustInventory(req))
        .isInstanceOf(AppException.class)
        .extracting("errorCode")
        .isEqualTo(ErrorCode.ERR_STOCK_ADJUST_INVALID);

    verify(inventoryRepository, never()).setQuantityAtomic(anyLong(), anyInt(), any());
    verify(inventoryTransactionRepository, never()).save(any());
  }

  @Test
  void adjustInventory_VariantNotFound_ThrowsException() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);
    when(productVariantRepository.findById(999L)).thenReturn(Optional.empty());

    InventoryAdjustmentRequest req =
        InventoryAdjustmentRequest.builder()
            .variantId(999L)
            .actualCount(10)
            .reason("Kiểm kê")
            .build();

    assertThatThrownBy(() -> inventoriesService.adjustInventory(req))
        .isInstanceOf(AppException.class)
        .extracting("errorCode")
        .isEqualTo(ErrorCode.ERR_VARIANT_NOT_FOUND);
  }

  @Test
  void getInventoryDetail_resolvesListPriceFromCompareAtPriceWithFallbackToPrice() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);
    variant.setCompareAtPrice(BigDecimal.valueOf(34_000_000));
    variant.setPrice(BigDecimal.valueOf(30_000_000));
    when(productVariantRepository.findById(100L)).thenReturn(Optional.of(variant));
    when(inventoryRepository.findByVariant_VariantId(100L)).thenReturn(Optional.of(inventory));
    when(inventoryTransactionRepository.findTop5ByVariant_VariantIdOrderByTxnIdDesc(100L))
        .thenReturn(List.of());

    AdminInventoryDetailResponse withCompare = inventoriesService.getInventoryDetail(100L);
    assertThat(withCompare.getListPrice()).isEqualByComparingTo(BigDecimal.valueOf(34_000_000));

    variant.setCompareAtPrice(null);
    AdminInventoryDetailResponse withoutCompare = inventoriesService.getInventoryDetail(100L);
    assertThat(withoutCompare.getListPrice()).isEqualByComparingTo(BigDecimal.valueOf(30_000_000));
  }

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void getInventoryTransactions_adjustFilterMatchesBothAdjustAndLegacyAdjustment() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);
    when(inventoryTransactionRepository.findAll(any(Specification.class), any(Pageable.class)))
        .thenReturn(new PageImpl<>(List.of()));

    inventoriesService.getInventoryTransactions(1, 10, null, "ADJUST", null, null);

    ArgumentCaptor<Specification<InventoryTransaction>> specCaptor =
        ArgumentCaptor.forClass(Specification.class);
    verify(inventoryTransactionRepository).findAll(specCaptor.capture(), any(Pageable.class));

    Root<InventoryTransaction> root = mock(Root.class);
    CriteriaQuery<?> query = mock(CriteriaQuery.class);
    CriteriaBuilder cb = mock(CriteriaBuilder.class);
    Path typePath = mock(Path.class);
    Expression<String> upperExpr = mock(Expression.class);
    Predicate inPredicate = mock(Predicate.class);

    when(root.get("transactionType")).thenReturn(typePath);
    when(cb.upper(typePath)).thenReturn(upperExpr);
    when(upperExpr.in("ADJUST", "ADJUSTMENT")).thenReturn(inPredicate);
    when(cb.and(any(Predicate[].class))).thenReturn(inPredicate);

    specCaptor.getValue().toPredicate(root, query, cb);
    verify(upperExpr).in("ADJUST", "ADJUSTMENT");
  }

  @Test
  void getInventoryDetail_WhenInventoryMissing_ReturnsZeroWithoutSaving() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staffUser);
    when(productVariantRepository.findById(100L)).thenReturn(Optional.of(variant));
    when(inventoryRepository.findByVariant_VariantId(100L)).thenReturn(Optional.empty());
    when(inventoryTransactionRepository.findTop5ByVariant_VariantIdOrderByTxnIdDesc(100L))
        .thenReturn(List.of());

    AdminInventoryDetailResponse res = inventoriesService.getInventoryDetail(100L);

    assertThat(res.getOnHandQty()).isZero();
    assertThat(res.getReservedQty()).isZero();
    assertThat(res.getAvailableQty()).isZero();
    verify(inventoryRepository, never()).save(any(Inventory.class));
  }
}
