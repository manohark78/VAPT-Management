package com.company.vapt.common.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String CORRELATION_ID_HEADER = "X-Correlation-ID";
    public static final String TRACE_ID_HEADER = "X-Trace-ID";
    public static final String CORRELATION_ID_MDC_KEY = "correlationId";
    public static final String TRACE_ID_MDC_KEY = "traceId";
    private static final java.util.regex.Pattern SAFE_ID = java.util.regex.Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String previousCorrelationId = MDC.get(CORRELATION_ID_MDC_KEY);
        String previousTraceId = MDC.get(TRACE_ID_MDC_KEY);
        String correlationId = safeId(request.getHeader(CORRELATION_ID_HEADER));
        String traceId = safeId(request.getHeader(TRACE_ID_HEADER));
        if (correlationId == null) correlationId = UUID.randomUUID().toString();
        if (traceId == null) traceId = correlationId;

        MDC.put(CORRELATION_ID_MDC_KEY, correlationId);
        MDC.put(TRACE_ID_MDC_KEY, traceId);
        response.setHeader(CORRELATION_ID_HEADER, correlationId);
        response.setHeader(TRACE_ID_HEADER, traceId);

        try {
            filterChain.doFilter(request, response);
        } finally {
            restore(CORRELATION_ID_MDC_KEY, previousCorrelationId);
            restore(TRACE_ID_MDC_KEY, previousTraceId);
        }
    }

    private static String safeId(String value) {
        return value != null && SAFE_ID.matcher(value).matches() ? value : null;
    }

    private static void restore(String key, String value) {
        if (value == null) MDC.remove(key); else MDC.put(key, value);
    }
}

