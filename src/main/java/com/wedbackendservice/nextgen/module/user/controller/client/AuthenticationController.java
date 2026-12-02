package com.wedbackendservice.nextgen.module.user.controller.client;

import com.nimbusds.jose.JOSEException;
import com.wedbackendservice.nextgen.core.dto.ApiResponse;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.module.user.dto.client.request.ChangePasswordRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.ForgotPasswordRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.ForgotResendOtpRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.LoginInitiateRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.LoginVerifyOtpRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.RefreshTokenRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.RegisterInitiateRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.RegisterResendOtpRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.RegisterVerifyOtpRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.ResendOtpRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.request.ResetPasswordRequest;
import com.wedbackendservice.nextgen.module.user.dto.client.response.ForgotPasswordResponse;
import com.wedbackendservice.nextgen.module.user.dto.client.response.ForgotResendOtpResponse;
import com.wedbackendservice.nextgen.module.user.dto.client.response.LoginInitiateResponse;
import com.wedbackendservice.nextgen.module.user.dto.client.response.LoginVerifyOtpResponse;
import com.wedbackendservice.nextgen.module.user.dto.client.response.RefreshTokenResponse;
import com.wedbackendservice.nextgen.module.user.dto.client.response.RegisterInitiateResponse;
import com.wedbackendservice.nextgen.module.user.dto.client.response.RegisterResendOtpResponse;
import com.wedbackendservice.nextgen.module.user.dto.client.response.RegisterVerifyOtpResponse;
import com.wedbackendservice.nextgen.module.user.dto.client.response.ResendOtpResponse;
import com.wedbackendservice.nextgen.module.user.dto.client.response.UserMeResponse;
import com.wedbackendservice.nextgen.module.user.service.client.AuthenticationService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.text.ParseException;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthenticationController {

  public static final String REFRESH_COOKIE_NAME = "nextgen_refresh_token";
  private static final String REFRESH_COOKIE_PATH = "/nextgen/api/v1/auth";

  private final AuthenticationService authenticationService;

  @Value("${jwt.refresh-expiration:604800}")
  private long refreshExpiration = 604800L;

  @Value("${app.auth.cookie-secure:false}")
  private boolean cookieSecure = false;

  private void attachRefreshCookie(HttpServletResponse httpResponse, String refreshToken) {
    if (httpResponse == null || refreshToken == null || refreshToken.isBlank()) {
      return;
    }
    ResponseCookie cookie =
        ResponseCookie.from(REFRESH_COOKIE_NAME, refreshToken)
            .httpOnly(true)
            .secure(cookieSecure)
            .path(REFRESH_COOKIE_PATH)
            .sameSite("Lax")
            .maxAge(Duration.ofSeconds(Math.max(1L, refreshExpiration)))
            .build();
    httpResponse.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
  }

  private void clearRefreshCookie(HttpServletResponse httpResponse) {
    if (httpResponse == null) {
      return;
    }
    ResponseCookie cookie =
        ResponseCookie.from(REFRESH_COOKIE_NAME, "")
            .httpOnly(true)
            .secure(cookieSecure)
            .path(REFRESH_COOKIE_PATH)
            .sameSite("Lax")
            .maxAge(0)
            .build();
    httpResponse.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
  }

  /** API 1: Đăng nhập (gửi OTP hoặc cấp token trực tiếp tùy app.auth.login-otp-required) */
  @PostMapping({"/login", "/login-initiate"})
  public ApiResponse<LoginInitiateResponse> loginInitiate(
      @Valid @RequestBody LoginInitiateRequest request, HttpServletResponse httpResponse) {
    LoginInitiateResponse response = authenticationService.initiateLogin(request);
    if (response != null && response.getRefreshToken() != null) {
      attachRefreshCookie(httpResponse, response.getRefreshToken());
    }
    String message =
        Boolean.FALSE.equals(response.getOtpRequired())
            ? "Đăng nhập thành công!"
            : "Thông tin hợp lệ. Mã xác thực OTP đã được gửi.";
    return ApiResponse.ok(message, response);
  }

  /** API 2: Xác thực mã OTP Đăng nhập (Bước 2 Đăng nhập) */
  @PostMapping("/login-verify-otp")
  public ApiResponse<LoginVerifyOtpResponse> loginVerifyOtp(
      @Valid @RequestBody LoginVerifyOtpRequest request, HttpServletResponse httpResponse) {
    LoginVerifyOtpResponse response = authenticationService.verifyLoginOtp(request);
    attachRefreshCookie(httpResponse, response != null ? response.getRefreshToken() : null);
    return ApiResponse.ok("Đăng nhập thành công!", response);
  }

  /** API 3: Gửi lại mã OTP Đăng nhập */
  @PostMapping("/login-resend-otp")
  public ApiResponse<ResendOtpResponse> loginResendOtp(
      @Valid @RequestBody ResendOtpRequest request) {
    return ApiResponse.ok(
        "Mã OTP mới đã được gửi lại thành công.", authenticationService.resendLoginOtp(request));
  }

  /** API 4: Đăng ký tài khoản - Bước 1 */
  @PostMapping("/register-initiate")
  public ApiResponse<RegisterInitiateResponse> registerInitiate(
      @Valid @RequestBody RegisterInitiateRequest request) {
    return ApiResponse.ok(
        "Mã xác thực kích hoạt tài khoản đã được gửi về Email của bạn.",
        authenticationService.initiateRegister(request));
  }

  /** API 5: Xác thực OTP Đăng ký - Bước 2 */
  @ResponseStatus(HttpStatus.CREATED)
  @PostMapping("/register-verify-otp")
  public ApiResponse<RegisterVerifyOtpResponse> registerVerifyOtp(
      @Valid @RequestBody RegisterVerifyOtpRequest request, HttpServletResponse httpResponse) {
    RegisterVerifyOtpResponse response = authenticationService.verifyRegisterOtp(request);
    attachRefreshCookie(httpResponse, response != null ? response.getRefreshToken() : null);
    return ApiResponse.created("Đăng ký và kích hoạt tài khoản thành công!", response);
  }

  /** API 6: Gửi lại mã OTP Đăng ký */
  @PostMapping("/register-resend-otp")
  public ApiResponse<RegisterResendOtpResponse> registerResendOtp(
      @Valid @RequestBody RegisterResendOtpRequest request) {
    return ApiResponse.ok(
        "Mã xác thực mới đã được gửi lại vào hòm thư Email.",
        authenticationService.resendRegisterOtp(request));
  }

  /** API 7: Yêu cầu Quên mật khẩu */
  @PostMapping("/forgot-password")
  public ApiResponse<ForgotPasswordResponse> forgotPassword(
      @Valid @RequestBody ForgotPasswordRequest request) {
    return ApiResponse.ok(
        "Mã OTP khôi phục mật khẩu đã được gửi.", authenticationService.forgotPassword(request));
  }

  /** API 8: Lưu mật khẩu mới */
  @PostMapping("/reset-password")
  public ApiResponse<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
    authenticationService.resetPassword(request);
    return ApiResponse.ok(
        "Đặt lại mật khẩu thành công! Vui lòng đăng nhập lại với mật khẩu mới.", null);
  }

  /** API 9: Gửi lại OTP Quên mật khẩu */
  @PostMapping("/forgot-resend-otp")
  public ApiResponse<ForgotResendOtpResponse> forgotResendOtp(
      @Valid @RequestBody ForgotResendOtpRequest request) {
    return ApiResponse.ok(
        "Mã OTP khôi phục mật khẩu mới đã được gửi lại.",
        authenticationService.resendForgotPasswordOtp(request));
  }

  /** API 10: Cấp lại Cặp Token (hỗ trợ cả HttpOnly cookie và JSON body) */
  @PostMapping("/refresh-token")
  public ApiResponse<RefreshTokenResponse> refreshToken(
      @RequestBody(required = false) RefreshTokenRequest request,
      @CookieValue(name = REFRESH_COOKIE_NAME, required = false) String cookieRefreshToken,
      HttpServletResponse httpResponse)
      throws ParseException, JOSEException {
    String bodyToken = request != null ? request.getRefreshToken() : null;
    String effectiveToken =
        (bodyToken != null && !bodyToken.isBlank()) ? bodyToken : cookieRefreshToken;
    if (effectiveToken == null || effectiveToken.isBlank()) {
      throw new AppException(ErrorCode.UNAUTHENTICATED, "Refresh token không được để trống");
    }
    RefreshTokenResponse response =
        authenticationService.refreshAccessToken(
            RefreshTokenRequest.builder().refreshToken(effectiveToken).build());
    attachRefreshCookie(httpResponse, response != null ? response.getRefreshToken() : null);
    return ApiResponse.ok(response);
  }

  /** API 11: Đăng xuất */
  @PostMapping("/logout")
  public ApiResponse<Void> logout(
      @CookieValue(name = REFRESH_COOKIE_NAME, required = false) String cookieRefreshToken,
      @RequestBody(required = false) RefreshTokenRequest body,
      HttpServletResponse httpResponse) {
    String bodyToken = body != null ? body.getRefreshToken() : null;
    String effectiveRefreshToken =
        (bodyToken != null && !bodyToken.isBlank()) ? bodyToken : cookieRefreshToken;
    authenticationService.logout(effectiveRefreshToken);
    clearRefreshCookie(httpResponse);
    return ApiResponse.ok("Đăng xuất tài khoản thành công", null);
  }

  /** API 12: Lấy thông tin người dùng hiện tại */
  @GetMapping("/me")
  public ApiResponse<UserMeResponse> getCurrentUser() {
    return ApiResponse.ok(authenticationService.getCurrentUser());
  }

  /** API 13: Đổi mật khẩu */
  @PutMapping("/change-password")
  public ApiResponse<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
    authenticationService.changePassword(request);
    return ApiResponse.ok("Đổi mật khẩu thành công. Vui lòng ghi nhớ mật khẩu mới của bạn.", null);
  }
}
