package com.example.storage_service.service;

import com.example.storage_service.dao.UserDao;
import com.example.storage_service.dto.RegisterUserCommand;
import com.example.storage_service.entity.User;
import com.example.storage_service.entity.UserStatus;
import com.example.storage_service.exception.DuplicateUsernameException;
import com.example.storage_service.exception.StorageValidationException;
import com.example.storage_service.exception.UserNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserServiceTest {
    private static final long USER_ID = 1L;
    private static final String USERNAME = "alice";
    private static final String PASSWORD = "secret";
    private static final String ENCODED_PASSWORD = "$2a$10$encodedPassword";

    private UserDao userDao;
    private PasswordEncoder passwordEncoder;
    private PlatformTransactionManager transactionManager;
    private TransactionTemplate transactionTemplate;
    private UserService userService;

    @BeforeEach
    void setUp() {
        userDao = mock(UserDao.class);
        passwordEncoder = mock(PasswordEncoder.class);
        transactionManager = mock(PlatformTransactionManager.class);
        transactionTemplate = new TransactionTemplate(transactionManager);
        userService = new UserService(userDao, passwordEncoder, transactionTemplate);
    }

    @Nested
    class RegisterUser {
        @Test
        void registersNewUserWithEncodedPasswordWhenUsernameAvailable() {
            when(userDao.findByUsername(USERNAME)).thenReturn(Optional.empty());
            when(passwordEncoder.encode(PASSWORD)).thenReturn(ENCODED_PASSWORD);
            when(userDao.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

            User saved = userService.registerUser(new RegisterUserCommand(" " + USERNAME + " ", PASSWORD));

            assertThat(saved.getUsername()).isEqualTo(USERNAME);
            assertThat(saved.getPassword()).isEqualTo(ENCODED_PASSWORD);
            assertThat(saved.getStatus()).isEqualTo(UserStatus.ACTIVE);
            verify(userDao).save(saved);
            InOrder executionOrder = inOrder(transactionManager, passwordEncoder);
            executionOrder.verify(transactionManager).commit(any());
            executionOrder.verify(passwordEncoder).encode(PASSWORD);
            executionOrder.verify(transactionManager).commit(any());
        }

        @Test
        void throwsDuplicateUsernameWhenSaveFailsWithDataIntegrityViolation() {
            when(userDao.findByUsername(USERNAME)).thenReturn(Optional.empty());
            when(passwordEncoder.encode(PASSWORD)).thenReturn(ENCODED_PASSWORD);
            when(userDao.save(any(User.class))).thenThrow(new DataIntegrityViolationException("duplicate username"));

            assertThatThrownBy(() -> userService.registerUser(new RegisterUserCommand(USERNAME, PASSWORD)))
                    .isInstanceOf(DuplicateUsernameException.class);
        }

        @Test
        void throwsWhenUsernameAlreadyTaken() {
            when(userDao.findByUsername(USERNAME)).thenReturn(Optional.of(new User(USERNAME, ENCODED_PASSWORD)));

            assertThatThrownBy(() -> userService.registerUser(new RegisterUserCommand(USERNAME, PASSWORD)))
                    .isInstanceOf(DuplicateUsernameException.class);

            verify(userDao, never()).save(any());
            verifyNoInteractions(passwordEncoder);
        }

        @Test
        void throwsWhenCommandIsNull() {
            assertThatThrownBy(() -> userService.registerUser(null))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(userDao, passwordEncoder);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        void throwsWhenUsernameIsBlank(String invalidUsername) {
            assertThatThrownBy(() -> userService.registerUser(new RegisterUserCommand(invalidUsername, PASSWORD)))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(userDao, passwordEncoder);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        void throwsWhenPasswordIsBlank(String invalidPassword) {
            assertThatThrownBy(() -> userService.registerUser(new RegisterUserCommand(USERNAME, invalidPassword)))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(userDao, passwordEncoder);
        }
    }

    @Nested
    class GetById {
        @Test
        void returnsUserWhenPresent() {
            User user = new User(USERNAME, ENCODED_PASSWORD);
            user.setId(USER_ID);
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));

            User found = userService.getById(USER_ID);

            assertThat(found).isSameAs(user);
        }

        @Test
        void throwsWhenUserNotFound() {
            when(userDao.findById(USER_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> userService.getById(USER_ID))
                    .isInstanceOf(UserNotFoundException.class);
        }

        @ParameterizedTest
        @ValueSource(longs = {0L, -1L})
        void throwsWhenUserIdIsNotPositive(long invalidId) {
            assertThatThrownBy(() -> userService.getById(invalidId))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(userDao);
        }
    }

    @Nested
    class UpdateStatusAndDelete {
        @Test
        void deactivatesUser() {
            User user = new User(USERNAME, ENCODED_PASSWORD);
            user.setId(USER_ID);
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
            when(userDao.update(user)).thenReturn(user);

            User updated = userService.deactivateById(USER_ID);

            assertThat(updated.getStatus()).isEqualTo(UserStatus.DISABLED);
            assertThat(updated.isActive()).isFalse();
            verify(userDao).update(user);
        }

        @Test
        void activatesUser() {
            User user = new User(USERNAME, ENCODED_PASSWORD);
            user.setId(USER_ID);
            user.setStatus(UserStatus.DISABLED);
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
            when(userDao.update(user)).thenReturn(user);

            User updated = userService.activateById(USER_ID);

            assertThat(updated.getStatus()).isEqualTo(UserStatus.ACTIVE);
            assertThat(updated.isActive()).isTrue();
            verify(userDao).update(user);
        }

        @Test
        void returnsAllUsers() {
            User alice = new User(USERNAME, ENCODED_PASSWORD);
            when(userDao.findAll()).thenReturn(List.of(alice));

            List<User> users = userService.getAll();

            assertThat(users).containsExactly(alice);
        }

        @Test
        void deletesExistingUser() {
            when(userDao.deleteById(USER_ID)).thenReturn(true);

            userService.deleteById(USER_ID);

            verify(userDao).deleteById(USER_ID);
        }

        @Test
        void throwsWhenDeletingMissingUser() {
            when(userDao.deleteById(USER_ID)).thenReturn(false);

            assertThatThrownBy(() -> userService.deleteById(USER_ID))
                    .isInstanceOf(UserNotFoundException.class);
        }
    }
}
