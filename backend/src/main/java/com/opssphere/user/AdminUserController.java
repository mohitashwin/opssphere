package com.opssphere.user;

import com.opssphere.common.dto.PageResponse;
import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.user.dto.CreateUserRequest;
import com.opssphere.user.dto.UpdateEnabledRequest;
import com.opssphere.user.dto.UpdateRolesRequest;
import com.opssphere.user.dto.UserResponse;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {

    private final UserService userService;
    private final JwtService jwtService;

    public AdminUserController(UserService userService, JwtService jwtService) {
        this.userService = userService;
        this.jwtService = jwtService;
    }

    @GetMapping
    public PageResponse<UserResponse> list(
            @RequestParam(name = "search", required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return PageResponse.from(userService.list(search, pageable));
    }

    @PostMapping
    public ResponseEntity<UserResponse> create(
            @Valid @RequestBody CreateUserRequest request, @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(userService.create(request, principal(jwt).id()));
    }

    @PatchMapping("/{id}/enabled")
    public UserResponse setEnabled(
            @PathVariable long id,
            @Valid @RequestBody UpdateEnabledRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return userService.setEnabled(id, request, principal(jwt).id());
    }

    @PutMapping("/{id}/roles")
    public UserResponse setRoles(
            @PathVariable long id,
            @Valid @RequestBody UpdateRolesRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return userService.setRoles(id, request, principal(jwt).id());
    }

    private UserPrincipal principal(Jwt jwt) {
        return jwtService.toPrincipal(jwt);
    }
}
