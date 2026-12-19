import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());
const api = await vite.ssrLoadModule('/src/api/rest/youtube.ts');
const { localPublicationTime, publicationChanges, publicationChannelId } =
    await vite.ssrLoadModule('/src/components/projects/publicationForm.ts');
const { apiClient } = await vite.ssrLoadModule('/src/api/client.ts');
const { PublicationTimeline } = await vite.ssrLoadModule('/src/pages/PublicationTimeline.tsx');
const video = { youtubeVideo: 'abcdefghijk', channelId: 2, publishedAt: null };
const content = { title: '테스트', videoType: 'LONG', initialPublication: video };

function capture() {
    const calls = [];
    apiClient.defaults.adapter = async config => {
        calls.push([config.method, config.url, config.data && JSON.parse(config.data), config.params]);
        return { config, status: 200, data: { success: true, data: {} } };
    };
    return calls;
}

test('최초 등록은 영상 포함 여부와 무관하게 한 요청이며 동기화는 수동으로만 호출한다', async () => {
    const calls = capture();
    await api.createProjectVideoContent(7, content);
    await api.createProjectVideoContent(7, { ...content, initialPublication: null });
    await api.syncYouTubePublication(8);
    assert.deepEqual(calls, [
        ['post', '/projects/7/video-contents', content, undefined],
        ['post', '/projects/7/video-contents', { ...content, initialPublication: null }, undefined],
        ['post', '/youtube-publications/8/sync', undefined, undefined]
    ]);
});

test('기본 채널이 비활성이면 유일한 활성 채널을 최초 등록과 추가 게시에 동일하게 보낸다', async () => {
    const calls = capture();
    const channels = [{ channelId: 6 }];
    const channelId = publicationChannelId('2', channels);
    assert.equal(channelId, 6);
    await api.createProjectVideoContent(7, { ...content, initialPublication: { ...video, channelId } });
    await api.createYouTubePublication(8, { ...video, channelId,
        supersedesPublicationId: null, supersedesPublicationVersion: null });
    assert.equal(calls[0][2].initialPublication.channelId, 6);
    assert.equal(calls[1][2].channelId, 6);
    channels.push({ channelId: 9 });
    assert.equal(publicationChannelId('2', channels), null);
    assert.equal(publicationChannelId('9', channels), 9);
    assert.equal(publicationChannelId('2', []), null);
});

const existing = { channelId: 2, version: 4, publishedAt: '2026-12-18T05:30:45Z' };
const noReplacement = { replaceCurrentPublicationId: null, replaceCurrentPublicationVersion: null };

test('채널만 이동하면 분으로 표시한 기존 시각을 PATCH에서 생략해 초를 보존한다', async () => {
    const calls = capture();
    const time = localPublicationTime(existing.publishedAt);
    await api.updateYouTubePublication(8, { ...publicationChanges(existing, 6, time), ...noReplacement });
    assert.deepEqual(calls[0], ['patch', '/youtube-publications/8',
        { expectedVersion: 4, channelId: 6, ...noReplacement }, undefined]);
});

test('활성 채널이 없어도 기존 게시물은 채널을 재지정하지 않고 게시 시각 수정·삭제가 가능하다', async () => {
    const calls = capture();
    const channelId = publicationChannelId('2', [], existing);
    assert.equal(channelId, 2);
    assert.equal(publicationChannelId('6', [], existing), null);
    const time = '2026-12-19T11:15';
    for (const value of [time, '']) {
        await api.updateYouTubePublication(8, { ...publicationChanges(existing, channelId, value), ...noReplacement });
    }
    assert.deepEqual(calls.map(call => call[2]), [
        { expectedVersion: 4, publishedAt: new Date(time).toISOString(), ...noReplacement },
        { expectedVersion: 4, publishedAt: null, ...noReplacement }
    ]);
    assert.deepEqual(publicationChanges({ ...existing, publishedAt: null }, 2, ''), { expectedVersion: 4 });
});

test('대체 등록·종료·복원은 기존 게시물 버전과 대상 버전을 구분한다', async () => {
    const calls = capture();
    const replacement = { ...video, supersedesPublicationId: 3, supersedesPublicationVersion: 7 };
    await api.createYouTubePublication(5, replacement);
    await api.changeLifecycle(4, 1, 'INCORRECT');
    await api.changeLifecycle(3, 8, null, { publicationId: 4, version: 2 });
    assert.deepEqual(calls, [
        ['post', '/video-contents/5/youtube-publications', replacement, undefined],
        ['patch', '/youtube-publications/4/lifecycle', { expectedVersion: 1, lifecycleStatus: 'REMOVED',
            removalReason: 'INCORRECT', replaceCurrentPublicationId: null, replaceCurrentPublicationVersion: null }, undefined],
        ['patch', '/youtube-publications/3/lifecycle', { expectedVersion: 8, lifecycleStatus: 'CURRENT',
            removalReason: null, replaceCurrentPublicationId: 4, replaceCurrentPublicationVersion: 2 }, undefined]
    ]);
});

test('연결 후보 검색은 기준 프로젝트를 전달하고 해제·삭제도 버전을 보낸다', async () => {
    const calls = capture();
    await api.getVideoContentProjectCandidates(7, 3, '제목', 2);
    await api.changeConnection(3, { projectId: 9, connected: true }, 2);
    await api.deleteProjectVideoContent(3, 3);
    assert.deepEqual(calls, [
        ['get', '/video-contents/3/project-candidates', undefined, { sourceProjectId: 7, keyword: '제목', page: 2, size: 10 }],
        ['delete', '/video-contents/3/projects/9', { expectedVersion: 2 }, undefined],
        ['delete', '/video-contents/3', { expectedVersion: 3 }, undefined]
    ]);
});

test('공개 영상 조회 실패는 제작팀 권한 재조회 없이 등록 폼에 전달된다', async () => {
    apiClient.defaults.adapter = async config => {
        throw { isAxiosError: true, config, response: { status: 404, data: { success: false,
            errorCode: 'YOUTUBE_VIDEO_NOT_FOUND', message: '공개 영상 없음', errors: null } } };
    };
    const result = await api.createProjectVideoContent(7, content);
    assert.equal(result.errorCode, 'YOUTUBE_VIDEO_NOT_FOUND');
    assert.equal(result.message, '공개 영상 없음');
});

test('중복 영상 위치는 권한별 서버 응답을 보존하고 할당량 오류는 재저장 안내로 덮지 않는다', async () => {
    for (const data of [{ canAccess: false }, { canAccess: true, projectId: 7, videoContentId: 3 }]) {
        apiClient.defaults.adapter = async config => {
            throw { isAxiosError: true, config, response: { status: 409, data: { success: false,
                errorCode: 'DUPLICATE_YOUTUBE_VIDEO', message: '중복', errors: null, data } } };
        };
        const result = await api.createProjectVideoContent(7, content);
        assert.deepEqual(result.data, data);
    }
    apiClient.defaults.adapter = async config => {
        throw { isAxiosError: true, config, response: { status: 503, data: { success: false,
            errorCode: 'YOUTUBE_QUOTA_EXCEEDED', message: '할당량 초과', errors: null } } };
    };
    assert.equal((await api.syncYouTubePublication(5)).message, '할당량 초과');
});

function timeline(performance, lifecycleStatus = 'CURRENT', canEdit = true) {
    return renderToStaticMarkup(createElement(PublicationTimeline, { canEdit, publications: [{
        publicationId: 3, youtubeVideoId: video.youtubeVideo, channelName: '채널', lifecycleStatus, performance
    }] }));
}

test('동기화 오류에도 유효한 성공값과 실제 0을 보존하고 누락·만료는 미집계로 표시한다', () => {
    const html = timeline({ viewCount: 42, likeCount: 0, commentCount: null,
        syncStatus: 'ERROR', lastSuccessAt: '2026-12-18T01:00:00Z', lastErrorMessage: '할당량 초과' });
    assert.match(html, /확인 필요 · 할당량 초과/);
    assert.match(html, /조회수 <strong>42/);
    assert.match(html, /좋아요 <strong>0/);
    assert.match(html, /댓글 <strong>미집계/);
    assert.doesNotMatch(html, /예상 수익|단가/);
    assert.equal(timeline({ viewCount: null, likeCount: null, commentCount: null }).match(/미집계/g).length, 3);
});

test('편집 가능한 현재 게시물에만 동기화 버튼이 보인다', () => {
    assert.match(timeline(null), /성과 동기화/);
    assert.doesNotMatch(timeline(null, 'CURRENT', false), /성과 동기화|게시 종료|동영상 정보 수정/);
    for (const status of ['SUPERSEDED', 'REMOVED']) {
        assert.doesNotMatch(timeline(null, status), /성과 동기화/);
        assert.match(timeline(null, status), /복원/);
    }
});
