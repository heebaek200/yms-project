package com.yms.chat.repository;

import java.util.Optional;

import com.yms.chat.entity.ChatRoomRead;
import org.springframework.data.jpa.repository.JpaRepository;

/** 참여자별 마지막 채팅 읽음 위치의 기본 저장과 조회를 제공합니다. */
public interface ChatRoomReadRepository extends JpaRepository<ChatRoomRead, Long> {

    /** 읽음 갱신 전에 해당 참여자의 기존 읽음 위치를 찾습니다. */
    Optional<ChatRoomRead> findByProjectMemberId(long projectMemberId);
}
