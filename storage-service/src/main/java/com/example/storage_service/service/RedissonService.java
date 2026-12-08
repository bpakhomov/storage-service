package com.example.storage_service.service;

import com.example.storage_service.dto.StorageKey;
import com.example.storage_service.exception.StorageLockException;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Service
public class RedissonService {
    private static final long LOCK_WAIT_SECONDS = 15;
    private static final String STORAGE_LOCK_PREFIX = "lock:storage:";

    private final RedissonClient redissonClient;

    public RedissonService(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    public <T> T executeWithLock(StorageKey key, Supplier<T> action) {
        RLock lock = redissonClient.getLock(buildLockKey(key));
        acquire(lock, key);
        try {
            return action.get();
        } finally {
            release(lock);
        }
    }

    private String buildLockKey(StorageKey key) {
        return STORAGE_LOCK_PREFIX + key.userId() + ":" + key.storageName();
    }

    private void acquire(RLock lock, StorageKey key) {
        try {
            boolean acquired = lock.tryLock(LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
            if (!acquired) {
                throw new StorageLockException("failed to acquire lock for storage: " + key.storageName());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StorageLockException("interrupted while waiting for: " + key.storageName());
        }
    }

    private static void release(RLock lock) {
        if (lock.isHeldByCurrentThread()) {
            lock.unlock();
        }
    }
}
