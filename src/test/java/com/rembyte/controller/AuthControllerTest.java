package com.rembyte.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** /api/auth/*: вход для native-клиентов по JSON, не форма /login. */
@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    @Mock AuthenticationManager authenticationManager;
    AuthController controller;

    @BeforeEach
    void setUp() {
        controller = new AuthController(authenticationManager);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void login_successStoresAuthenticationInSessionAndReturnsUserInfo() {
        Authentication authenticated = new UsernamePasswordAuthenticationToken(
                "admin", "secret", AuthorityUtils.createAuthorityList("ROLE_ADMIN"));
        when(authenticationManager.authenticate(org.mockito.ArgumentMatchers.any())).thenReturn(authenticated);

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<?> result = controller.login(new AuthController.Credentials("admin", "secret"), request, response);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(Map.of("username", "admin", "roles", java.util.List.of("ROLE_ADMIN")));
        assertThat(request.getSession(false)).isNotNull(); // контекст сохранён в сессии для следующих запросов
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(authenticated);
    }

    @Test
    void login_badCredentialsReturns401WithoutTouchingSession() {
        when(authenticationManager.authenticate(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new BadCredentialsException("bad"));

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<?> result = controller.login(new AuthController.Credentials("admin", "wrong"), request, response);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(result.getBody()).isEqualTo(Map.of("error", "Неверный логин или пароль"));
        assertThat(request.getSession(false)).isNull();
    }

    @Test
    void login_lockedAccountReturns423WithFriendlyMessage() {
        when(authenticationManager.authenticate(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new LockedException("locked"));

        ResponseEntity<?> result = controller.login(
                new AuthController.Credentials("admin", "secret"),
                new MockHttpServletRequest(), new MockHttpServletResponse());

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.LOCKED);
        assertThat(result.getBody()).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("error", "Слишком много неудачных попыток входа. Аккаунт временно заблокирован, попробуйте позже.");
    }

    @Test
    void login_unexpectedAuthFailureReturns401WithGenericMessage() {
        when(authenticationManager.authenticate(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new RuntimeException("boom"));

        ResponseEntity<?> result = controller.login(
                new AuthController.Credentials("admin", "secret"),
                new MockHttpServletRequest(), new MockHttpServletResponse());

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(result.getBody()).isEqualTo(Map.of("error", "Не удалось войти"));
    }

    @Test
    void me_noAuthenticationReturns401() {
        SecurityContextHolder.clearContext();

        ResponseEntity<?> result = controller.me();

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void me_anonymousPrincipalTreatedAsUnauthenticated() {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new org.springframework.security.authentication.AnonymousAuthenticationToken(
                "key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
        SecurityContextHolder.setContext(context);

        ResponseEntity<?> result = controller.me();

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void me_authenticatedUserReturnsUsernameAndRoles() {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                "operator", "x", AuthorityUtils.createAuthorityList("ROLE_OPERATOR")));
        SecurityContextHolder.setContext(context);

        ResponseEntity<?> result = controller.me();

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(Map.of("username", "operator", "roles", java.util.List.of("ROLE_OPERATOR")));
    }

    @Test
    void logout_invalidatesExistingSessionAndClearsContext() {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                "admin", "x", AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
        SecurityContextHolder.setContext(context);

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpSession session = (MockHttpSession) request.getSession(true);

        ResponseEntity<?> result = controller.logout(request);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(Map.of("ok", true));
        assertThat(session.isInvalid()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void logout_noExistingSessionStillSucceeds() {
        MockHttpServletRequest request = new MockHttpServletRequest(); // getSession(false) stays null

        ResponseEntity<?> result = controller.logout(request);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
