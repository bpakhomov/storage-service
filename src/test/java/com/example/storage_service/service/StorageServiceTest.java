package com.example.storage_service.service;

import com.example.storage_service.dao.StorageDao;
import com.example.storage_service.dao.UserDao;
import com.example.storage_service.dto.CreateStorageVersionCommand;
import com.example.storage_service.dto.StorageKey;
import com.example.storage_service.dto.StorageResponseDto;
import com.example.storage_service.entity.Storage;
import com.example.storage_service.entity.StorageStatus;
import com.example.storage_service.entity.User;
import com.example.storage_service.exception.StorageLockException;
import com.example.storage_service.exception.StorageNotFoundException;
import com.example.storage_service.exception.StorageValidationException;
import com.example.storage_service.exception.UserNotFoundException;
import com.example.storage_service.mapper.StorageMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StorageServiceTest {
    private static final long USER_ID = 1L;
    private static final String STORAGE_NAME = "main-config";
    private static final String FIRST_STORAGE_NAME = "first";
    private static final String SECOND_STORAGE_NAME = "second";
    private static final String INITIAL_SETTINGS = "{\"theme\":\"dark\"}";
    private static final String UPDATED_SETTINGS = "{\"theme\":\"light\"}";
    private static final String THIRD_SETTINGS = "{\"theme\":\"system\"}";
    private static final String LOCK_ERROR_MESSAGE = "Failed to acquire lock";
    private static final Map<String, String> INITIAL_SETTINGS_MAP = Map.of("theme", "dark");
    private static final Map<String, String> UPDATED_SETTINGS_MAP = Map.of("theme", "light");
    private static final Map<String, String> THIRD_SETTINGS_MAP = Map.of("theme", "system");

    private StorageDao storageDao;
    private StorageMapper storageMapper;
    private UserDao userDao;
    private PlatformTransactionManager transactionManager;
    private TransactionTemplate transactionTemplate;
    private RedissonService redissonService;
    private StorageService storageService;

    @BeforeEach
    void setUp() {
        storageDao = mock(StorageDao.class);
        storageMapper = mock(StorageMapper.class);
        userDao = mock(UserDao.class);
        transactionManager = mock(PlatformTransactionManager.class);
        transactionTemplate = new TransactionTemplate(transactionManager);
        redissonService = mock(RedissonService.class);
        doAnswer(invocation -> invocation.getArgument(1, Supplier.class).get())
                .when(redissonService)
                .executeWithLock(any(), any());
        storageService = new StorageService(
                storageDao,
                storageMapper,
                userDao,
                transactionTemplate,
                redissonService
        );
    }

    @Nested
    class CreateNewVersion {
        @Test
        void createsInitialActualVersionWhenNoPreviousExists() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            StorageResponseDto expectedDto = createActualDto(1, INITIAL_SETTINGS_MAP);
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
            when(storageDao.findLatestVersion(key)).thenReturn(Optional.empty());
            when(storageDao.save(any(Storage.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(storageMapper.toResponseDto(any(Storage.class))).thenReturn(expectedDto);

            StorageResponseDto created = storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, "  " + STORAGE_NAME + "  ", INITIAL_SETTINGS)
            );

            assertThat(created).isEqualTo(expectedDto);
            ArgumentCaptor<Storage> savedCaptor = ArgumentCaptor.forClass(Storage.class);
            verify(storageDao).save(savedCaptor.capture());
            Storage saved = savedCaptor.getValue();
            assertThat(saved.getVersion()).isEqualTo(Storage.INITIAL_VERSION);
            assertThat(saved.getStatus()).isEqualTo(StorageStatus.ACTUAL);
            assertThat(saved.isActual()).isTrue();
            assertThat(saved.getStorageName()).isEqualTo(STORAGE_NAME);
            assertThat(saved.getSettings()).isEqualTo(INITIAL_SETTINGS);
            assertThat(saved.getUser()).isSameAs(user);
            verify(storageDao, never()).update(any());
            verify(storageMapper).toResponseDto(saved);
            verify(redissonService).executeWithLock(eq(key), any());
        }

        @Test
        void deprecatesPreviousActualAndIncrementsVersionWhenLatestIsActual() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage existing = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            StorageResponseDto expectedDto = createActualDto(2, UPDATED_SETTINGS_MAP);
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
            when(storageDao.findLatestVersion(key)).thenReturn(Optional.of(existing));
            when(storageDao.save(any(Storage.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(storageMapper.toResponseDto(any(Storage.class))).thenReturn(expectedDto);

            StorageResponseDto created = storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, UPDATED_SETTINGS)
            );

            assertThat(created).isEqualTo(expectedDto);
            assertThat(existing.getStatus()).isEqualTo(StorageStatus.DEPRECATED);
            assertThat(existing.isActual()).isFalse();
            ArgumentCaptor<Storage> savedCaptor = ArgumentCaptor.forClass(Storage.class);
            verify(storageDao).update(existing);
            verify(storageDao).save(savedCaptor.capture());
            Storage saved = savedCaptor.getValue();
            assertThat(saved.getVersion()).isEqualTo(2);
            assertThat(saved.getStatus()).isEqualTo(StorageStatus.ACTUAL);
            assertThat(saved.getSettings()).isEqualTo(UPDATED_SETTINGS);
            verify(storageDao, never()).findActualVersion(any());
            verify(storageMapper).toResponseDto(saved);
            verify(redissonService).executeWithLock(eq(key), any());
        }

        @Test
        void createsNextVersionWhenLatestWasAlreadyDeprecated() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage versionOne = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            versionOne.markDeprecated();
            Storage versionTwo = versionOne.createNextVersion(UPDATED_SETTINGS);
            versionTwo.markDeprecated();
            StorageResponseDto expectedDto = createActualDto(3, THIRD_SETTINGS_MAP);
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
            when(storageDao.findLatestVersion(key)).thenReturn(Optional.of(versionTwo));
            when(storageDao.findActualVersion(key)).thenReturn(Optional.empty());
            when(storageDao.save(any(Storage.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(storageMapper.toResponseDto(any(Storage.class))).thenReturn(expectedDto);

            StorageResponseDto created = storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, THIRD_SETTINGS)
            );

            assertThat(created).isEqualTo(expectedDto);
            ArgumentCaptor<Storage> savedCaptor = ArgumentCaptor.forClass(Storage.class);
            verify(storageDao).findActualVersion(key);
            verify(storageDao, never()).update(any());
            verify(storageDao).save(savedCaptor.capture());
            Storage saved = savedCaptor.getValue();
            assertThat(saved.getVersion()).isEqualTo(3);
            assertThat(saved.getStatus()).isEqualTo(StorageStatus.ACTUAL);
            verify(storageMapper).toResponseDto(saved);
            verify(redissonService).executeWithLock(eq(key), any());
        }

        @Test
        void deprecatesReactivatedOlderVersionWhenLatestWasDeprecated() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage versionOne = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            Storage versionTwo = versionOne.createNextVersion(UPDATED_SETTINGS);
            versionTwo.markDeprecated();
            StorageResponseDto expectedDto = createActualDto(3, THIRD_SETTINGS_MAP);
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
            when(storageDao.findLatestVersion(key)).thenReturn(Optional.of(versionTwo));
            when(storageDao.findActualVersion(key)).thenReturn(Optional.of(versionOne));
            when(storageDao.save(any(Storage.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(storageMapper.toResponseDto(any(Storage.class))).thenReturn(expectedDto);

            StorageResponseDto created = storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, THIRD_SETTINGS)
            );

            assertThat(created).isEqualTo(expectedDto);
            assertThat(versionOne.isActual()).isFalse();
            assertThat(versionOne.getStatus()).isEqualTo(StorageStatus.DEPRECATED);
            verify(storageDao).update(versionOne);
            verify(storageDao).save(any(Storage.class));
        }

        @Test
        void throwsWhenUserDoesNotExist() {
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            when(userDao.findById(USER_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, INITIAL_SETTINGS)
            )).isInstanceOf(UserNotFoundException.class);

            verify(redissonService).executeWithLock(eq(key), any());
            verifyNoInteractions(storageDao, storageMapper);
        }

        @Test
        void throwsWhenLockAcquisitionFails() {
            doThrow(new StorageLockException(LOCK_ERROR_MESSAGE))
                    .when(redissonService)
                    .executeWithLock(any(), any());

            assertThatThrownBy(() -> storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, INITIAL_SETTINGS)
            )).isInstanceOf(StorageLockException.class);

            verifyNoInteractions(userDao, storageDao, storageMapper, transactionManager);
        }

        @Test
        void throwsWhenCommandIsNull() {
            assertThatThrownBy(() -> storageService.createNewVersion(null))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(redissonService, userDao, storageDao, storageMapper);
        }

        @ParameterizedTest
        @ValueSource(longs = {0L, -1L})
        void throwsWhenUserIdIsNotPositive(long invalidUserId) {
            assertThatThrownBy(() -> storageService.createNewVersion(
                    new CreateStorageVersionCommand(invalidUserId, STORAGE_NAME, INITIAL_SETTINGS)
            )).isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(redissonService, userDao, storageDao, storageMapper);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        void throwsWhenStorageNameIsBlank(String invalidName) {
            assertThatThrownBy(() -> storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, invalidName, INITIAL_SETTINGS)
            )).isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(redissonService, userDao, storageDao, storageMapper);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t", "null"})
        void throwsWhenSettingsIsInvalid(String invalidSettings) {
            assertThatThrownBy(() -> storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, invalidSettings)
            )).isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(redissonService, userDao, storageDao, storageMapper);
        }
    }

    @Nested
    class ActivateStorageVersion {
        @Test
        void activatesTargetVersionAndDeprecatesCurrentActual() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage versionOne = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            versionOne.setId(1L);
            versionOne.markDeprecated();
            Storage versionTwo = versionOne.createNextVersion(UPDATED_SETTINGS);
            versionTwo.setId(2L);
            StorageResponseDto expectedDto = createActualDto(1, INITIAL_SETTINGS_MAP);
            when(storageDao.findVersion(key, 1)).thenReturn(Optional.of(versionOne));
            when(storageDao.findActualVersion(key)).thenReturn(Optional.of(versionTwo));
            when(storageDao.update(versionOne)).thenReturn(versionOne);
            when(storageMapper.toResponseDto(versionOne)).thenReturn(expectedDto);

            StorageResponseDto activated = storageService.activateStorageVersion(
                    new StorageKey(USER_ID, "  " + STORAGE_NAME + "  "),
                    1
            );

            assertThat(activated).isEqualTo(expectedDto);
            assertThat(versionTwo.isActual()).isFalse();
            assertThat(versionTwo.getStatus()).isEqualTo(StorageStatus.DEPRECATED);
            assertThat(versionOne.isActual()).isTrue();
            assertThat(versionOne.getStatus()).isEqualTo(StorageStatus.ACTUAL);
            verify(storageDao).update(versionTwo);
            verify(storageDao).update(versionOne);
            verify(redissonService).executeWithLock(eq(key), any());
        }

        @Test
        void activatesTargetVersionWhenNoCurrentActualExists() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage versionOne = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            versionOne.setId(1L);
            versionOne.markDeprecated();
            StorageResponseDto expectedDto = createActualDto(1, INITIAL_SETTINGS_MAP);
            when(storageDao.findVersion(key, 1)).thenReturn(Optional.of(versionOne));
            when(storageDao.findActualVersion(key)).thenReturn(Optional.empty());
            when(storageDao.update(versionOne)).thenReturn(versionOne);
            when(storageMapper.toResponseDto(versionOne)).thenReturn(expectedDto);

            StorageResponseDto activated = storageService.activateStorageVersion(key, 1);

            assertThat(activated).isEqualTo(expectedDto);
            assertThat(versionOne.isActual()).isTrue();
            verify(storageDao).update(versionOne);
            verify(redissonService).executeWithLock(eq(key), any());
        }

        @Test
        void returnsDtoWithoutUpdatesWhenTargetIsAlreadyActual() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage versionOne = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            versionOne.setId(1L);
            StorageResponseDto expectedDto = createActualDto(1, INITIAL_SETTINGS_MAP);
            when(storageDao.findVersion(key, 1)).thenReturn(Optional.of(versionOne));
            when(storageMapper.toResponseDto(versionOne)).thenReturn(expectedDto);

            StorageResponseDto activated = storageService.activateStorageVersion(key, 1);

            assertThat(activated).isEqualTo(expectedDto);
            verify(storageDao, never()).findActualVersion(any());
            verify(storageDao, never()).update(any());
            verify(redissonService).executeWithLock(eq(key), any());
        }

        @Test
        void throwsWhenTargetVersionNotFound() {
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            when(storageDao.findVersion(key, 99)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> storageService.activateStorageVersion(key, 99))
                    .isInstanceOf(StorageNotFoundException.class);

            verify(redissonService).executeWithLock(eq(key), any());
            verify(storageDao, never()).update(any());
            verifyNoInteractions(storageMapper);
        }

        @Test
        void throwsWhenLockAcquisitionFails() {
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            doThrow(new StorageLockException(LOCK_ERROR_MESSAGE))
                    .when(redissonService)
                    .executeWithLock(any(), any());

            assertThatThrownBy(() -> storageService.activateStorageVersion(key, 1))
                    .isInstanceOf(StorageLockException.class);

            verifyNoInteractions(storageDao, storageMapper, transactionManager);
        }

        @Test
        void throwsWhenKeyIsNull() {
            assertThatThrownBy(() -> storageService.activateStorageVersion(null, 1))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(redissonService, storageDao, storageMapper);
        }

        @ParameterizedTest
        @ValueSource(longs = {0L, -1L})
        void throwsWhenUserIdIsNotPositive(long invalidUserId) {
            StorageKey key = new StorageKey(invalidUserId, STORAGE_NAME);

            assertThatThrownBy(() -> storageService.activateStorageVersion(key, 1))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(redissonService, storageDao, storageMapper);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        void throwsWhenStorageNameIsBlank(String invalidName) {
            StorageKey key = new StorageKey(USER_ID, invalidName);

            assertThatThrownBy(() -> storageService.activateStorageVersion(key, 1))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(redissonService, storageDao, storageMapper);
        }

        @ParameterizedTest
        @ValueSource(ints = {0, -1})
        void throwsWhenVersionIsNotPositive(int invalidVersion) {
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);

            assertThatThrownBy(() -> storageService.activateStorageVersion(key, invalidVersion))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(redissonService, storageDao, storageMapper);
        }
    }

    @Nested
    class GetActualStorage {
        @Test
        void returnsActualStorageWhenFound() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage actual = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            StorageResponseDto expectedDto = createActualDto(1, INITIAL_SETTINGS_MAP);
            when(storageDao.findActualVersion(key)).thenReturn(Optional.of(actual));
            when(storageMapper.toResponseDto(actual)).thenReturn(expectedDto);

            StorageResponseDto found = storageService.getActualStorage(new StorageKey(USER_ID, " " + STORAGE_NAME + " "));

            assertThat(found).isEqualTo(expectedDto);
            verify(storageMapper).toResponseDto(actual);
        }

        @Test
        void throwsWhenActualStorageMissing() {
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            when(storageDao.findActualVersion(key)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> storageService.getActualStorage(key))
                    .isInstanceOf(StorageNotFoundException.class);

            verifyNoInteractions(storageMapper);
        }

        @Test
        void throwsWhenKeyIsNull() {
            assertThatThrownBy(() -> storageService.getActualStorage(null))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(storageDao, storageMapper);
        }
    }

    @Nested
    class GetStorageByVersion {
        @Test
        void returnsRequestedVersionWhenFound() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage versionOne = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            StorageResponseDto expectedDto = createActualDto(1, INITIAL_SETTINGS_MAP);
            when(storageDao.findVersion(key, 1)).thenReturn(Optional.of(versionOne));
            when(storageMapper.toResponseDto(versionOne)).thenReturn(expectedDto);

            StorageResponseDto found = storageService.getStorageByVersion(key, 1);

            assertThat(found).isEqualTo(expectedDto);
            verify(storageMapper).toResponseDto(versionOne);
        }

        @Test
        void throwsWhenVersionNotFound() {
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            when(storageDao.findVersion(key, 99)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> storageService.getStorageByVersion(key, 99))
                    .isInstanceOf(StorageNotFoundException.class);

            verifyNoInteractions(storageMapper);
        }

        @ParameterizedTest
        @ValueSource(ints = {0, -1})
        void throwsWhenVersionIsNotPositive(int invalidVersion) {
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);

            assertThatThrownBy(() -> storageService.getStorageByVersion(key, invalidVersion))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(storageDao, storageMapper);
        }
    }

    @Nested
    class GetUserStorages {
        @Test
        void returnsMultipleActualStoragesForSingleUser() {
            User user = createUser();
            Storage first = Storage.createInitial(user, FIRST_STORAGE_NAME, INITIAL_SETTINGS);
            first.setId(1L);
            Storage second = Storage.createInitial(user, SECOND_STORAGE_NAME, UPDATED_SETTINGS);
            second.setId(2L);
            StorageResponseDto firstDto = new StorageResponseDto(
                    1L, FIRST_STORAGE_NAME, INITIAL_SETTINGS_MAP, 1, StorageStatus.ACTUAL
            );
            StorageResponseDto secondDto = new StorageResponseDto(
                    2L, SECOND_STORAGE_NAME, UPDATED_SETTINGS_MAP, 1, StorageStatus.ACTUAL
            );
            when(storageDao.findAllActualByUserId(USER_ID)).thenReturn(List.of(first, second));
            when(storageMapper.toResponseDto(first)).thenReturn(firstDto);
            when(storageMapper.toResponseDto(second)).thenReturn(secondDto);

            List<StorageResponseDto> storages = storageService.getUserActualStorages(USER_ID);

            assertThat(storages).containsExactly(firstDto, secondDto);
            verify(storageMapper).toResponseDto(first);
            verify(storageMapper).toResponseDto(second);
        }

        @Test
        void returnsAllVersionsAcrossStoragesForUser() {
            User user = createUser();
            Storage v1 = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            v1.setId(1L);
            v1.markDeprecated();
            Storage v2 = v1.createNextVersion(UPDATED_SETTINGS);
            v2.setId(2L);
            StorageResponseDto v1Dto = createDeprecatedDto(1, INITIAL_SETTINGS_MAP);
            StorageResponseDto v2Dto = createActualDto(2, UPDATED_SETTINGS_MAP);
            when(storageDao.findAllByUserId(USER_ID)).thenReturn(List.of(v2, v1));
            when(storageMapper.toResponseDto(v2)).thenReturn(v2Dto);
            when(storageMapper.toResponseDto(v1)).thenReturn(v1Dto);

            List<StorageResponseDto> storages = storageService.getAllUserStorages(USER_ID);

            assertThat(storages).containsExactly(v2Dto, v1Dto);
            verify(storageMapper).toResponseDto(v2);
            verify(storageMapper).toResponseDto(v1);
        }

        @Test
        void returnsEmptyListWhenUserHasNoStorages() {
            when(storageDao.findAllByUserId(USER_ID)).thenReturn(List.of());

            List<StorageResponseDto> storages = storageService.getAllUserStorages(USER_ID);

            assertThat(storages).isEmpty();
            verifyNoInteractions(storageMapper);
        }

        @Test
        void returnsVersionHistoryForStorageKey() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage v1 = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            v1.markDeprecated();
            Storage v2 = v1.createNextVersion(UPDATED_SETTINGS);
            when(storageDao.findVersions(key)).thenReturn(List.of(v2, v1));

            List<Storage> versions = storageService.getStorageVersions(key);

            assertThat(versions).containsExactly(v2, v1);
        }
    }

    private User createUser() {
        User user = new User("alice", "secret");
        user.setId(USER_ID);
        return user;
    }

    private StorageResponseDto createActualDto(int version, Map<String, String> settings) {
        return new StorageResponseDto(version, STORAGE_NAME, settings, version, StorageStatus.ACTUAL);
    }

    private StorageResponseDto createDeprecatedDto(int version, Map<String, String> settings) {
        return new StorageResponseDto(version, STORAGE_NAME, settings, version, StorageStatus.DEPRECATED);
    }
}
