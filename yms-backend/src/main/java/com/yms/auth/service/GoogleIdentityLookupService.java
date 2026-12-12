package com.yms.auth.service;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 다른 도메인에서 Google 연결의 존재 여부만 조회할 수 있게 합니다. */
@Service
public class GoogleIdentityLookupService {
    private final EntityManager entityManager;

    /** 계정 연결 조회에 사용할 영속성 컨텍스트를 받습니다. */
    public GoogleIdentityLookupService(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** 현재 YMS 계정에 Google 연결이 등록됐는지 확인합니다. */
    @Transactional(readOnly = true)
    public boolean isLinked(long userId) {
        return !entityManager.createQuery("SELECT 1 FROM GoogleIdentity identity WHERE identity.userId = :userId",
                Integer.class).setParameter("userId", userId).setMaxResults(1).getResultList().isEmpty();
    }
}
