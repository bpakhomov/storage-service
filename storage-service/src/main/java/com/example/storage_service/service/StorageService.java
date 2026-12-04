package com.example.storage_service.service;

import com.example.storage_service.dao.StorageDao;
import com.example.storage_service.dao.UserDao;
import com.example.storage_service.dto.CreateStorageVersionCommand;
import com.example.storage_service.dto.StorageKey;
import com.example.storage_service.dto.StorageResponseDto;
import com.example.storage_service.entity.Storage;
import com.example.storage_service.entity.User;
import com.example.storage_service.exception.StorageNotFoundException;
import com.example.storage_service.exception.StorageValidationException;
import com.example.storage_service.exception.UserNotFoundException;
import com.example.storage_service.mapper.StorageMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

@Service
public class StorageService {
    private static final int LOCK_STRIPES = 256;
    private static final long MIN_ID = 1L;
    private static final int MIN_VERSION = 1;
    private static final String NULL_JSON_LITERAL = "null";

    private final StorageDao storageDao;
    private final Object[] storageLocks = createStorageLocks();
    private final StorageMapper storageMapper;
    private final UserDao userDao;
    private final TransactionTemplate transactionTemplate;

    public StorageService(StorageDao storageDao, StorageMapper storageMapper, UserDao userDao, TransactionTemplate transactionTemplate) {
        this.storageDao = storageDao;
        this.storageMapper = storageMapper;
        this.userDao = userDao;
        this.transactionTemplate = transactionTemplate;
    }

    public Storage createNewVersion(CreateStorageVersionCommand command) {
        validateCreateCommand(command);
        StorageKey key = normalizeKey(new StorageKey(command.userId(), command.storageName()));
        return executeLockedInTransaction(key, () -> createNewVersionInTransaction(command.settings(), key));
    }

    public StorageResponseDto activateStorageVersion(StorageKey key, int version) {
        StorageKey normalizedKey = normalizeAndValidateKey(key);
        validateVersion(version);
        return executeLockedInTransaction(
                normalizedKey,
                () -> activateStorageVersionInTransaction(normalizedKey, version)
        );
    }

    @Transactional(readOnly = true)
    public StorageResponseDto getActualStorage(StorageKey key) {
        StorageKey normalizedKey = normalizeAndValidateKey(key);
        Storage storage = storageDao.findActualVersion(normalizedKey)
                .orElseThrow(() -> buildStorageNotFound(normalizedKey));
        return storageMapper.toResponseDto(storage);
    }

    @Transactional(readOnly = true)
    public StorageResponseDto getStorageByVersion(StorageKey key, int version) {
        StorageKey normalizedKey = normalizeAndValidateKey(key);
        validateVersion(version);
        Storage storage = storageDao.findVersion(normalizedKey, version)
                .orElseThrow(() -> buildVersionNotFound(normalizedKey, version));
        return storageMapper.toResponseDto(storage);
    }

    @Transactional(readOnly = true)
    public List<StorageResponseDto> getUserActualStorages(long userId) {
        validateUserId(userId);
        return mapStoragesToDto(storageDao.findAllActualByUserId(userId));
    }

    @Transactional(readOnly = true)
    public List<StorageResponseDto> getAllUserStorages(long userId) {
        validateUserId(userId);
        return mapStoragesToDto(storageDao.findAllByUserId(userId));
    }

    @Transactional(readOnly = true)
    public List<Storage> getStorageVersions(StorageKey key) {
        StorageKey normalizedKey = normalizeAndValidateKey(key);
        List<Storage> versions = storageDao.findVersions(normalizedKey);
        return versions.isEmpty() ? List.of() : versions;
    }

    private void validateCreateCommand(CreateStorageVersionCommand command) {
        if (command == null) {
            throw new StorageValidationException("Create storage command must not be null");
        }
        validateUserId(command.userId());
        validateStorageName(command.storageName());
        validateSettings(command.settings());
    }

    private User loadUser(long userId) {
        return userDao.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("User not found: " + userId));
    }

    private <T> T executeLockedInTransaction(StorageKey key, Supplier<T> action) {
        synchronized (lockFor(key)) {
            return transactionTemplate.execute(_ -> action.get());
        }
    }

    private Storage createNewVersionInTransaction(String settings, StorageKey key) {
        User user = loadUser(key.userId());
        return saveNextVersion(user, key, settings);
    }

    private StorageResponseDto activateStorageVersionInTransaction(StorageKey key, int version) {
        Storage target = storageDao.findVersion(key, version)
                .orElseThrow(() -> buildVersionNotFound(key, version));
        if (target.isActual()) {
            return storageMapper.toResponseDto(target);
        }
        storageDao.findActualVersion(key).ifPresent(this::deprecateEntity);
        target.markActual();
        return storageMapper.toResponseDto(storageDao.update(target));
    }

    private Storage saveNextVersion(User user, StorageKey key, String settings) {
        Optional<Storage> latest = storageDao.findLatestVersion(key);
        if (latest.isEmpty()) {
            return storageDao.save(Storage.createInitial(user, key.storageName(), settings));
        }
        Storage latestStorage = latest.get();
        deprecateActiveVersion(key, latestStorage);
        return storageDao.save(latestStorage.createNextVersion(settings));
    }

    private void deprecateActiveVersion(StorageKey key, Storage latestStorage) {
        if (latestStorage.isActual()) {
            deprecateEntity(latestStorage);
            return;
        }
        storageDao.findActualVersion(key).ifPresent(this::deprecateEntity);
    }

    private void deprecateEntity(Storage storage) {
        storage.markDeprecated();
        storageDao.update(storage);
    }

    private List<StorageResponseDto> mapStoragesToDto(List<Storage> storages) {
        if (storages.isEmpty()) {
            return List.of();
        }
        return storages.stream().map(storageMapper::toResponseDto).toList();
    }

    private StorageKey normalizeAndValidateKey(StorageKey key) {
        if (key == null) {
            throw new StorageValidationException("Storage key must not be null");
        }
        validateUserId(key.userId());
        validateStorageName(key.storageName());
        return normalizeKey(key);
    }

    private StorageKey normalizeKey(StorageKey key) {
        return new StorageKey(key.userId(), key.storageName().trim());
    }

    private void validateUserId(long userId) {
        if (userId < MIN_ID) {
            throw new StorageValidationException("User id must be positive");
        }
    }

    private Object lockFor(StorageKey key) {
        int index = Math.floorMod(key.hashCode(), LOCK_STRIPES);
        return storageLocks[index];
    }

    private static Object[] createStorageLocks() {
        Object[] monitors = new Object[LOCK_STRIPES];
        Arrays.setAll(monitors, _ -> new Object());
        return monitors;
    }

    private void validateStorageName(String storageName) {
        if (storageName == null || storageName.isBlank()) {
            throw new StorageValidationException("Storage name must not be blank");
        }
    }

    private void validateSettings(String settings) {
        if (settings == null || settings.isBlank() || NULL_JSON_LITERAL.equals(settings.trim())) {
            throw new StorageValidationException("Storage settings must not be null or blank");
        }
    }

    private void validateVersion(int version) {
        if (version < MIN_VERSION) {
            throw new StorageValidationException("Storage version must be positive");
        }
    }

    private StorageNotFoundException buildStorageNotFound(StorageKey key) {
        return new StorageNotFoundException(
                "Actual storage not found for user " + key.userId() + " and name " + key.storageName()
        );
    }

    private StorageNotFoundException buildVersionNotFound(StorageKey key, int version) {
        return new StorageNotFoundException(
                "Storage version " + version + " not found for user " + key.userId() + " and name " + key.storageName()
        );
    }
}
