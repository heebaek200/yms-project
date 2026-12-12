package com.yms.channel.dto;

import tools.jackson.databind.JsonNode;

/** 채널 등록과 부분 수정에 입력된 필드를 보존한다. */
public record ChannelRequest(JsonNode name, JsonNode youtubeChannelId, JsonNode youtubeChannelUrl, JsonNode description,
                             JsonNode active) {
    /** 수정할 수 있는 필드가 하나라도 요청됐는지 확인한다. */
    public boolean hasChanges() {
        return name != null || youtubeChannelId != null || youtubeChannelUrl != null || description != null
                || active != null;
    }
}
