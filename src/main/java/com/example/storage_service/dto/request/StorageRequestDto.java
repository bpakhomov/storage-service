package com.example.storage_service.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

@Schema
public record StorageRequestDto(
        @Schema String name,
        @Schema Map<String, String> settings
) { }
