package com.example.storage_service.entity;

import jakarta.persistence.*;

@Entity
@Table(
        name = "storage",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_storage_user_name_version",
                columnNames = {"user_id", "storage_name", "version"}
        )
)
public class Storage {
    public static final int INITIAL_VERSION = 1;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;

    @Column(name = "storage_name", nullable = false)
    private String storageName;

    @Column(name = "settings", columnDefinition = "TEXT")
    private String settings;

    @Column(name = "version", nullable = false)
    private int version;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private StorageStatus status;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    public Storage() {
    }

    public static Storage createInitial(User user, String storageName, String settings) {
        Storage storage = new Storage();
        storage.user = user;
        storage.storageName = storageName;
        storage.settings = settings;
        storage.version = INITIAL_VERSION;
        storage.status = StorageStatus.ACTUAL;
        return storage;
    }

    public Storage createNextVersion(String newSettings) {
        Storage next = new Storage();
        next.user = user;
        next.storageName = storageName;
        next.settings = newSettings;
        next.version = version + 1;
        next.status = StorageStatus.ACTUAL;
        return next;
    }

    public void markDeprecated() {
        this.status = StorageStatus.DEPRECATED;
    }

    public void markActual() {
        this.status = StorageStatus.ACTUAL;
    }

    public boolean isActual() {
        return status == StorageStatus.ACTUAL;
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getStorageName() {
        return storageName;
    }

    public void setStorageName(String storageName) {
        this.storageName = storageName;
    }

    public String getSettings() {
        return settings;
    }

    public void setSettings(String settings) {
        this.settings = settings;
    }

    public int getVersion() {
        return version;
    }

    public void setVersion(int version) {
        this.version = version;
    }

    public StorageStatus getStatus() {
        return status;
    }

    public void setStatus(StorageStatus status) {
        this.status = status;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }
}
