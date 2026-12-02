package com.wedbackendservice.nextgen.core.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedbackendservice.nextgen.core.dto.ApiResponse;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.TokenRedisService;
import com.wedbackendservice.nextgen.module.user.repository.UserRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@RequiredArgsConstructor
public class SecurityConfig {

  private static final String[] PUBLIC_POST_ENDPOINTS = {
    "/api/v1/auth/login",
    "/api/v1/auth/login-initiate",
    "/api/v1/auth/login-verify-otp",
    "/api/v1/auth/login-resend-otp",
    "/api/v1/auth/register-initiate",
    "/api/v1/auth/register-verify-otp",
    "/api/v1/auth/register-resend-otp",
    "/api/v1/auth/forgot-password",
    "/api/v1/auth/reset-password",
    "/api/v1/auth/forgot-resend-otp",
    "/api/v1/auth/refresh-token",
    "/api/v1/auth/logout"
  };

  @Value("${jwt.signed-key}")
  private String signedKey;

  @Value("${app.cors.allowed-origins}")
  List<String> allowedOrigins;

  @Value("${app.cors.allow-localhost-patterns:true}")
  boolean allowLocalhostPatterns = true;

  @Value("${app.swagger.public-enabled:true}")
  boolean swaggerPublicEnabled = true;

  private static final ObjectMapper SECURITY_ERROR_MAPPER = new ObjectMapper();

  private final TokenRedisService tokenRedisService;
  private final UserRepository userRepository;

  @Bean
  public AuthenticationEntryPoint securityAuthenticationEntryPoint() {
    return (request, response, authException) ->
        writeSecurityError(
            response,
            ErrorCode.UNAUTHENTICATED,
            "Vui lòng đăng nhập hoặc phiên làm việc đã hết hạn.");
  }

  @Bean
  public AccessDeniedHandler securityAccessDeniedHandler() {
    return (request, response, accessDeniedException) ->
        writeSecurityError(response, ErrorCode.FORBIDDEN, ErrorCode.FORBIDDEN.getMessage());
  }

  private static void writeSecurityError(
      HttpServletResponse response, ErrorCode errorCode, String message) throws IOException {
    if (response.isCommitted()) {
      return;
    }
    response.setStatus(errorCode.getHttpStatus().value());
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    ApiResponse<Void> body =
        ApiResponse.<Void>builder()
            .success(false)
            .statusCode(errorCode.getHttpStatus().value())
            .message(message)
            .error(errorCode.name())
            .timestamp(Instant.now().toString())
            .build();
    SECURITY_ERROR_MAPPER.writeValue(response.getWriter(), body);
  }

  @Bean
  public SecurityFilterChain filterchain(HttpSecurity httpSecurity) {
    AuthenticationEntryPoint authEntryPoint = securityAuthenticationEntryPoint();
    AccessDeniedHandler accessDeniedHandler = securityAccessDeniedHandler();

    httpSecurity
        .cors(cors -> cors.configurationSource(corsConfigurationSource(allowedOrigins)))
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(
            ex ->
                ex.authenticationEntryPoint(authEntryPoint)
                    .accessDeniedHandler(accessDeniedHandler))
        .authorizeHttpRequests(
            requests -> {
              requests
                  .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR)
                  .permitAll()
                  .requestMatchers(HttpMethod.POST, PUBLIC_POST_ENDPOINTS)
                  .permitAll()
                  .requestMatchers(HttpMethod.GET, "/api/v1/categories", "/api/v1/categories/**")
                  .permitAll()
                  .requestMatchers(HttpMethod.GET, "/api/v1/brands", "/api/v1/brands/**")
                  .permitAll()
                  .requestMatchers(HttpMethod.GET, "/api/v1/banners", "/api/v1/banners/**")
                  .permitAll()
                  .requestMatchers(HttpMethod.GET, "/api/v1/products", "/api/v1/products/**")
                  .permitAll()
                  .requestMatchers(
                      HttpMethod.GET, "/api/v1/reviews/product/**", "/api/v1/reviews/products/**")
                  .permitAll()
                  .requestMatchers(HttpMethod.GET, "/api/v1/faqs", "/api/v1/faqs/**")
                  .permitAll()
                  .requestMatchers(HttpMethod.GET, "/api/v1/shipments/**")
                  .permitAll()
                  .requestMatchers(HttpMethod.GET, "/api/v1/promotions/**")
                  .permitAll()
                  .requestMatchers(HttpMethod.GET, "/api/v1/vouchers/valid")
                  .permitAll();
              if (swaggerPublicEnabled) {
                requests
                    .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
                    .permitAll();
              } else {
                requests
                    .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
                    .hasAnyRole("ADMIN", "STAFF");
              }
              requests
                  .requestMatchers("/api/v1/admin/**", "/admin/**")
                  .hasAnyRole("ADMIN", "STAFF")
                  // Khách đã đăng nhập được tải ảnh đánh giá (storageType = REVIEWS); loại khác
                  // StorageFileService chỉ cho STAFF / ADMIN
                  .requestMatchers("/api/v1/storage/**")
                  .authenticated()
                  .anyRequest()
                  .authenticated();
            })
        .oauth2ResourceServer(
            o ->
                o.authenticationEntryPoint(authEntryPoint)
                    .accessDeniedHandler(accessDeniedHandler)
                    .jwt(
                        j ->
                            j.decoder(jwtDecoder())
                                .jwtAuthenticationConverter(jwtAuthenticationConverter())));
    return httpSecurity.build();
  }

  @Bean
  public JwtDecoder jwtDecoder() {
    NimbusJwtDecoder jwtDecoder =
        NimbusJwtDecoder.withSecretKey(
                new SecretKeySpec(signedKey.getBytes(StandardCharsets.UTF_8), "HmacSHA512"))
            .macAlgorithm(MacAlgorithm.HS512)
            .build();
    jwtDecoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefault(),
            jwt -> {
              if (!"access".equals(jwt.getClaimAsString("token_type"))) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
              }
              String sub = jwt.getSubject();
              if (sub == null || !sub.matches("^\\d+$")) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
              }
              String sessionId = jwt.getClaimAsString("sid");
              Object verClaim = jwt.getClaim("ver");
              if (sessionId == null
                  || sessionId.isBlank()
                  || !(verClaim instanceof Number verNum)) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
              }
              try {
                Long userId = Long.valueOf(sub);
                boolean valid =
                    tokenRedisService.isAccessTokenActive(userId, sessionId, jwt.getTokenValue())
                        && tokenRedisService.isTokenVersionValid(
                            userId, verNum.longValue(), userRepository::findTokenVersionByUserId);
                return valid
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
              } catch (Exception e) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
              }
            }));
    return jwtDecoder;
  }

  @Bean
  public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }

  @Bean
  JwtAuthenticationConverter jwtAuthenticationConverter() {
    JwtGrantedAuthoritiesConverter jwtGrantedAuthoritiesConverter =
        new JwtGrantedAuthoritiesConverter();
    jwtGrantedAuthoritiesConverter.setAuthorityPrefix("");
    jwtGrantedAuthoritiesConverter.setAuthoritiesClaimName("Scope");
    JwtAuthenticationConverter jwtAuthenticationConverter = new JwtAuthenticationConverter();
    jwtAuthenticationConverter.setJwtGrantedAuthoritiesConverter(jwtGrantedAuthoritiesConverter);
    return jwtAuthenticationConverter;
  }

  @Bean
  public CorsConfigurationSource corsConfigurationSource(List<String> origins) {
    CorsConfiguration corsConfiguration = new CorsConfiguration();
    List<String> safeOrigins =
        origins != null
            ? origins.stream()
                .filter(o -> o != null && !o.isBlank() && !"*".equals(o.trim()))
                .toList()
            : List.of();
    corsConfiguration.setAllowedOrigins(safeOrigins);
    if (allowLocalhostPatterns) {
      corsConfiguration.setAllowedOriginPatterns(
          List.of("http://localhost:*", "http://127.0.0.1:*"));
    }
    corsConfiguration.setAllowCredentials(true);
    corsConfiguration.setAllowedMethods(
        List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    corsConfiguration.setAllowedHeaders(List.of("*"));
    corsConfiguration.setMaxAge(3600L);
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", corsConfiguration);
    return source;
  }
}
