package com.rembyte.config;

import com.rembyte.service.AppUserService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.LinkedHashMap;
import java.util.Set;

/**
 * Конфигурация безопасности FixByte CRM
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity   // включает @PreAuthorize в контроллерах
public class SecurityConfig {

    private final AppUserService appUserService;

    public SecurityConfig(AppUserService appUserService) {
        this.appUserService = appUserService;
    }

    /**
     * Кодировщик паролей: делегирующий, в БД хэш хранится с префиксом алгоритма
     * ({@code {bcrypt}$2a$...}), так что смена алгоритма в будущем не ломает
     * старые хэши. {@code static} — чтобы бин создавался без экземпляра этого
     * конфига: иначе цикл SecurityConfig → AppUserService → PasswordEncoder.
     */
    @Bean
    public static PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * Отдельная цепочка только для встраиваемого iframe-виджета чата
     * (/widget/chat/frame): это единственная страница, которой реально нужен
     * X-Frame-Options выключенным, чтобы её можно было встроить на сайт
     * клиента. Всё остальное приложение (включая /login и админку) больше не
     * теряет защиту от clickjacking из-за одной этой страницы.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain widgetFilterChain(HttpSecurity http) throws Exception {
        http
            .securityMatcher("/widget/chat/**")
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
            .headers(headers -> headers
                .frameOptions(frame -> frame.disable())
            );

        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .userDetailsService(appUserService)
            .authorizeHttpRequests(auth -> auth
                // Публичные ресурсы
                .requestMatchers("/login", "/css/**", "/js/**", "/images/**", "/favicon.ico", "/error").permitAll()
                .requestMatchers("/public/chat/**").permitAll()
                // Страница «Статус ремонта» для клиентов: номер заказа + 4 цифры телефона.
                // Фото отдаются по подписанным ссылкам (срок действия внутри ссылки).
                .requestMatchers("/status", "/public/order-status", "/public/order-photo/**").permitAll()
                // Живые уведомления чата (замена поллингу): виджет — анонимно
                // (как и остальной публичный чат-API), панель оператора — только
                // авторизованным ADMIN/OPERATOR (совпадает с /api/chat/**).
                .requestMatchers("/ws/chat/public/**").permitAll()
                .requestMatchers("/ws/chat/operator").hasAnyRole("ADMIN", "OPERATOR")
                // Точка входа для мобильного/нативных клиентов
                .requestMatchers("/api/auth/**").permitAll()
                // H2-консоль (есть только в профиле h2) — прямой доступ к базе,
                // поэтому только администратору (раньше была открыта без входа).
                .requestMatchers("/h2-console/**").hasRole("ADMIN")
                // Docker/мониторинг healthcheck — без авторизации, остальной actuator только ADMIN
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/actuator/**").hasRole("ADMIN")
                // Админские страницы
                .requestMatchers("/users", "/api/users/**", "/admin", "/admin/**").hasRole("ADMIN")
                // Всё остальное — только авторизованным
                .anyRequest().authenticated()
            )
            .formLogin(form -> form
                .loginPage("/login")
                .defaultSuccessUrl("/dashboard", true)
                // Отдельный редирект для блокировки по брутфорсу (LoginAttemptService),
                // чтобы на /login показать понятное сообщение, а не "неверный пароль".
                .failureHandler((request, response, exception) -> {
                    String redirect = exception instanceof LockedException ? "/login?locked" : "/login?error";
                    response.sendRedirect(request.getContextPath() + redirect);
                })
                .usernameParameter("username")
                .passwordParameter("password")
                .permitAll()
            )
            // Неавторизованный запрос к /api/** — это 401 (без редиректа на HTML
            // страницу входа). Иначе мобильный/нативный клиент по умолчанию идёт
            // за 302 → /login → 200 (HTML) и принимает это за успешный ответ:
            // например, «фото загружено», хотя на сервер ничего не попало.
            // Обычные (не /api) страницы по-прежнему редиректят на форму входа.
            .exceptionHandling(ex -> ex.authenticationEntryPoint(apiAwareEntryPoint()))
            .logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessUrl("/login?logout")
                .invalidateHttpSession(true)
                .deleteCookies("JSESSIONID")
                .permitAll()
            )
            // CSRF: см. browserCsrfMatcher(). Без токена — только публичный чат и
            // страница статуса (анонимные, без сессии), вход нативных клиентов
            // (/api/auth/**) и H2-консоль (её формы токен не умеют; она и так ADMIN).
            .csrf(csrf -> csrf
                .requireCsrfProtectionMatcher(browserCsrfMatcher())
                .ignoringRequestMatchers("/public/chat/**", "/public/order-status", "/h2-console/**", "/api/auth/**")
            )
            // X-Frame-Options: SAMEORIGIN — блокирует встраивание в чужие сайты
            // (clickjacking), но не мешает H2-консоли (её внутренние фреймы —
            // тот же origin). Кросс-доменный iframe нужен только виджету чата,
            // у него отдельная цепочка (widgetFilterChain) выше.
            .headers(headers -> headers
                .frameOptions(frame -> frame.sameOrigin())
            );

        return http.build();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    /**
     * Какие запросы требуют CSRF-токен.
     * <ul>
     *   <li>Обычные страницы и формы — все изменяющие запросы (как по умолчанию).</li>
     *   <li>{@code /api/**} — изменяющие запросы <b>из браузера</b>. Браузер (и Electron,
     *       и Android WebView) сам добавляет заголовки {@code Origin}/{@code Sec-Fetch-Site},
     *       и сайт-злоумышленник не может их убрать — значит, подделать запрос от имени
     *       вошедшего сотрудника нельзя. Веб-интерфейс шлёт токен автоматически
     *       (перехват fetch/XHR в ui-common.js).</li>
     *   <li>Нативные мобильные приложения таких заголовков не шлют и токен не умеют —
     *       для них API работает как раньше (их сессию чужой сайт использовать не может:
     *       cookie живёт внутри приложения, а не в браузере).</li>
     * </ul>
     * Раньше CSRF для всего /api/** был отключён — любой открытый сотрудником сайт
     * мог отправить запрос в CRM от его имени.
     */
    static RequestMatcher browserCsrfMatcher() {
        return request -> {
            if (SAFE_METHODS.contains(request.getMethod())) return false;
            String path = request.getRequestURI().substring(request.getContextPath().length());
            if (!path.startsWith("/api/")) return true;
            return request.getHeader("Origin") != null || request.getHeader("Sec-Fetch-Site") != null;
        };
    }

    /**
     * Для путей /api/** отдаём чистый 401, для остальных — редирект на /login.
     */
    private AuthenticationEntryPoint apiAwareEntryPoint() {
        LinkedHashMap<RequestMatcher, AuthenticationEntryPoint> mappings = new LinkedHashMap<>();
        mappings.put(new AntPathRequestMatcher("/api/**"), new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED));

        DelegatingAuthenticationEntryPoint entryPoint = new DelegatingAuthenticationEntryPoint(mappings);
        entryPoint.setDefaultEntryPoint(new LoginUrlAuthenticationEntryPoint("/login"));
        return entryPoint;
    }
}
