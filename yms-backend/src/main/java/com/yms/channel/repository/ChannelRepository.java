package com.yms.channel.repository;

import java.util.List;
import java.util.Optional;

import com.yms.channel.dto.ChannelResponse;
import com.yms.channel.entity.Channel;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 제작팀의 YouTube 채널의 기본 저장과 조회를 제공합니다. */
public interface ChannelRepository extends JpaRepository<Channel, Long> {
    /** 채널명에 검색어가 실제로 포함된 항목을 채널 ID 순으로 조회한다. */
    @Query("""
            SELECT NEW com.yms.channel.dto.ChannelResponse(channel.channelId, channel.name, channel.youtubeChannelId,
                   channel.youtubeChannelUrl, channel.description, channel.integrationStatus, channel.isActive)
            FROM Channel channel
            WHERE channel.workspaceId = :workspaceId
              AND (:activeOnly = FALSE OR channel.isActive = TRUE)
              AND (:keyword IS NULL OR LOCATE(LOWER(:keyword), LOWER(channel.name)) > 0)
            ORDER BY channel.channelId
            """)
    List<ChannelResponse> list(@Param("workspaceId") long workspaceId, @Param("activeOnly") boolean activeOnly,
            @Param("keyword") String keyword);

    /** 제작팀 경계 안에서 채널의 변경 또는 삭제를 독점한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT channel FROM Channel channel
            WHERE channel.workspaceId = :workspaceId AND channel.channelId = :channelId
            """)
    Optional<Channel> findForWrite(@Param("workspaceId") long workspaceId, @Param("channelId") long channelId);

    /** DB의 대소문자 구분 규칙으로 등록된 YouTube ID를 찾는다. */
    Optional<Channel> findByWorkspaceIdAndYoutubeChannelId(long workspaceId, String youtubeChannelId);

    /** 보관·삭제 이력을 포함한 채널의 업무 참조 여부를 확인한다. */
    @Query("""
            SELECT CASE WHEN COUNT(channel) > 0 THEN TRUE ELSE FALSE END
            FROM Channel channel
            WHERE channel.channelId = :channelId
              AND (EXISTS (SELECT 1 FROM VideoProject project WHERE project.channelId = channel.channelId)
                OR EXISTS (SELECT 1 FROM YoutubePublication publication WHERE publication.channelId = channel.channelId)
                OR EXISTS (SELECT 1 FROM Expense expense WHERE expense.channelId = channel.channelId)
                OR EXISTS (SELECT 1 FROM Revenue revenue WHERE revenue.channelId = channel.channelId))
            """)
    boolean hasReferences(@Param("channelId") long channelId);
}
