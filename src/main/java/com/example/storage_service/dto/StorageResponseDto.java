package com.example.storage_service.dto;

import com.example.storage_service.entity.StorageStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

@Schema
public record StorageResponseDto(
        @Schema long id,
        @Schema String name,
        @Schema Map<String, String> settings,
        @Schema int version,
        @Schema StorageStatus status
) {
}
