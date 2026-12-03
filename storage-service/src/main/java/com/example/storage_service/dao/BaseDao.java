package com.example.storage_service.dao;

import org.hibernate.Session;
import org.hibernate.SessionFactory;

import java.util.List;
import java.util.Optional;

public abstract class BaseDao<T> {
    protected final SessionFactory sessionFactory;
    private final Class<T> entityClass;

    protected BaseDao(SessionFactory sessionFactory, Class<T> entityClass) {
        this.sessionFactory = sessionFactory;
        this.entityClass = entityClass;
    }

    public T save(T entity) {
        currentSession().persist(entity);
        return entity;
    }

    public Optional<T> findById(long id) {
        return Optional.ofNullable(currentSession().find(entityClass, id));
    }

    public List<T> findAll() {
        return currentSession()
                .createSelectionQuery("from " + entityClass.getSimpleName(), entityClass)
                .list();
    }

    public T update(T entity) {
        return currentSession().merge(entity);
    }

    public boolean deleteById(long id) {
        T entity = currentSession().find(entityClass, id);
        if (entity == null) {
            return false;
        }
        currentSession().remove(entity);
        return true;
    }

    protected Session currentSession() {
        return sessionFactory.getCurrentSession();
    }
}
