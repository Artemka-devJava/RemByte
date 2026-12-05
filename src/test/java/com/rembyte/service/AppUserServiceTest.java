package com.rembyte.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rembyte.model.AppUser;
import com.rembyte.repository.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppUserServiceTest {

    @Mock AppUserRepository userRepository;
    @Mock com.rembyte.repository.OrderRepository orderRepository;
    final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    AppUserService service;

    @BeforeEach
    void setUp() {
        service = new AppUserService(userRepository, new LoginAttemptService(5, 15), encoder, orderRepository);
    }

    @Test
    void loadUserByUsername_passesStoredHashAndMapsRole() {
        String hash = encoder.encode("secret");
        when(userRepository.findByUsername("admin"))
                .thenReturn(Optional.of(new AppUser("admin", hash, "ADMIN", "Админ")));

        UserDetails details = service.loadUserByUsername("admin");

        assertThat(details.getPassword()).isEqualTo(hash).startsWith("{bcrypt}");
        assertThat(encoder.matches("secret", details.getPassword())).isTrue();
        assertThat(details.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_ADMIN");
    }

    /** Старая база до миграции паролей: открытый текст всё ещё должен пускать (как {noop}). */
    @Test
    void loadUserByUsername_legacyPlaintextStillWorksAsNoop() {
        when(userRepository.findByUsername("admin"))
                .thenReturn(Optional.of(new AppUser("admin", "secret", "ADMIN", "Админ")));

        UserDetails details = service.loadUserByUsername("admin");

        assertThat(details.getPassword()).isEqualTo("{noop}secret");
        assertThat(encoder.matches("secret", details.getPassword())).isTrue();
    }

    @Test
    void loadUserByUsername_unknownUserThrows() {
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.loadUserByUsername("ghost"))
                .isInstanceOf(UsernameNotFoundException.class);
    }

    @Test
    void loadUserByUsername_locksAccountAfterMaxFailedAttempts() {
        AppUser u = new AppUser("admin", encoder.encode("secret"), "ADMIN", "Админ");
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(u));

        LoginAttemptService attempts = new LoginAttemptService(3, 15);
        AppUserService withLockout = new AppUserService(userRepository, attempts, encoder, orderRepository);

        assertThat(withLockout.loadUserByUsername("admin").isAccountNonLocked()).isTrue();

        for (int i = 0; i < 3; i++) {
            attempts.onLoginFailure(new org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent(
                    new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("admin", "wrong"),
                    new org.springframework.security.authentication.BadCredentialsException("bad creds")));
        }

        assertThat(withLockout.loadUserByUsername("admin").isAccountNonLocked()).isFalse();
    }

    @Test
    void loadUserByUsername_disabledUserThrows() {
        AppUser u = new AppUser("bob", "pw", "OPERATOR", "Боб");
        u.setEnabled(false);
        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(u));

        assertThatThrownBy(() -> service.loadUserByUsername("bob"))
                .isInstanceOf(UsernameNotFoundException.class)
                .hasMessageContaining("заблокирован");
    }

    @Test
    void createUser_rejectsTakenUsername() {
        when(userRepository.existsByUsername("admin")).thenReturn(true);
        assertThatThrownBy(() -> service.createUser(new AppUser("admin", "secret1", "ADMIN", "A")))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("занят");
        verify(userRepository, never()).save(any());
    }

    @Test
    void createUser_storesHashNotPlaintext() {
        when(userRepository.existsByUsername("new")).thenReturn(false);
        when(userRepository.save(any(AppUser.class))).thenAnswer(i -> i.getArgument(0));

        AppUser saved = service.createUser(new AppUser("new", "secret1", "OPERATOR", "Новый"));

        assertThat(saved.getPassword()).startsWith("{bcrypt}").doesNotContain("secret1");
        assertThat(encoder.matches("secret1", saved.getPassword())).isTrue();
    }

    @Test
    void createUser_rejectsTooShortPassword() {
        when(userRepository.existsByUsername("new")).thenReturn(false);
        assertThatThrownBy(() -> service.createUser(new AppUser("new", "123", "OPERATOR", "Н")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("не короче");
        verify(userRepository, never()).save(any());
    }

    @Test
    void updateUser_changesPasswordOnlyWhenNonBlankProvided() {
        String oldHash = encoder.encode("oldpass");
        AppUser stored = new AppUser("op", oldHash, "OPERATOR", "Оп");
        when(userRepository.findById(1L)).thenReturn(Optional.of(stored));
        when(userRepository.save(any(AppUser.class))).thenAnswer(i -> i.getArgument(0));

        AppUser blankPw = new AppUser("op", "  ", "ADMIN", "Оп 2");
        service.updateUser(1L, blankPw);
        assertThat(stored.getPassword()).isEqualTo(oldHash);
        assertThat(stored.getRole()).isEqualTo("ADMIN");

        AppUser newPw = new AppUser("op", "brandnew", "ADMIN", "Оп 2");
        service.updateUser(1L, newPw);
        assertThat(stored.getPassword()).startsWith("{bcrypt}");
        assertThat(encoder.matches("brandnew", stored.getPassword())).isTrue();
    }

    @Test
    void initDefaultUsers_seedsHashedUsersOnlyWhenTableIsEmpty() {
        when(userRepository.count()).thenReturn(0L);
        service.initDefaultUsers("admin", "a", "operator", "o");

        ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);
        verify(userRepository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).allMatch(u -> u.getPassword().startsWith("{bcrypt}"));
        assertThat(encoder.matches("a", saved.getAllValues().get(0).getPassword())).isTrue();
    }

    @Test
    void initDefaultUsers_noOpWhenUsersExist() {
        when(userRepository.count()).thenReturn(5L);
        service.initDefaultUsers("admin", "a", "operator", "o");
        verify(userRepository, never()).save(any());
    }

    @Test
    void migratePlaintextPasswords_hashesOnlyLegacyOnes() {
        AppUser legacy = new AppUser("old", "plain123", "OPERATOR", "Старый");
        AppUser modern = new AppUser("new", encoder.encode("x"), "ADMIN", "Новый");
        String modernHash = modern.getPassword();
        when(userRepository.findAll()).thenReturn(List.of(legacy, modern));

        int migrated = service.migratePlaintextPasswords();

        assertThat(migrated).isEqualTo(1);
        assertThat(legacy.getPassword()).startsWith("{bcrypt}");
        assertThat(encoder.matches("plain123", legacy.getPassword())).isTrue();
        assertThat(modern.getPassword()).isEqualTo(modernHash);
        verify(userRepository, times(1)).save(legacy);
    }

    /** Регресс: GET /api/users раньше отдавал пароли открытым текстом. */
    @Test
    void passwordIsNeverSerializedToJson() throws Exception {
        AppUser u = new AppUser("admin", encoder.encode("secret"), "ADMIN", "Админ");
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(u);
        assertThat(json).doesNotContain("password").doesNotContain("bcrypt");

        AppUser parsed = new ObjectMapper().findAndRegisterModules()
                .readValue("{\"username\":\"x\",\"password\":\"fromForm\"}", AppUser.class);
        assertThat(parsed.getPassword()).isEqualTo("fromForm");
    }

    @Test
    void deleteUser_existingUserDelegatesToRepository() {
        when(userRepository.existsById(1L)).thenReturn(true);
        service.deleteUser(1L);
        verify(userRepository).deleteById(1L);
    }

    @Test
    void deleteUser_missingUserThrowsWithoutCallingDeleteById() {
        when(userRepository.existsById(404L)).thenReturn(false);

        assertThatThrownBy(() -> service.deleteUser(404L)).isInstanceOf(RuntimeException.class);

        verify(userRepository, never()).deleteById(any());
    }
}
