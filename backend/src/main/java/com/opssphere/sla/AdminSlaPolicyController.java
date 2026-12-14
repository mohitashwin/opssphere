package com.opssphere.sla;

import com.opssphere.security.JwtService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/**
 * Admin SLA policy updates. Covered by SecurityConfig's /api/admin/** rule
 * plus method security; audited as SLA_POLICY_UPDATED (FR-L1).
 */
@RestController
@RequestMapping("/api/admin/sla-policies")
@PreAuthorize("hasRole('ADMIN')")
public class AdminSlaPolicyController {

    private final SlaPolicyService slaPolicyService;
    private final JwtService jwtService;

    public AdminSlaPolicyController(SlaPolicyService slaPolicyService, JwtService jwtService) {
        this.slaPolicyService = slaPolicyService;
        this.jwtService = jwtService;
    }

    @PutMapping("/{id}")
    public SlaPolicyService.SlaPolicyResponse update(
            @PathVariable long id,
            @Valid @RequestBody UpdateRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return slaPolicyService.update(
                id,
                new SlaPolicyService.UpdateSlaPolicyRequest(request.resolutionMinutes()),
                jwtService.toPrincipal(jwt).id());
    }

    public record UpdateRequest(@Min(1) @Max(43200) int resolutionMinutes) {
    }
}
