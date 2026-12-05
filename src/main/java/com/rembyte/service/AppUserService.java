package com.rembyte.service;

import com.rembyte.model.AppUser;
import com.rembyte.repository.AppUserRepository;
import com.rembyte.repository.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Сервис управления пользователями + реализация UserDetailsService для Spring Security.
 * <p>
 * Пароли хранятся только в виде хэша с префиксом алгоритма ({@code {bcrypt}...}).
 * Старые базы, где пароли лежали открытым текстом, переводятся на хэши при
 * запуске ({@link #migratePlaintextPasswords()}).
 */
@Service
@Transactional
public class AppUserService implements UserDetailsService {

    private static final Logger log = LoggerFactory.getLogger(AppUserService.class);

    /** Минимальная длина пароля, задаваемого через интерфейс. */
    public static final int MIN_PASSWORD_LENGTH = 6;

    /** Хэш делегирующего кодировщика: {@code {bcrypt}…}, {@code {argon2}…} и т.п. */
    private static final Pattern ENCODED = Pattern.compile("^\\{[A-Za-z0-9_-]+}.+");

    private final AppUserRepository userRepository;
    private final LoginAttemptService loginAttemptService;
    private final PasswordEncoder passwordEncoder;
    private final OrderRepository orderRepository;

    public AppUserService(AppUserRepository userRepository,
                          LoginAttemptService loginAttemptService,
                          PasswordEncoder passwordEncoder,
                          OrderRepository orderRepository) {
        this.userRepository = userRepository;
        this.loginAttemptService = loginAttemptService;
        this.passwordEncoder = passwordEncoder;
        this.orderRepository = orderRepository;
    }

    // ===== Spring Security =====

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        AppUser user = userRepository.findByUsername(username)
            .orElseThrow(() -> new UsernameNotFoundException("Пользователь не найден: " + username));

        if (!Boolean.TRUE.equals(user.getEnabled())) {
            throw new UsernameNotFoundException("Пользователь заблокирован: " + username);
        }

        return User.builder()
            .username(user.getUsername())
            // Обычно здесь уже хэш. Открытый текст возможен только между стартом
            // старой базы и миграцией паролей — тогда сравниваем как {noop}.
            .password(isEncoded(user.getPassword()) ? user.getPassword() : "{noop}" + user.getPassword())
            .roles(user.getRole())   // ADMIN → ROLE_ADMIN, OPERATOR → ROLE_OPERATOR
            // Временная блокировка после серии неудачных попыток входа (брутфорс),
            // см. LoginAttemptService. DaoAuthenticationProvider сам бросит
            // LockedException до проверки пароля, если аккаунт заблокирован.
            .accountLocked(loginAttemptService.isLocked(user.getUsername()))
            .build();
    }

    // ===== CRUD =====

    public List<AppUser> getAllUsers() {
        return userRepository.findAll();
    }

    /** Активные пользователи — для выбора мастера в заказе. */
    public List<AppUser> getEnabledUsers() {
        return userRepository.findAll().stream()
            .filter(u -> Boolean.TRUE.equals(u.getEnabled()))
            .toList();
    }

    /**
     * Фильтр «мастер» из запроса: {@code me} → id текущего пользователя,
     * число → id, пусто/мусор → null (без фильтра). Если текущего
     * пользователя нет в БД — -1 (пустой результат, а не «все заказы»).
     */
    @Transactional(readOnly = true)
    public Long resolveAssigneeFilter(String assignee) {
        if (assignee == null || assignee.isBlank()) return null;
        if ("me".equalsIgnoreCase(assignee.trim())) {
            return userRepository.findByUsername(OrderHistoryService.currentUsername())
                    .map(AppUser::getId)
                    .orElse(-1L);
        }
        try {
            return Long.parseLong(assignee.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public AppUser getUserById(Long id) {
        return userRepository.findById(id)
            .orElseThrow(() -> new RuntimeException("Пользователь не найден: " + id));
    }

    public AppUser createUser(AppUser user) {
        if (userRepository.existsByUsername(user.getUsername())) {
            throw new RuntimeException("Логин уже занят: " + user.getUsername());
        }
        requireStrongEnough(user.getPassword());
        user.setPassword(passwordEncoder.encode(user.getPassword()));
        return userRepository.save(user);
    }

    public AppUser updateUser(Long id, AppUser data) {
        return userRepository.findById(id).map(user -> {
            user.setDisplayName(data.getDisplayName());
            user.setRole(data.getRole());
            user.setEnabled(data.getEnabled());
            // Сменить пароль только если передан не пустой
            if (data.getPassword() != null && !data.getPassword().isBlank()) {
                requireStrongEnough(data.getPassword());
                user.setPassword(passwordEncoder.encode(data.getPassword()));
            }
            return userRepository.save(user);
        }).orElseThrow(() -> new RuntimeException("Пользователь не найден: " + id));
    }

    public void deleteUser(Long id) {
        if (!userRepository.existsById(id)) {
            throw new RuntimeException("Пользователь не найден: " + id);
        }
        // Заказы остаются, просто теряют мастера (иначе удаление упрётся во внешний ключ).
        orderRepository.clearAssignee(id);
        userRepository.deleteById(id);
    }

    /** Инициализация пользователей по умолчанию (пароли из окружения сразу хэшируются). */
    public void initDefaultUsers(String adminUsername, String adminPassword,
                                  String operatorUsername, String operatorPassword) {
        if (userRepository.count() == 0) {
            userRepository.save(new AppUser(adminUsername, passwordEncoder.encode(adminPassword), "ADMIN", "Администратор"));
            userRepository.save(new AppUser(operatorUsername, passwordEncoder.encode(operatorPassword), "OPERATOR", "Оператор"));
        }
    }

    /**
     * Перевести пароли, хранящиеся открытым текстом (базы до версии 2.1), на хэши.
     * Идемпотентно: уже хэшированные пароли не трогаются.
     * @return сколько паролей переведено
     */
    public int migratePlaintextPasswords() {
        int migrated = 0;
        for (AppUser user : userRepository.findAll()) {
            String pw = user.getPassword();
            if (pw != null && !isEncoded(pw)) {
                user.setPassword(passwordEncoder.encode(pw));
                userRepository.save(user);
                migrated++;
            }
        }
        if (migrated > 0) {
            log.info("Пароли пользователей переведены на хэши: {}", migrated);
        }
        return migrated;
    }

    static boolean isEncoded(String password) {
        return password != null && ENCODED.matcher(password).matches();
    }

    private static void requireStrongEnough(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("Пароль должен быть не короче " + MIN_PASSWORD_LENGTH + " символов");
        }
    }
}
