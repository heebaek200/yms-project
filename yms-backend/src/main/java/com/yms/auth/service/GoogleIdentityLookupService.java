package com.yms.auth.service;

import com.yms.auth.repository.GoogleIdentityRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 다른 도메인에서 Google 연결의 존재 여부만 조회할 수 있게 합니다. */
@Service
public class GoogleIdentityLookupService {
    private final GoogleIdentityRepository identities;

    /** 계정 연결 여부를 조회할 저장소를 받습니다. */
    public GoogleIdentityLookupService(GoogleIdentityRepository identities) {
        this.identities = identities;
    }

    /** 현재 YMS 계정에 Google 연결이 등록됐는지 확인합니다. */
    @Transactional(readOnly = true)
    public boolean isLinked(long userId) {
        return identities.existsByUserId(userId);
    }
}
