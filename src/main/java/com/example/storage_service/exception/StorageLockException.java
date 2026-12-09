package com.example.storage_service.exception;

public class StorageLockException extends RuntimeException {
    public StorageLockException(String message) {
        super(message);
    }
}
