package com.example.storage_service.dao;

import com.example.storage_service.dto.StorageKey;
import com.example.storage_service.entity.Storage;
import com.example.storage_service.entity.StorageStatus;
import org.hibernate.SessionFactory;
import org.hibernate.query.SelectionQuery;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class StorageDao extends BaseDao<Storage> {
    private static final int SINGLE_RESULT_LIMIT = 1;
    private static final String STORAGE_LOCK_KEY_PREFIX = "storage:";

    public StorageDao(SessionFactory sessionFactory) {
        super(sessionFactory, Storage.class);
    }

    public List<Storage> findAllByUserId(long userId) {
        return currentSession()
                .createSelectionQuery(
                        "from Storage s where s.user.id = :userId order by s.storageName asc, s.version desc",
                        Storage.class
                )
                .setParameter("userId", userId)
                .list();
    }

    public List<Storage> findAllActualByUserId(long userId) {
        return currentSession()
                .createSelectionQuery(
                        "from Storage s where s.user.id = :userId and s.status = :status order by s.storageName asc",
                        Storage.class
                )
                .setParameter("userId", userId)
                .setParameter("status", StorageStatus.ACTUAL)
                .list();
    }

    public List<Storage> findVersions(StorageKey key) {
        return createKeyedQuery(
                "from Storage s where s.user.id = :userId and s.storageName = :storageName order by s.version desc",
                key
        ).list();
    }

    public Optional<Storage> findActualVersion(StorageKey key) {
        return createKeyedQuery(
                "from Storage s where s.user.id = :userId and s.storageName = :storageName and s.status = :status",
                key
        )
                .setParameter("status", StorageStatus.ACTUAL)
                .uniqueResultOptional();
    }

    public Optional<Storage> findLatestVersion(StorageKey key) {
        return createKeyedQuery(
                "from Storage s where s.user.id = :userId and s.storageName = :storageName order by s.version desc",
                key
        )
                .setMaxResults(SINGLE_RESULT_LIMIT)
                .uniqueResultOptional();
    }

    public Optional<Storage> findVersion(StorageKey key, int version) {
        return createKeyedQuery(
                "from Storage s where s.user.id = :userId and s.storageName = :storageName and s.version = :version",
                key
        )
                .setParameter("version", version)
                .uniqueResultOptional();
    }

    public void lockByKey(StorageKey key) {
        String lockKey = STORAGE_LOCK_KEY_PREFIX + key.userId() + ":" + key.storageName();
        currentSession()
                .createNativeQuery(
                        "select pg_advisory_xact_lock(hashtextextended(:lockKey, 0))",
                        Object.class)
                .setParameter("lockKey", lockKey)
                .uniqueResult();
    }

    private SelectionQuery<Storage> createKeyedQuery(String query, StorageKey key) {
        return currentSession()
                .createSelectionQuery(query, Storage.class)
                .setParameter("userId", key.userId())
                .setParameter("storageName", key.storageName());
    }
}
