package com.example.storage_service.service;

import com.example.storage_service.dao.UserDao;
import com.example.storage_service.dto.RegisterUserCommand;
import com.example.storage_service.entity.User;
import com.example.storage_service.entity.UserStatus;
import com.example.storage_service.exception.DuplicateUsernameException;
import com.example.storage_service.exception.StorageValidationException;
import com.example.storage_service.exception.UserNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
public class UserService {
    private static final long MIN_ID = 1L;

    private final UserDao userDao;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserDao userDao, PasswordEncoder passwordEncoder) {
        this.userDao = userDao;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public User registerUser(RegisterUserCommand command) {
        validateRegisterCommand(command);
        String username = command.username().trim();
        ensureUsernameAvailable(username);
        String encodedPassword = passwordEncoder.encode(command.password());
        return userDao.save(new User(username, encodedPassword));
    }

    @Transactional(readOnly = true)
    public User getById(long userId) {
        validateUserId(userId);
        return requireUserById(userId);
    }

    @Transactional(readOnly = true)
    public Optional<User> findByUsername(String username) {
        if (!hasText(username)) {
            return Optional.empty();
        }
        return userDao.findByUsername(username.trim());
    }

    @Transactional(readOnly = true)
    public List<User> getAll() {
        List<User> users = userDao.findAll();
        return users.isEmpty() ? List.of() : users;
    }

    @Transactional
    public User deactivateById(long userId) {
        return updateStatus(userId, UserStatus.DISABLED);
    }

    @Transactional
    public User activateById(long userId) {
        return updateStatus(userId, UserStatus.ACTIVE);
    }

    @Transactional
    public void deleteById(long userId) {
        validateUserId(userId);
        boolean deleted = userDao.deleteById(userId);
        if (!deleted) {
            throw new UserNotFoundException("User not found: " + userId);
        }
    }

    private void validateRegisterCommand(RegisterUserCommand command) {
        if (command == null) {
            throw new StorageValidationException("Register command must not be null");
        }
        validateRequiredText(command.username(), "Username must not be blank");
        validateRequiredText(command.password(), "Password must not be blank");
    }

    private void ensureUsernameAvailable(String username) {
        if (userDao.findByUsername(username).isPresent()) {
            throw new DuplicateUsernameException("Username already exists: " + username);
        }
    }

    private User updateStatus(long userId, UserStatus status) {
        validateUserId(userId);
        User user = requireUserById(userId);
        user.setStatus(status);
        return userDao.update(user);
    }

    private User requireUserById(long userId) {
        return userDao.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("User not found: " + userId));
    }

    private void validateUserId(long userId) {
        if (userId < MIN_ID) {
            throw new StorageValidationException("User id must be positive");
        }
    }

    private void validateRequiredText(String value, String message) {
        if (!hasText(value)) {
            throw new StorageValidationException(message);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
