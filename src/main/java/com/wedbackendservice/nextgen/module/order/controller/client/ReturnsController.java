package com.wedbackendservice.nextgen.module.order.controller.client;

import com.wedbackendservice.nextgen.core.dto.ApiResponse;
import com.wedbackendservice.nextgen.module.order.dto.client.request.CreateReturnRequest;
import com.wedbackendservice.nextgen.module.order.dto.client.response.CreateReturnResponse;
import com.wedbackendservice.nextgen.module.order.dto.portal.response.AdminReturnItemResponse;
import com.wedbackendservice.nextgen.module.order.service.ReturnsService;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/returns")
@RequiredArgsConstructor
public class ReturnsController {

  private final ReturnsService returnsService;

  /** Khách hàng xem danh sách yêu cầu đổi trả của chính mình (Authenticated) */
  @PreAuthorize("isAuthenticated()")
  @GetMapping("/my-returns")
  public ApiResponse<List<AdminReturnItemResponse>> getMyReturns() {
    return ApiResponse.ok(
        "Lấy danh sách yêu cầu đổi trả thành công!", returnsService.getMyReturns());
  }

  /** API 11.1:— Khách hàng tạo phiếu yêu cầu đổi trả */
  @PreAuthorize("isAuthenticated()")
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public ApiResponse<CreateReturnResponse> createReturn(
      @Valid @RequestBody CreateReturnRequest request) {
    CreateReturnResponse response = returnsService.createReturn(request);
    return ApiResponse.created(
        "Gửi yêu cầu đổi trả thành công! Nhân viên CSKH sẽ liên hệ hướng dẫn gửi hàng.", response);
  }
}
