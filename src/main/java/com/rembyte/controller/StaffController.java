package com.rembyte.controller;

import com.rembyte.service.AppUserService;
import com.rembyte.service.OrderHistoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Сотрудники для выбора мастера в заказе — доступно всем вошедшим
 * (в отличие от /api/users, где управление пользователями только для ADMIN).
 * Наружу — только id, логин и имя.
 */
@RestController
@RequestMapping("/api/staff")
public class StaffController {

    private final AppUserService userService;

    public StaffController(AppUserService userService) {
        this.userService = userService;
    }

    public record StaffMember(Long id, String username, String name, boolean me) {}

    @GetMapping
    public List<StaffMember> list() {
        String current = OrderHistoryService.currentUsername();
        return userService.getEnabledUsers().stream()
                .map(u -> new StaffMember(u.getId(), u.getUsername(),
                        u.getDisplayName() != null && !u.getDisplayName().isBlank() ? u.getDisplayName() : u.getUsername(),
                        u.getUsername().equals(current)))
                .toList();
    }

    /** Кто я — чтобы интерфейс мог подставить «меня» мастером по умолчанию. */
    @GetMapping("/me")
    public Map<String, Object> me() {
        String current = OrderHistoryService.currentUsername();
        return list().stream().filter(StaffMember::me).findFirst()
                .<Map<String, Object>>map(m -> Map.of("id", m.id(), "username", m.username(), "name", m.name()))
                .orElse(Map.of("username", current));
    }
}
