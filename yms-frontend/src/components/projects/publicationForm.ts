import type { YouTubePublicationResponse } from '../../types/project';
import type { WorkspaceChannelListItem } from '../../types/workspaceSettings';

/** 신규 등록은 활성 채널만 선택하고, 수정은 비활성화된 기존 채널도 그대로 유지할 수 있다. */
export function publicationChannelId(value: string, channels: WorkspaceChannelListItem[],
    publication?: YouTubePublicationResponse | null): number | null {
    const selected = Number(value);
    if (publication?.channelId === selected || channels.some(channel => channel.channelId === selected)) {
        return selected;
    }
    return !publication && channels.length === 1 ? channels[0].channelId : null;
}

/** 게시 시각을 현지 datetime-local 입력의 분 단위로 표시한다. */
export function localPublicationTime(value: string | null): string {
    if (!value) return '';
    const date = new Date(value);
    return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
}

/** 표시값이 같으면 초 단위 원본을 보존하고, 사용자가 직접 비운 경우에만 null로 초기화한다. */
export function publicationChanges(publication: YouTubePublicationResponse, channelId: number, time: string) {
    return {
        expectedVersion: publication.version,
        ...(channelId === publication.channelId ? {} : { channelId }),
        ...(time === localPublicationTime(publication.publishedAt) ? {} : {
            publishedAt: time ? new Date(time).toISOString() : null
        })
    };
}
