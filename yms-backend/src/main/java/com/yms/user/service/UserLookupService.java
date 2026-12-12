package com.yms.user.service;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Exposes an account-existence check without sharing user entities across domains. */
@Service
public class UserLookupService {

    private final EntityManager users;

    /** Receives the persistence context used for the cross-domain existence check. */
    public UserLookupService(EntityManager users) {
        this.users = users;
    }

    /** Returns whether the normalized login email already has an account. */
    @Transactional(readOnly = true)
    public boolean existsByEmail(String normalizedEmail) {
        return !users.createQuery("SELECT 1 FROM User account WHERE account.email = :email", Integer.class)
                .setParameter("email", normalizedEmail)
                .setMaxResults(1)
                .getResultList().isEmpty();
    }
}
