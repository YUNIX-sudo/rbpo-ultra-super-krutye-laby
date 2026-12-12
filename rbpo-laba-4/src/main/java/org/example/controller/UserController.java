package org.example.controller;

import org.example.dto.UserDto;
import org.example.dto.UserRequest;
import org.example.model.User;
import org.example.service.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;
    private final PasswordEncoder passwordEncoder;

    public UserController(UserService userService, PasswordEncoder passwordEncoder) {
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
    }

    @GetMapping
    @PreAuthorize("hasRole('COORDINATOR')")
    public List<UserDto> getAll() {
        return userService.getAll().stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('COORDINATOR') or (isAuthenticated() and @userRepository.findById(#id).orElse(new org.example.model.User()).email == authentication.name)")
    public UserDto getById(@PathVariable Long id) {
        return toDto(userService.getById(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('COORDINATOR')")
    public UserDto create(@jakarta.validation.Valid @RequestBody UserRequest request) {
        if (request.getPassword() == null || request.getPassword().isBlank()) {
            throw new org.example.exception.BadRequestException("Password is required");
        }
        User user = new User();
        user.setName(request.getName());
        user.setEmail(request.getEmail());
        user.setRole(request.getRole());
        if (request.getPassword() != null && !request.getPassword().isBlank()) {
            user.setPassword(passwordEncoder.encode(request.getPassword()));
        }

        User created = userService.create(user);
        return toDto(created);
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasRole('COORDINATOR') or (isAuthenticated() and @userRepository.findById(#id).orElse(new org.example.model.User()).email == authentication.name)")
    public UserDto update(@PathVariable Long id, @jakarta.validation.Valid @RequestBody UserRequest request) {
        boolean coordinator = org.springframework.security.core.context.SecurityContextHolder.getContext()
                .getAuthentication().getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_COORDINATOR"));
        if (request.getRole() != null && !coordinator) {
            throw new org.springframework.security.access.AccessDeniedException("Only coordinators may change roles");
        }
        User patch = new User();
        patch.setName(request.getName());
        patch.setEmail(request.getEmail());
        patch.setRole(request.getRole());
        if (request.getPassword() != null && !request.getPassword().isBlank()) {
            patch.setPassword(passwordEncoder.encode(request.getPassword()));
        }

        User updated = userService.update(id, patch);
        return toDto(updated);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('COORDINATOR')")
    public void delete(@PathVariable Long id) {
        userService.delete(id);
    }

    @PostMapping("/{id}/deactivate")
    @PreAuthorize("hasRole('COORDINATOR')")
    public void deactivate(@PathVariable Long id) {
        userService.deactivateUser(id);
    }

    private UserDto toDto(User user) {
        return new UserDto(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                user.getCreatedAt()
        );
    }
}
