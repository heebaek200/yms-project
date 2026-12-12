package com.yms.chat.entity;

import com.yms.project.entity.ProjectMember;
import com.yms.project.entity.VideoProject;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/** 프로젝트 채팅 메시지입니다. */
@Entity
@Table(name = "chat_messages")
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "chat_message_id", nullable = false)
    private Long chatMessageId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "sender_project_member_id", nullable = false)
    private Long senderProjectMemberId;

    @Column(name = "client_message_id", nullable = false, length = 36)
    private String clientMessageId;

    @Column(name = "message", nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(name = "sent_at", nullable = false, columnDefinition = "DATETIME")
    private Instant sentAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", insertable = false, updatable = false)
    private VideoProject project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sender_project_member_id", insertable = false, updatable = false)
    private ProjectMember senderProjectMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ChatMessage() {
    }

    /** 검증된 방, 발신 참여자, 전송 식별자와 본문을 최초 전송 시각에 고정합니다. */
    public ChatMessage(long projectId, long senderProjectMemberId, String clientMessageId, String message,
            Instant sentAt) {
        this.projectId = projectId;
        this.senderProjectMemberId = senderProjectMemberId;
        this.clientMessageId = clientMessageId;
        this.message = message;
        this.sentAt = sentAt;
    }

    /**
     * 메시지 ID 값을 반환합니다.
     *
     * @return 메시지 ID
     */
    public Long getChatMessageId() {
        return chatMessageId;
    }

    /**
     * 채팅방 역할을 하는 Project 값을 반환합니다.
     *
     * @return 채팅방 역할을 하는 Project
     */
    public Long getProjectId() {
        return projectId;
    }

    /**
     * 발신 Project Member 값을 반환합니다.
     *
     * @return 발신 Project Member
     */
    public Long getSenderProjectMemberId() {
        return senderProjectMemberId;
    }

    /**
     * 최초 전송 및 재시도에 사용하는 클라이언트 UUID 값을 반환합니다.
     *
     * @return 최초 전송 및 재시도에 사용하는 클라이언트 UUID
     */
    public String getClientMessageId() {
        return clientMessageId;
    }

    /**
     * 메시지 본문 값을 반환합니다.
     *
     * @return 메시지 본문
     */
    public String getMessage() {
        return message;
    }

    /**
     * 전송 시각 값을 반환합니다.
     *
     * @return 전송 시각
     */
    public Instant getSentAt() {
        return sentAt;
    }

    /**
     * 채팅방 역할을 하는 Project 참조를 반환합니다.
     *
     * @return 채팅방 역할을 하는 Project
     */
    public VideoProject getProject() {
        return project;
    }

    /**
     * 발신 Project Member 참조를 반환합니다.
     *
     * @return 발신 Project Member
     */
    public ProjectMember getSenderProjectMember() {
        return senderProjectMember;
    }
}
