package com.yms._core.config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.security.ApiErrorWriter;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Keeps uncaught servlet and MVC failures on the common API error contract. */
@Configuration(proxyBeanMethods = false)
class ApiErrorDispatchConfiguration {

    private static final List<String> ERROR_RESPONSE_HEADERS = List.of(
            "Strict-Transport-Security", "X-Content-Type-Options", "X-Frame-Options", "X-XSS-Protection",
            "Content-Security-Policy", "Referrer-Policy", "Permissions-Policy", "Vary",
            "Access-Control-Allow-Origin", "Access-Control-Allow-Credentials", "Access-Control-Expose-Headers");

    /** Handles error dispatches that bypass MVC exception advice, including security filter failures. */
    @Bean
    FilterRegistrationBean<Filter> apiServerErrorFilter(ApiErrorWriter errors) {
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, response, chain) -> {
            if (request instanceof HttpServletRequest httpRequest
                    && response instanceof HttpServletResponse httpResponse
                    && !httpResponse.isCommitted() && isApiServerError(httpRequest)) {
                resetFailedResponse(httpResponse);
                errors.write(httpResponse, ApiErrorCode.INTERNAL_SERVER_ERROR);
                return;
            }
            chain.doFilter(request, response);
        });
        registration.setDispatcherTypes(DispatcherType.ERROR);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    private static void resetFailedResponse(HttpServletResponse response) {
        // Keep security and CORS policy, but discard payload headers and cookies from the failed action.
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String name : ERROR_RESPONSE_HEADERS) {
            headers.put(name, List.copyOf(response.getHeaders(name)));
        }
        response.reset();
        headers.forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
    }

    private static boolean isApiServerError(HttpServletRequest request) {
        if (!Integer.valueOf(500).equals(request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE))
                || !(request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String uri)) {
            return false;
        }
        String apiPath = request.getContextPath() + "/api";
        return uri.equals(apiPath) || uri.startsWith(apiPath + "/");
    }
}
