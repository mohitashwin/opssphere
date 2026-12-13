package com.opssphere.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * springdoc metadata for the OpsSphere API: bearer-JWT security scheme and
 * the global error responses from ARCHITECTURE §7 (401 unauthenticated,
 * 403 forbidden, 409 conflict on incident state/version). Entire bean graph
 * is skipped when opssphere.api-docs.enabled=false (production kill-switch).
 */
@Configuration
@ConditionalOnProperty(
        name = "springdoc.api-docs.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class OpenApiConfig {

    static final String BEARER_SCHEME = "bearerAuth";

    @Bean
    OpenAPI opsphereOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("OpsSphere API")
                        .version("1.0.0")
                        .description("""
                                Enterprise IT incident/service management API.

                                Authenticate via POST /api/auth/login to obtain an access token,
                                then send it as `Authorization: Bearer <token>`. Refresh tokens
                                travel only as HttpOnly cookies. All error responses follow the
                                envelope `{timestamp, status, error, code, message, path}`."""))
                .components(new Components().addSecuritySchemes(BEARER_SCHEME,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Access token from /api/auth/login (15 min TTL)")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME));
    }

    /** Annotates every operation with the standard 401/403 (+409 for incident writes). */
    @Bean
    GlobalOpenApiCustomizer standardErrorResponses() {
        return openApi -> openApi.getPaths().forEach((path, item) ->
                item.readOperationsMap().forEach((method, operation) ->
                        addStandardResponses(operation, path, method)));
    }

    private void addStandardResponses(Operation operation, String path, PathItem.HttpMethod method) {
        ApiResponses responses = operation.getResponses();
        responses.putIfAbsent("401", response(
                "401 Unauthorized",
                "Missing, expired or invalid access token"));
        responses.putIfAbsent("403", response(
                "403 Forbidden",
                "Authenticated but not allowed (role/actor rule)"));
        if (path.startsWith("/api/incidents") && method != PathItem.HttpMethod.GET) {
            responses.putIfAbsent("409", response(
                    "409 Conflict",
                    "INVALID_TRANSITION / CONFLICT (stale version) / REOPEN_WINDOW_EXPIRED "
                            + "/ INCIDENT_NOT_EDITABLE / NOT_ASSIGNABLE"));
        }
    }

    private ApiResponse response(String description, String detail) {
        return new ApiResponse().description(description + " — " + detail);
    }
}
