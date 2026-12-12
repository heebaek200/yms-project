package com.yms.channel.dto;

/** 제작팀 채널의 저장된 참고 정보와 연동 및 활성 상태를 반환한다. */
public record ChannelResponse(long channelId, String name, String youtubeChannelId, String youtubeChannelUrl,
                              String description, String integrationStatus, boolean active) {
}
