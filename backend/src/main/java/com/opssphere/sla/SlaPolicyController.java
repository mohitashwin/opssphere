package com.opssphere.sla;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Read-only SLA policy view for authenticated users (countdowns, forms). */
@RestController
@RequestMapping("/api/sla-policies")
public class SlaPolicyController {

    private final SlaPolicyService slaPolicyService;

    public SlaPolicyController(SlaPolicyService slaPolicyService) {
        this.slaPolicyService = slaPolicyService;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<SlaPolicyService.SlaPolicyResponse> list() {
        return slaPolicyService.list();
    }
}
