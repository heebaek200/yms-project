package com.yms.channel.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.regex.Pattern;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.error.PersistenceConstraints;
import com.yms._core.security.ResourceAccessGuard;
import com.yms._core.validation.ApiInput;
import com.yms.channel.dto.ChannelDeletionResponse;
import com.yms.channel.dto.ChannelRequest;
import com.yms.channel.dto.ChannelResponse;
import com.yms.channel.entity.Channel;
import com.yms.channel.repository.ChannelRepository;
import com.yms.workspace.service.WorkspaceMemberAccess;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 제작팀 채널의 목록과 수동 등록, 비활성화, 미사용 채널의 삭제를 처리한다. */
@Service
public class ChannelService {
    private static final Pattern YOUTUBE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final String YOUTUBE_ID_UNIQUE = "uq_channels_workspace_id_youtube_channel_id";

    private final ChannelRepository channels;
    private final WorkspaceMemberAccess members;
    private final ResourceAccessGuard access;
    private final Clock clock;

    /** 채널 저장소와 제작팀 권한 검사기를 연결한다. */
    public ChannelService(ChannelRepository channels, WorkspaceMemberAccess members, ResourceAccessGuard access,
            Clock clock) {
        this.channels = channels;
        this.members = members;
        this.access = access;
        this.clock = clock;
    }

    /** 활성 멤버에게만 검색 조건에 맞는 제작팀 채널을 보여 준다. */
    @Transactional(readOnly = true)
    public List<ChannelResponse> list(long userId, long workspaceId, String activeOnly, String keyword) {
        access.requireWorkspaceMembership(userId, workspaceId);
        String query = keyword == null ? "" : keyword.trim();
        return channels.list(workspaceId, ApiInput.activeOnly(activeOnly), query.isEmpty() ? null : query);
    }

    /** 활성 관리자 권한으로 이름과 선택 정보를 사용해 수동 채널을 등록한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChannelResponse create(long userId, long workspaceId, ChannelRequest input) {
        members.requireAdminForWrite(userId, workspaceId);
        String name = ApiInput.requiredText(input.name(), 150);
        String youtubeId = youtubeId(input.youtubeChannelId());
        String url = ApiInput.optionalText(input.youtubeChannelUrl(), 255);
        String description = ApiInput.optionalText(input.description(), 500);
        checkYoutubeId(workspaceId, null, youtubeId);

        Channel channel = Channel.register(workspaceId, name, youtubeId, url, description, userId, now());
        try {
            return response(channels.saveAndFlush(channel));
        } catch (DataIntegrityViolationException exception) {
            throw translateDuplicate(exception);
        }
    }

    /** 입력된 필드만 수정하고 검증된 연동 상태는 그대로 유지한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChannelResponse update(long userId, long workspaceId, long channelId, ChannelRequest input) {
        members.requireAdminForWrite(userId, workspaceId);
        Channel channel = findForWrite(workspaceId, channelId);
        if (!input.hasChanges()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }

        String name = input.name() == null ? channel.getName() : ApiInput.requiredText(input.name(), 150);
        String youtubeId = input.youtubeChannelId() == null ? channel.getYoutubeChannelId()
                : youtubeId(input.youtubeChannelId());
        String url = input.youtubeChannelUrl() == null ? channel.getYoutubeChannelUrl()
                : ApiInput.optionalText(input.youtubeChannelUrl(), 255);
        String description = input.description() == null ? channel.getDescription()
                : ApiInput.optionalText(input.description(), 500);
        boolean active = input.active() == null ? channel.isActive() : ApiInput.requiredBoolean(input.active());
        checkYoutubeId(workspaceId, channelId, youtubeId);

        channel.changeDetails(name, youtubeId, url, description, active, userId, now());
        try {
            channels.flush();
        } catch (DataIntegrityViolationException exception) {
            throw translateDuplicate(exception);
        }
        return response(channel);
    }

    /** 업무 데이터에서 참조하지 않는 채널만 물리 삭제한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChannelDeletionResponse delete(long userId, long workspaceId, long channelId) {
        members.requireAdminForWrite(userId, workspaceId);
        Channel channel = findForWrite(workspaceId, channelId);
        if (channels.hasReferences(channelId)) {
            throw new ApiException(ApiErrorCode.CHANNEL_IN_USE);
        }

        channels.delete(channel);
        try {
            channels.flush();
        } catch (DataIntegrityViolationException exception) {
            if (PersistenceConstraints.matches(exception, "fk_projects_channel_id", "fk_youtube_publications_channel_id",
                    "fk_expenses_channel_id", "fk_revenues_channel_id")) {
                throw new ApiException(ApiErrorCode.CHANNEL_IN_USE);
            }
            throw exception;
        }
        return new ChannelDeletionResponse(channelId);
    }

    private Channel findForWrite(long workspaceId, long channelId) {
        return channels.findForWrite(workspaceId, channelId)
                .orElseThrow(() -> new ApiException(ApiErrorCode.CHANNEL_NOT_FOUND));
    }

    private void checkYoutubeId(long workspaceId, Long channelId, String youtubeId) {
        if (youtubeId != null && channels.findByWorkspaceIdAndYoutubeChannelId(workspaceId, youtubeId)
                .filter(known -> !known.getChannelId().equals(channelId)).isPresent()) {
            throw new ApiException(ApiErrorCode.DUPLICATE_YOUTUBE_CHANNEL_ID);
        }
    }

    private static String youtubeId(JsonNode input) {
        String value = ApiInput.optionalText(input, 64);
        if (value != null && !YOUTUBE_ID.matcher(value).matches()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return value;
    }

    private static RuntimeException translateDuplicate(DataIntegrityViolationException exception) {
        return PersistenceConstraints.matches(exception, YOUTUBE_ID_UNIQUE)
                ? new ApiException(ApiErrorCode.DUPLICATE_YOUTUBE_CHANNEL_ID) : exception;
    }

    private static ChannelResponse response(Channel channel) {
        return new ChannelResponse(channel.getChannelId(), channel.getName(), channel.getYoutubeChannelId(),
                channel.getYoutubeChannelUrl(), channel.getDescription(), channel.getIntegrationStatus(),
                channel.isActive());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
