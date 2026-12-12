package com.yms.chat.service;

import java.time.Instant;

import com.yms.chat.entity.ChatRoomRead;
import com.yms.chat.repository.ChatRoomReadRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 프로젝트에 처음 참여한 사람의 초기 채팅 읽음 위치를 기록합니다. */
@Service
public class ChatReadInitialization {
    private final EntityManager entities;
    private final ChatRoomReadRepository reads;

    /** 마지막 채팅 조회와 초기 읽음 행의 저장에 필요한 저장소를 받습니다. */
    public ChatReadInitialization(EntityManager entities, ChatRoomReadRepository reads) {
        this.entities = entities;
        this.reads = reads;
    }

    /** 프로젝트 행을 잠근 신규 참여 트랜잭션에서 기존 메시지의 마지막 위치를 초기화합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void initialize(long projectId, long projectMemberId, Instant now) {
        Long latest = entities.createQuery("""
                SELECT MAX(m.chatMessageId) FROM ChatMessage m WHERE m.projectId = :projectId
                """, Long.class).setParameter("projectId", projectId).getSingleResult();
        reads.save(new ChatRoomRead(projectMemberId, latest, now));
    }
}
