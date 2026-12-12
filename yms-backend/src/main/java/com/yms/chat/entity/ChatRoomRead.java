package com.yms.chat.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 참여자별 마지막 채팅 읽음 위치입니다. */
@Entity
@Table(name = "chat_room_reads")
public class ChatRoomRead {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "chat_room_read_id", nullable = false)
    private Long chatRoomReadId;

    @Column(name = "project_member_id", nullable = false)
    private Long projectMemberId;

    @Column(name = "last_read_message_id")
    private Long lastReadMessageId;

    @Column(name = "last_read_at", columnDefinition = "DATETIME")
    private Instant lastReadAt;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ChatRoomRead() {
    }

    /**
     * 읽음 상태 ID 값을 반환합니다.
     *
     * @return 읽음 상태 ID
     */
    public Long getChatRoomReadId() {
        return chatRoomReadId;
    }

    /**
     * Project 참여자 값을 반환합니다.
     *
     * @return Project 참여자
     */
    public Long getProjectMemberId() {
        return projectMemberId;
    }

    /**
     * 마지막으로 확인한 메시지 값을 반환합니다.
     *
     * @return 마지막으로 확인한 메시지
     */
    public Long getLastReadMessageId() {
        return lastReadMessageId;
    }

    /**
     * 마지막 확인 시각 값을 반환합니다.
     *
     * @return 마지막 확인 시각
     */
    public Instant getLastReadAt() {
        return lastReadAt;
    }
}
