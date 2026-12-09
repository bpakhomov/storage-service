package com.example.storage_service.mapper;

import com.example.storage_service.dto.CreateStorageVersionCommand;
import com.example.storage_service.dto.StorageResponseDto;
import com.example.storage_service.dto.request.StorageRequestDto;
import com.example.storage_service.entity.Storage;
import com.example.storage_service.exception.StorageValidationException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collections;
import java.util.Map;

@Component
public class StorageMapper {
    private static final TypeReference<Map<String, String>> SETTINGS_TYPE = new TypeReference<>() {};

    private final JsonMapper jsonMapper;

    public StorageMapper(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public StorageResponseDto toResponseDto(Storage storage) {
        if (storage == null) {
            throw new StorageValidationException("Storage must not be null");
        }
        Map<String, String> settings = deserializeSettings(storage.getSettings());
        return new StorageResponseDto(
                storage.getId(),
                storage.getStorageName(),
                settings,
                storage.getVersion(),
                storage.getStatus()
        );
    }

    public CreateStorageVersionCommand toCreateCommand(long userId, StorageRequestDto storageRequest) {
        validateCreateRequest(storageRequest);
        String serializedSettings = serializeSettings(storageRequest.settings());
        return new CreateStorageVersionCommand(userId, storageRequest.name(), serializedSettings);
    }

    private void validateCreateRequest(StorageRequestDto storageRequest) {
        if (storageRequest == null) {
            throw new StorageValidationException("Storage request must not be null");
        }
        if (storageRequest.settings() == null) {
            throw new StorageValidationException("Storage settings must not be null");
        }
    }

    private Map<String, String> deserializeSettings(String rawSettings) {
        if (rawSettings == null || rawSettings.isBlank()) {
            throw new StorageValidationException("Storage settings must not be blank");
        }
        Map<String, String> parsed = readSettingsJson(rawSettings);
        return parsed == null ? Map.of() : Collections.unmodifiableMap(parsed);
    }

    private Map<String, String> readSettingsJson(String rawSettings) {
        try {
            return jsonMapper.readValue(rawSettings, SETTINGS_TYPE);
        } catch (JacksonException exception) {
            throw new StorageValidationException("Storage settings must be valid JSON");
        }
    }

    private String serializeSettings(Map<String, String> settings) {
        try {
            return jsonMapper.writeValueAsString(settings);
        } catch (JacksonException exception) {
            throw new StorageValidationException("Storage settings must be serializable to JSON");
        }
    }
}
