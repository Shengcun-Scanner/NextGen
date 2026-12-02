package com.wedbackendservice.nextgen.module.user.dto.client.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class ProfileUpdateRequest {
  @NotBlank(message = "Họ và tên không được để trống")
  @Size(min = 2, max = 100, message = "Họ và tên phải từ 2 đến 100 ký tự")
  String fullName;

  @NotBlank(message = "Số điện thoại không được để trống")
  @Pattern(regexp = "^(0|\\+84)[0-9]{9}$", message = "Số điện thoại không hợp lệ")
  String phone;

  @NotBlank(message = "Email không được để trống")
  @Email(message = "Email không hợp lệ")
  String email;
}
