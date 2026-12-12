package com.opssphere.user;

import com.opssphere.common.dto.PageResponse;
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
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {

    private final UserService userService;

    public AdminUserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    public PageResponse<UserResponse> list(
            @RequestParam(name = "search", required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return PageResponse.from(userService.list(search, pageable));
    }

    @PostMapping
    public ResponseEntity<UserResponse> create(@Valid @RequestBody CreateUserRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(userService.create(request));
    }

    @PatchMapping("/{id}/enabled")
    public UserResponse setEnabled(@PathVariable long id, @Valid @RequestBody UpdateEnabledRequest request) {
        return userService.setEnabled(id, request);
    }

    @PutMapping("/{id}/roles")
    public UserResponse setRoles(@PathVariable long id, @Valid @RequestBody UpdateRolesRequest request) {
        return userService.setRoles(id, request);
    }
}
