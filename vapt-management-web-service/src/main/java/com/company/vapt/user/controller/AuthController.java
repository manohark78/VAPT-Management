package com.company.vapt.user.controller;

import com.company.vapt.common.response.ApiResponse;
import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.user.dto.response.AuthUserDto;
import com.company.vapt.user.dto.request.LoginRequest;
import com.company.vapt.user.dto.request.ActivateAccountRequest;
import com.company.vapt.user.dto.request.ChangePasswordRequest;
import com.company.vapt.user.service.AccountActivationService;
import com.company.vapt.user.service.AuthenticationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthenticationService authenticationService;
    private final AccountActivationService activationService;
    private final CsrfTokenRepository csrfTokenRepository;

    public AuthController(AuthenticationService authenticationService, AccountActivationService activationService,
                          CsrfTokenRepository csrfTokenRepository) {
        this.authenticationService = authenticationService;
        this.activationService = activationService;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    @org.springframework.beans.factory.annotation.Value("${vapt.sso.certificate-enabled:false}")
    private boolean enterpriseSso;

    @GetMapping("/sso")
    public ApiResponse<Boolean> ssoEnabled(){return ApiResponse.ok(enterpriseSso,getCorrelationId());}

    @PostMapping("/sso")
    public ResponseEntity<ApiResponse<AuthUserDto>> sso(HttpServletRequest request) {
        if (!enterpriseSso) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(ApiResponse.ok(authenticationService.certificateLogin(request),getCorrelationId()));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthUserDto>> login(@Valid @RequestBody LoginRequest request,
                                                          HttpServletRequest httpRequest) {
        String correlationId = getCorrelationId();
        AuthUserDto user = authenticationService.login(request, httpRequest);
        return ResponseEntity.ok(ApiResponse.ok(user, correlationId));
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<AuthUserDto>> getCurrentUser(Authentication authentication) {
        String correlationId = getCorrelationId();
        AuthUserDto user = authenticationService.getCurrentUser(authentication);
        return ResponseEntity.ok(ApiResponse.ok(user, correlationId));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<String>> logout(HttpServletRequest httpRequest) {
        String correlationId = getCorrelationId();
        authenticationService.logout(httpRequest);
        return ResponseEntity.ok(ApiResponse.ok("Logged out successfully", correlationId));
    }

    @GetMapping("/csrf")
    public ResponseEntity<ApiResponse<String>> getCsrfToken(HttpServletRequest request, HttpServletResponse response) {
        String correlationId = getCorrelationId();
        CsrfToken persistedToken = csrfTokenRepository.loadToken(request);
        if (persistedToken == null) {
            persistedToken = csrfTokenRepository.generateToken(request);
            csrfTokenRepository.saveToken(persistedToken, request, response);
        }
        String token = persistedToken.getToken();
        return ResponseEntity.ok(ApiResponse.ok(token, correlationId));
    }

    @PostMapping("/activate")
    public ResponseEntity<ApiResponse<String>> activate(@Valid @RequestBody ActivateAccountRequest request) {
        activationService.activate(request.token(),request.password());
        return ResponseEntity.ok(ApiResponse.ok("Account activated. You may now sign in.",getCorrelationId()));
    }

    @PostMapping("/password")
    public ResponseEntity<ApiResponse<String>> changePassword(@Valid @RequestBody ChangePasswordRequest request, Authentication authentication) {
        authenticationService.changePassword(request.currentPassword(),request.newPassword(),authentication);
        return ResponseEntity.ok(ApiResponse.ok("Password changed.",getCorrelationId()));
    }

    private String getCorrelationId() {
        String id = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return id != null ? id : "unknown";
    }
}

