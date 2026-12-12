package com.yms.chat.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.yms._core.response.PageResponse;
import com.yms.chat.dto.ChatMessageView;
import com.yms.chat.dto.ChatRoomView;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;

/** 참여 조건을 적용한 요약과 방 안의 연속 메시지를 조회합니다. */
@Repository
public class ChatQueries {
    private static final String ROOMS = """
            FROM ProjectMember pm
            JOIN VideoProject p ON p.projectId = pm.projectId
            JOIN WorkspaceMember m ON m.workspaceMemberId = pm.workspaceMemberId AND m.workspaceId = p.workspaceId
            JOIN Workspace w ON w.workspaceId = m.workspaceId
            LEFT JOIN ChatRoomRead reading ON reading.projectMemberId = pm.projectMemberId
            LEFT JOIN ChatMessage latest ON latest.chatMessageId = (
                SELECT MAX(recent.chatMessageId) FROM ChatMessage recent WHERE recent.projectId = p.projectId
            )
            LEFT JOIN ProjectMember sender ON sender.projectMemberId = latest.senderProjectMemberId
            LEFT JOIN WorkspaceMember senderMember ON senderMember.workspaceMemberId = sender.workspaceMemberId
            LEFT JOIN User senderUser ON senderUser.userId = senderMember.userId
            WHERE w.workspaceId = :workspaceId AND w.isDeleted = false
              AND m.status = 'ACTIVE' AND pm.isActive = true AND p.deletedAt IS NULL
              AND pm.permissionLevel IN ('EDIT', 'VIEW')
            """;
    private static final String ROOM_FIELDS = """
            SELECT pm.projectMemberId, m.userId, p.projectId, p.title, p.archivedAt
                 , latest.message, senderUser.name, latest.chatMessageId, latest.sentAt, reading.lastReadMessageId
            """;
    private static final String USER_ROOMS = """
            AND m.userId = :userId
            AND (:keyword IS NULL OR LOWER(p.title) LIKE :keyword ESCAPE '!' OR LOWER(latest.message) LIKE :keyword ESCAPE '!')
            """;
    private final EntityManager entities;

    /** 조회가 호출자의 일관된 집계 트랜잭션을 사용하도록 합니다. */
    public ChatQueries(EntityManager entities) {
        this.entities = entities;
    }

    /** 접근 범위와 제목·최근 메시지 검색을 적용한 방 수를 반환합니다. */
    public long countRooms(long userId, long workspaceId, String keyword) {
        return entities.createQuery("SELECT COUNT(pm.projectMemberId) " + ROOMS + USER_ROOMS, Long.class)
                .setParameter("userId", userId).setParameter("workspaceId", workspaceId)
                .setParameter("keyword", keyword).getSingleResult();
    }

    /** 최근 활동 순으로 정렬한 참여 방과 현재 사용자의 미읽음 수를 반환합니다. */
    public List<RoomSnapshot> rooms(long userId, long workspaceId, String keyword, PageResponse.Window window) {
        return withUnread(entities.createQuery(ROOM_FIELDS + ROOMS + USER_ROOMS + """
                ORDER BY latest.sentAt DESC NULLS LAST, p.projectId
                """, Object[].class).setParameter("userId", userId).setParameter("workspaceId", workspaceId)
                .setParameter("keyword", keyword).setFirstResult(Math.toIntExact(window.offset()))
                .setMaxResults(window.pageSize()).getResultList());
    }

    /** 특정 방에서 현재도 참여 중인 사용자들의 요약을 반환하며 한 사용자로 한정할 수 있습니다. */
    public List<RoomSnapshot> room(long workspaceId, long projectId, Long userId) {
        String userFilter = userId == null ? "" : " AND m.userId = :userId";
        TypedQuery<Object[]> query = entities.createQuery(ROOM_FIELDS + ROOMS
                + " AND p.projectId = :projectId" + userFilter, Object[].class)
                .setParameter("workspaceId", workspaceId).setParameter("projectId", projectId);
        if (userId != null) {
            query.setParameter("userId", userId);
        }
        return withUnread(query.getResultList());
    }

    /** 커서보다 오래된 방 메시지를 최신순으로 읽습니다. */
    public List<MessageRow> messages(long projectId, Long beforeMessageId, int limit) {
        return entities.createQuery("""
                SELECT msg.chatMessageId, msg.projectId, msg.clientMessageId, msg.senderProjectMemberId
                     , m.userId, u.name, msg.message, msg.sentAt
                FROM ChatMessage msg
                JOIN ProjectMember pm ON pm.projectMemberId = msg.senderProjectMemberId
                JOIN WorkspaceMember m ON m.workspaceMemberId = pm.workspaceMemberId
                JOIN User u ON u.userId = m.userId
                WHERE msg.projectId = :projectId AND (:beforeId IS NULL OR msg.chatMessageId < :beforeId)
                ORDER BY msg.chatMessageId DESC
                """, Object[].class).setParameter("projectId", projectId).setParameter("beforeId", beforeMessageId)
                .setMaxResults(limit).getResultList().stream().map(MessageRow::from).toList();
    }

    /** 커서가 있으면 그보다 이전, 없으면 방의 현재 마지막 메시지 ID를 찾습니다. */
    public Long previousMessageId(long projectId, Long beforeMessageId) {
        return entities.createQuery("""
                SELECT MAX(msg.chatMessageId) FROM ChatMessage msg
                WHERE msg.projectId = :projectId AND (:beforeId IS NULL OR msg.chatMessageId < :beforeId)
                """, Long.class).setParameter("projectId", projectId).setParameter("beforeId", beforeMessageId)
                .getSingleResult();
    }

    /** 채팅 응답에서 보여줄 발신자의 현재 이름을 반환합니다. */
    public Optional<String> senderName(long userId) {
        return entities.createQuery("SELECT u.name FROM User u WHERE u.userId = :userId", String.class)
                .setParameter("userId", userId).getResultList().stream().findFirst();
    }

    private List<RoomSnapshot> withUnread(List<Object[]> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> memberIds = rows.stream().map(r -> (Long) r[0]).toList();
        Map<Long, Long> unread = unreadByMember(memberIds);
        return rows.stream().map(r -> new RoomSnapshot((Long) r[1], new ChatRoomView((Long) r[2], (String) r[3],
                r[4] != null, (String) r[5], (String) r[6], (Long) r[7], (Instant) r[8], (Long) r[9],
                unread.getOrDefault((Long) r[0], 0L)))).toList();
    }

    private Map<Long, Long> unreadByMember(Collection<Long> memberIds) {
        return entities.createQuery("""
                SELECT pm.projectMemberId, COUNT(msg.chatMessageId) FROM ProjectMember pm
                LEFT JOIN ChatRoomRead reading ON reading.projectMemberId = pm.projectMemberId
                JOIN ChatMessage msg ON msg.projectId = pm.projectId
                  AND msg.senderProjectMemberId <> pm.projectMemberId
                  AND (reading.lastReadMessageId IS NULL OR msg.chatMessageId > reading.lastReadMessageId)
                WHERE pm.projectMemberId IN :memberIds
                GROUP BY pm.projectMemberId
                """, Object[].class).setParameter("memberIds", memberIds).getResultList().stream()
                .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));
    }

    /** 채팅방 요약과 이 집계에 해당하는 이벤트 수신 사용자입니다. */
    public record RoomSnapshot(long userId, ChatRoomView room) {
    }

    /** 앞선 메시지 ID를 붙이기 전의 메시지 조회 행입니다. */
    public record MessageRow(long id, long projectId, String clientId, long senderMemberId, long senderUserId,
                             String senderName, String message, Instant sentAt) {
        private static MessageRow from(Object[] row) {
            return new MessageRow((Long) row[0], (Long) row[1], (String) row[2], (Long) row[3], (Long) row[4],
                    (String) row[5], (String) row[6], (Instant) row[7]);
        }

        /** 같은 방의 앞선 메시지를 가리키는 ID를 포함한 API 메시지를 만듭니다. */
        public ChatMessageView view(Long previousMessageId) {
            return new ChatMessageView(id, previousMessageId, projectId, clientId, senderMemberId, senderUserId,
                    senderName, message, sentAt);
        }
    }
}
