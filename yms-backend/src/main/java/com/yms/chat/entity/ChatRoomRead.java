package com.yms.chat.entity;

import com.yms.project.entity.ProjectMember;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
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

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_member_id", insertable = false, updatable = false)
    private ProjectMember projectMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "last_read_message_id", insertable = false, updatable = false)
    private ChatMessage lastReadMessage;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ChatRoomRead() {
    }

    /** 최초 참여 시점에 이미 저장된 마지막 메시지를 초기 읽음 기준으로 기록합니다. */
    public ChatRoomRead(long projectMemberId, Long latestMessageId, Instant now) {
        this.projectMemberId = projectMemberId;
        this.lastReadMessageId = latestMessageId;
        this.lastReadAt = latestMessageId == null ? null : now;
    }

    /** 현재 방에서 확인한 최신 위치로만 전진하고 변경 여부를 반환합니다. */
    public boolean advance(long messageId, Instant now) {
        if (lastReadMessageId != null && messageId <= lastReadMessageId) {
            return false;
        }
        lastReadMessageId = messageId;
        lastReadAt = now;
        return true;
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

    /**
     * Project 참여자 참조를 반환합니다.
     *
     * @return Project 참여자
     */
    public ProjectMember getProjectMember() {
        return projectMember;
    }

    /**
     * 마지막으로 확인한 메시지 참조를 반환합니다.
     *
     * @return 마지막으로 확인한 메시지 또는 연결되지 않은 경우 null
     */
    public ChatMessage getLastReadMessage() {
        return lastReadMessage;
    }
}
