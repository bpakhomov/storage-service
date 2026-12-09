package com.example.storage_service.dto;

public record CreateStorageVersionCommand(long userId, String storageName, String settings) { }
