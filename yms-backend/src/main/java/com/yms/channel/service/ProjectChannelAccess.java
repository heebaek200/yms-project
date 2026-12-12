package com.yms.channel.service;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.channel.entity.Channel;
import com.yms.channel.repository.ChannelRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 프로젝트에 연결되는 담당 채널의 제작팀 일치와 쓰기 잠금을 처리합니다. */
@Service
public class ProjectChannelAccess {
    private final ChannelRepository channels;

    /** 범위 검증과 쓰기 잠금에 사용할 채널 저장소를 받습니다. */
    public ProjectChannelAccess(ChannelRepository channels) {
        this.channels = channels;
    }

    /** 같은 제작팀의 채널을 잠그고 현재 활성 상태를 반환합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActive(long workspaceId, long channelId) {
        return channels.findForWrite(workspaceId, channelId).map(Channel::isActive)
                .orElseThrow(() -> new ApiException(ApiErrorCode.CHANNEL_NOT_IN_WORKSPACE));
    }

    /** 담당 채널의 현재 표시 이름을 조회합니다. */
    @Transactional(readOnly = true)
    public String name(long channelId) {
        return channels.findById(channelId).map(Channel::getName)
                .orElseThrow(() -> new ApiException(ApiErrorCode.CHANNEL_NOT_FOUND));
    }
}
