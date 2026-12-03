package com.example.storage_service.dao;

import com.example.storage_service.entity.User;
import org.hibernate.SessionFactory;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class UserDao extends BaseDao<User> {
    public UserDao(SessionFactory sessionFactory) {
        super(sessionFactory, User.class);
    }

    public Optional<User> findByUsername(String username) {
        return currentSession()
                .createSelectionQuery("from User where username = :username", User.class)
                .setParameter("username", username)
                .uniqueResultOptional();
    }
}
