import { PUBLICATION_STATUS_LABEL, type VideoContentResponse, type YouTubePublicationResponse } from '../types/project';


/** 한 Channel의 게시물을 최신순 타임라인으로 표시하고 게시물별 동작을 제공합니다. */
export function PublicationTimeline({ content, publications, canEdit, onAction, onEdit, onShowHistory }: {
    content: VideoContentResponse;
    publications: YouTubePublicationResponse[];
    canEdit: boolean;
    onAction: (content: VideoContentResponse, publication: YouTubePublicationResponse, action: 'sync' | 'unavailable' | 'incorrect' | 'restore') => void;
    onEdit: (content: VideoContentResponse, publication: YouTubePublicationResponse) => void;
    onShowHistory: (publication: YouTubePublicationResponse) => void;
}) {
    return (
        <section className="project-publication-channel">
            <h4>📺 {publications[0].channelName}</h4>
            <ol>
                {[...publications].sort((left, right) => right.createdAt.localeCompare(left.createdAt)).map(publication => {
                    const performance = publication.performance;
                    const needsAttention = performance?.syncStatus === 'ERROR';
                    return (
                        <li key={publication.publicationId} className={`project-publication project-publication--${publication.lifecycleStatus.toLowerCase()}`}>
                            <div className="project-publication__header">
                                <div><span className="project-publication__status">{PUBLICATION_STATUS_LABEL[publication.lifecycleStatus]}</span>{publication.removalReason && <small>{publication.removalReason === 'INCORRECT' ? '잘못 연결됨' : '운영 종료'}</small>}</div>
                                <a href={publication.youtubeVideoUrl} target="_blank" rel="noreferrer">{publication.youtubeVideoId} ↗</a>
                            </div>
                            <p>실제 게시 일시 · {publication.publishedAt ? new Date(publication.publishedAt).toLocaleString('ko-KR') : '게시 일시 미상'}</p>
                            <div className="project-publication__metrics">
                                <span>조회수 <strong>{performance?.viewCount?.toLocaleString() ?? '미집계'}</strong></span>
                                <span>좋아요 <strong>{performance?.likeCount?.toLocaleString() ?? '미집계'}</strong></span>
                                <span>댓글 <strong>{performance?.commentCount?.toLocaleString() ?? '미집계'}</strong></span>
                            </div>
                            <p>마지막 성공 · {performance?.lastSuccessAt ? new Date(performance.lastSuccessAt).toLocaleString('ko-KR') : '없음'}</p>
                            {needsAttention && <p role="status">확인 필요 · {performance?.lastErrorMessage ?? '동기화 실패'}
                                {performance?.lastAttemptedAt && ' · 마지막 시도 ' + new Date(performance.lastAttemptedAt).toLocaleString('ko-KR')}</p>}
                            {publication.supersededByPublicationId && <p>대체 게시물 #{publication.supersededByPublicationId}</p>}
                            <div className="project-publication__actions">
                                {canEdit && <button className="project-button" onClick={() => onEdit(content, publication)}>동영상 정보 수정</button>}
                                <button className="project-button" onClick={() => onShowHistory(publication)}>상태 이력</button>
                                {canEdit && (publication.lifecycleStatus === 'CURRENT' ? <><button className="project-button" onClick={() => onAction(content, publication, 'sync')}>성과 동기화</button><button className="project-button" onClick={() => onAction(content, publication, 'unavailable')}>게시 종료</button><button className="project-button project-button--danger" onClick={() => onAction(content, publication, 'incorrect')}>잘못 연결</button></> : <button className="project-button" onClick={() => onAction(content, publication, 'restore')}>게시 중으로 복원</button>)}
                            </div>
                        </li>
                    );
                })}
            </ol>
        </section>
    );
}
