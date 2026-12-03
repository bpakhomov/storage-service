package com.example.storage_service.service;

import com.example.storage_service.dao.StorageDao;
import com.example.storage_service.dao.UserDao;
import com.example.storage_service.dto.CreateStorageVersionCommand;
import com.example.storage_service.dto.StorageKey;
import com.example.storage_service.dto.StorageResponseDto;
import com.example.storage_service.entity.Storage;
import com.example.storage_service.entity.StorageStatus;
import com.example.storage_service.entity.User;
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

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StorageServiceTest {
    private static final long USER_ID = 1L;
    private static final String STORAGE_NAME = "main-config";
    private static final String INITIAL_SETTINGS = "{\"theme\":\"dark\"}";
    private static final String UPDATED_SETTINGS = "{\"theme\":\"light\"}";

    private StorageDao storageDao;
    private StorageMapper storageMapper;
    private UserDao userDao;
    private StorageService storageService;

    @BeforeEach
    void setUp() {
        storageDao = mock(StorageDao.class);
        storageMapper = mock(StorageMapper.class);
        userDao = mock(UserDao.class);
        storageService = new StorageService(storageDao, storageMapper, userDao);
    }

    @Nested
    class CreateNewVersion {
        @Test
        void createsInitialActualVersionWhenNoPreviousExists() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
            when(storageDao.findLatestVersion(key)).thenReturn(Optional.empty());
            when(storageDao.save(any(Storage.class))).thenAnswer(invocation -> invocation.getArgument(0));

            Storage created = storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, "  " + STORAGE_NAME + "  ", INITIAL_SETTINGS)
            );

            assertThat(created.getVersion()).isEqualTo(Storage.INITIAL_VERSION);
            assertThat(created.getStatus()).isEqualTo(StorageStatus.ACTUAL);
            assertThat(created.isActual()).isTrue();
            assertThat(created.getStorageName()).isEqualTo(STORAGE_NAME);
            assertThat(created.getSettings()).isEqualTo(INITIAL_SETTINGS);
            assertThat(created.getUser()).isSameAs(user);
            verify(storageDao, never()).update(any());
            verify(storageDao).save(created);
        }

        @Test
        void deprecatesPreviousActualAndIncrementsVersionWhenLatestIsActual() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage existing = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
            when(storageDao.findLatestVersion(key)).thenReturn(Optional.of(existing));
            when(storageDao.save(any(Storage.class))).thenAnswer(invocation -> invocation.getArgument(0));

            Storage created = storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, UPDATED_SETTINGS)
            );

            assertThat(existing.getStatus()).isEqualTo(StorageStatus.DEPRECATED);
            assertThat(existing.isActual()).isFalse();
            assertThat(created.getVersion()).isEqualTo(2);
            assertThat(created.getStatus()).isEqualTo(StorageStatus.ACTUAL);
            assertThat(created.getSettings()).isEqualTo(UPDATED_SETTINGS);
            verify(storageDao).update(existing);
            verify(storageDao).save(created);
            verify(storageDao, never()).findActualVersion(any());
        }

        @Test
        void createsNextVersionWhenLatestWasAlreadyDeprecated() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage versionOne = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            versionOne.markDeprecated();
            Storage versionTwo = versionOne.createNextVersion(UPDATED_SETTINGS);
            versionTwo.markDeprecated();
            when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
            when(storageDao.findLatestVersion(key)).thenReturn(Optional.of(versionTwo));
            when(storageDao.findActualVersion(key)).thenReturn(Optional.empty());
            when(storageDao.save(any(Storage.class))).thenAnswer(invocation -> invocation.getArgument(0));

            Storage created = storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, "{\"theme\":\"system\"}")
            );

            assertThat(created.getVersion()).isEqualTo(3);
            assertThat(created.getStatus()).isEqualTo(StorageStatus.ACTUAL);
            verify(storageDao).findActualVersion(key);
            verify(storageDao, never()).update(any());
            verify(storageDao).save(created);
        }

        @Test
        void throwsWhenUserDoesNotExist() {
            when(userDao.findById(USER_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, INITIAL_SETTINGS)
            )).isInstanceOf(UserNotFoundException.class);

            verifyNoInteractions(storageDao);
        }

        @Test
        void throwsWhenCommandIsNull() {
            assertThatThrownBy(() -> storageService.createNewVersion(null))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(userDao, storageDao);
        }

        @ParameterizedTest
        @ValueSource(longs = {0L, -1L})
        void throwsWhenUserIdIsNotPositive(long invalidUserId) {
            assertThatThrownBy(() -> storageService.createNewVersion(
                    new CreateStorageVersionCommand(invalidUserId, STORAGE_NAME, INITIAL_SETTINGS)
            )).isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(userDao, storageDao);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        void throwsWhenStorageNameIsBlank(String invalidName) {
            assertThatThrownBy(() -> storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, invalidName, INITIAL_SETTINGS)
            )).isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(userDao, storageDao);
        }

        @Test
        void throwsWhenSettingsIsNull() {
            assertThatThrownBy(() -> storageService.createNewVersion(
                    new CreateStorageVersionCommand(USER_ID, STORAGE_NAME, null)
            )).isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(userDao, storageDao);
        }
    }

    @Nested
    class GetActualStorage {
        @Test
        void returnsActualStorageWhenFound() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage actual = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            StorageResponseDto expectedDto = new StorageResponseDto(
                    1L, STORAGE_NAME, Map.of("theme", "dark"), 1, StorageStatus.ACTUAL
            );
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
            StorageResponseDto expectedDto = new StorageResponseDto(
                    1L, STORAGE_NAME, Map.of("theme", "dark"), 1, StorageStatus.ACTUAL
            );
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
            Storage first = Storage.createInitial(user, "first", INITIAL_SETTINGS);
            Storage second = Storage.createInitial(user, "second", UPDATED_SETTINGS);
            when(storageDao.findAllActualByUserId(USER_ID)).thenReturn(List.of(first, second));

            List<Storage> storages = storageService.getUserActualStorages(USER_ID);

            assertThat(storages).containsExactly(first, second);
        }

        @Test
        void returnsAllVersionsAcrossStoragesForUser() {
            User user = createUser();
            Storage v1 = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            v1.setId(1L);
            v1.markDeprecated();
            Storage v2 = v1.createNextVersion(UPDATED_SETTINGS);
            v2.setId(2L);
            StorageResponseDto v1Dto = new StorageResponseDto(
                    1L, STORAGE_NAME, Map.of("theme", "dark"), 1, StorageStatus.DEPRECATED
            );
            StorageResponseDto v2Dto = new StorageResponseDto(
                    2L, STORAGE_NAME, Map.of("theme", "light"), 2, StorageStatus.ACTUAL
            );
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

    @Nested
    class DeprecateActualStorage {
        @Test
        void marksActualStorageDeprecated() {
            User user = createUser();
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            Storage actual = Storage.createInitial(user, STORAGE_NAME, INITIAL_SETTINGS);
            when(storageDao.findActualVersion(key)).thenReturn(Optional.of(actual));

            storageService.deprecateActualStorage(key);

            assertThat(actual.getStatus()).isEqualTo(StorageStatus.DEPRECATED);
            assertThat(actual.isActual()).isFalse();
            verify(storageDao).update(actual);
        }

        @Test
        void throwsWhenActualStorageMissing() {
            StorageKey key = new StorageKey(USER_ID, STORAGE_NAME);
            when(storageDao.findActualVersion(key)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> storageService.deprecateActualStorage(key))
                    .isInstanceOf(StorageNotFoundException.class);

            verify(storageDao, never()).update(any());
        }
    }

    private User createUser() {
        User user = new User("alice", "secret");
        user.setId(USER_ID);
        return user;
    }
}
