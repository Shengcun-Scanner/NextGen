package com.wedbackendservice.nextgen.module.order.adapter.out.persistence;

import com.wedbackendservice.nextgen.module.cart.repository.CartItemRepository;
import com.wedbackendservice.nextgen.module.cart.repository.CartRepository;
import com.wedbackendservice.nextgen.module.order.port.out.cart.CartPort;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class CartPersistenceAdapter implements CartPort {

  private final CartRepository cartRepository;
  private final CartItemRepository cartItemRepository;

  @Override
  public void clearCartItems(Long userId, Collection<Long> variantIds) {
    if (userId != null && variantIds != null && !variantIds.isEmpty()) {
      cartRepository
          .findByUserId(userId)
          .ifPresent(
              cart -> cartItemRepository.deleteByCartIdAndVariantIdIn(cart.getCartId(), variantIds));
    }
  }
}
