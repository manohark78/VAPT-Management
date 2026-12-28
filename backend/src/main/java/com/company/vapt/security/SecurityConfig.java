package com.company.vapt.security;

import com.company.vapt.common.logging.CorrelationIdFilter;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.function.Supplier;
import org.springframework.util.StringUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.slf4j.MDC;
import java.time.Instant;
import java.util.Map;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {
    private static final Logger log=LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    public CsrfTokenRepository csrfTokenRepository() {
        return CookieCsrfTokenRepository.withHttpOnlyFalse();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityContextRepository securityContextRepository,
            CsrfTokenRepository csrfTokenRepository) throws Exception {
        http
            .securityContext(securityContext -> securityContext
                .securityContextRepository(securityContextRepository)
            )
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(
                    "/actuator/health",
                    "/actuator/health/**",
                    "/actuator/info",
                    "/api/auth/**",
                    "/",
                    "/index.html",
                    "/assets/**",
                    "/favicon.ico"
                ).permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated()
            )
            .csrf(csrf -> csrf
                .csrfTokenRepository(csrfTokenRepository)
                .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                .ignoringRequestMatchers("/actuator/**", "/api/auth/login", "/api/auth/logout")
            )
            .exceptionHandling(ex -> ex
            .authenticationEntryPoint((request,response,exception) -> {
                String correlationId=java.util.Optional.ofNullable(MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY)).orElse("unknown");
                response.setStatus(401);
                response.setContentType("application/json");
                response.setCharacterEncoding("UTF-8");
                response.getWriter().write(new ObjectMapper().writeValueAsString(Map.of(
                        "success",false,
                        "error",Map.of("code","UNAUTHORIZED","message","Authentication is required. Sign in and try again.","correlationId",correlationId),
                        "timestamp",Instant.now().toString(),"correlationId",correlationId)));
            })
            .accessDeniedHandler((request,response,exception) -> {
                var authentication=SecurityContextHolder.getContext().getAuthentication();
                String principal=authentication==null?"ANONYMOUS":authentication.getName();
                String authorities=authentication==null?"[]":authentication.getAuthorities().toString();
                String correlationId=java.util.Optional.ofNullable(MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY)).orElse("unknown");
                boolean csrfFailure=exception instanceof CsrfException;
                log.warn("Request denied: method={} path={} principal={} authorities={} exception={} correlationId={}",
                        request.getMethod(),request.getRequestURI(),principal,authorities,exception.getClass().getSimpleName(),correlationId);
                response.setStatus(403);
                response.setContentType("application/json");
                response.setCharacterEncoding("UTF-8");
                response.getWriter().write(new ObjectMapper().writeValueAsString(Map.of(
                        "success",false,
                        "error",Map.of("code",csrfFailure?"CSRF_TOKEN_INVALID":"FORBIDDEN",
                                "message",csrfFailure?"The security token is missing or expired. Refresh the application and try again.":"This action requires administrator access. Verify the signed-in account role or contact an administrator.",
                                "correlationId",correlationId),
                        "timestamp",Instant.now().toString(),"correlationId",correlationId)));
            }))
            .httpBasic(httpBasic -> httpBasic.disable())
            .formLogin(formLogin -> formLogin.disable());

        return http.build();
    }

    /** Accept the raw same-origin XSRF cookie value in the SPA header while retaining XOR masking for request attributes. */
    private static final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {
        private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
        private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response,
                           Supplier<CsrfToken> csrfToken) {
            xor.handle(request, response, csrfToken);
            csrfToken.get();
        }

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
            String headerValue = request.getHeader(csrfToken.getHeaderName());
            return StringUtils.hasText(headerValue)
                    ? plain.resolveCsrfTokenValue(request, csrfToken)
                    : xor.resolveCsrfTokenValue(request, csrfToken);
        }
    }
}

