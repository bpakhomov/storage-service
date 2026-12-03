package com.example.storage_service.exception;

public class StorageValidationException extends RuntimeException {
    public StorageValidationException(String message) {
        super(message);
    }
}
