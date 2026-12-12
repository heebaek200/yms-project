package com.yms.project.entity;

import com.yms.channel.entity.Channel;
import com.yms.projectgroup.entity.ProjectGroup;
import com.yms.workspace.entity.Workspace;
import com.yms.workspace.entity.WorkspaceMember;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;

/** 영상 제작과 협업을 관리하는 프로젝트입니다. */
@Entity
@Table(name = "video_projects")
public class VideoProject {
    private static final Set<String> ARCHIVABLE = Set.of("UPLOADED", "CANCELLED");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "channel_id", nullable = false)
    private Long channelId;

    @Column(name = "project_group_id")
    private Long projectGroupId;

    @Column(name = "owner_member_id", nullable = false)
    private Long ownerMemberId;

    @Column(name = "title", nullable = false, length = 150)
    private String title;

    @Column(name = "content", columnDefinition = "TEXT")
    private String content;

    @Column(name = "default_video_type", nullable = false, length = 20)
    private String defaultVideoType;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "planned_upload_date")
    private LocalDate plannedUploadDate;

    @Column(name = "created_by_member_id", nullable = false)
    private Long createdByMemberId;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, columnDefinition = "DATETIME")
    private Instant updatedAt;

    @Column(name = "archived_by_member_id")
    private Long archivedByMemberId;

    @Column(name = "archived_at", columnDefinition = "DATETIME")
    private Instant archivedAt;

    @Column(name = "deleted_by_member_id")
    private Long deletedByMemberId;

    @Column(name = "deleted_at", columnDefinition = "DATETIME")
    private Instant deletedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "channel_id", insertable = false, updatable = false)
    private Channel channel;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_group_id", insertable = false, updatable = false)
    private ProjectGroup projectGroup;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_member_id", insertable = false, updatable = false)
    private WorkspaceMember ownerMember;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember createdByMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "archived_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember archivedByMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember deletedByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected VideoProject() {
    }

    /** 생성자의 소유권과 최초 설정을 가진 프로젝트를 초기화합니다. */
    public VideoProject(long workspaceId, long ownerMemberId, Details details, Instant now) {
        this.workspaceId = workspaceId;
        this.ownerMemberId = ownerMemberId;
        this.createdByMemberId = ownerMemberId;
        this.createdAt = now;
        updateDetails(details, now);
    }

    /** 실제 변경된 프로젝트 정보만 저장하고 제작 재개 시 기존 보관 상태를 취소합니다. */
    public void updateDetails(Details change, Instant now) {
        if (Objects.equals(new Details(title, content, channelId, projectGroupId, defaultVideoType, status, dueDate,
                plannedUploadDate), change)) {
            return;
        }
        this.title = change.title();
        this.content = change.content();
        this.channelId = change.channelId();
        this.projectGroupId = change.projectGroupId();
        this.defaultVideoType = change.videoType();
        this.status = change.status();
        this.dueDate = change.dueDate();
        this.plannedUploadDate = change.plannedUploadDate();
        if (!ARCHIVABLE.contains(status)) {
            this.archivedAt = null;
            this.archivedByMemberId = null;
        }
        this.updatedAt = now;
    }

    /** 이미 적용된 보관 상태는 유지하고 실제 변경에만 감사 값을 기록합니다. */
    public void setArchived(boolean archive, long actorMemberId, Instant now) {
        if (archive != (archivedAt != null)) {
            this.archivedAt = archive ? now : null;
            this.archivedByMemberId = archive ? actorMemberId : null;
            this.updatedAt = now;
        }
    }

    /** 이력 관계를 남긴 상태로 프로젝트의 논리 삭제를 기록합니다. */
    public void markDeleted(long actorMemberId, Instant now) {
        this.deletedAt = now;
        this.deletedByMemberId = actorMemberId;
        this.updatedAt = now;
    }

    /** 검증된 새 그룹을 적용하거나 기존 연결을 해제합니다. */
    public void changeGroup(Long groupId, Instant now) {
        if (!Objects.equals(projectGroupId, groupId)) {
            this.projectGroupId = groupId;
            this.updatedAt = now;
        }
    }

    /** 검증된 활성 참여자에게 프로젝트 소유권을 넘깁니다. */
    public void transferOwner(long memberId, Instant now) {
        if (ownerMemberId != memberId) {
            this.ownerMemberId = memberId;
            this.updatedAt = now;
        }
    }

    /** 현재 프로젝트의 편집 가능한 기본 속성을 반환합니다. */
    public Details details() {
        return new Details(title, content, channelId, projectGroupId, defaultVideoType, status, dueDate, plannedUploadDate);
    }

    /** 프로젝트 저장에 사용하는 기본 정보와 일정 값입니다. */
    public record Details(String title, String content, Long channelId, Long projectGroupId, String videoType,
                          String status, LocalDate dueDate, LocalDate plannedUploadDate) {
    }

    /**
     * Project ID 값을 반환합니다.
     *
     * @return Project ID
     */
    public Long getProjectId() {
        return projectId;
    }

    /**
     * 소속 Workspace 값을 반환합니다.
     *
     * @return 소속 Workspace
     */
    public Long getWorkspaceId() {
        return workspaceId;
    }

    /**
     * 담당 Channel 값을 반환합니다.
     *
     * @return 담당 Channel
     */
    public Long getChannelId() {
        return channelId;
    }

    /**
     * 선택적 ProjectGroup 값을 반환합니다.
     *
     * @return 선택적 ProjectGroup
     */
    public Long getProjectGroupId() {
        return projectGroupId;
    }

    /**
     * Project 소유자 값을 반환합니다.
     *
     * @return Project 소유자
     */
    public Long getOwnerMemberId() {
        return ownerMemberId;
    }

    /**
     * 프로젝트 제목 값을 반환합니다.
     *
     * @return 프로젝트 제목
     */
    public String getTitle() {
        return title;
    }

    /**
     * 기획 내용 값을 반환합니다.
     *
     * @return 기획 내용
     */
    public String getContent() {
        return content;
    }

    /**
     * 새 VideoContent의 초기 LONG / SHORTS 값 값을 반환합니다.
     *
     * @return 새 VideoContent의 초기 LONG / SHORTS 값
     */
    public String getDefaultVideoType() {
        return defaultVideoType;
    }

    /**
     * PLANNING / EDITING / REVIEW / UPLOADED / CANCELLED 값을 반환합니다.
     *
     * @return PLANNING / EDITING / REVIEW / UPLOADED / CANCELLED
     */
    public String getStatus() {
        return status;
    }

    /**
     * 낙관적 잠금 버전 값을 반환합니다.
     *
     * @return 낙관적 잠금 버전
     */
    public Long getVersion() {
        return version;
    }

    /**
     * 제작 마감일 값을 반환합니다.
     *
     * @return 제작 마감일
     */
    public LocalDate getDueDate() {
        return dueDate;
    }

    /**
     * 업로드 예정일 값을 반환합니다.
     *
     * @return 업로드 예정일
     */
    public LocalDate getPlannedUploadDate() {
        return plannedUploadDate;
    }

    /**
     * Project 최초 생성자 값을 반환합니다.
     *
     * @return Project 최초 생성자
     */
    public Long getCreatedByMemberId() {
        return createdByMemberId;
    }

    /**
     * Project 생성 시각 값을 반환합니다.
     *
     * @return Project 생성 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * Project 최종 수정 시각과 목록 기본 정렬 기준 값을 반환합니다.
     *
     * @return Project 최종 수정 시각과 목록 기본 정렬 기준
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * 보관 처리 사용자 값을 반환합니다.
     *
     * @return 보관 처리 사용자
     */
    public Long getArchivedByMemberId() {
        return archivedByMemberId;
    }

    /**
     * 보관 시각 값을 반환합니다.
     *
     * @return 보관 시각
     */
    public Instant getArchivedAt() {
        return archivedAt;
    }

    /**
     * 삭제 처리 사용자 값을 반환합니다.
     *
     * @return 삭제 처리 사용자
     */
    public Long getDeletedByMemberId() {
        return deletedByMemberId;
    }

    /**
     * 논리 삭제 시각 값을 반환합니다.
     *
     * @return 논리 삭제 시각
     */
    public Instant getDeletedAt() {
        return deletedAt;
    }

    /**
     * 소속 Workspace 참조를 반환합니다.
     *
     * @return 소속 Workspace
     */
    public Workspace getWorkspace() {
        return workspace;
    }

    /**
     * 담당 Channel 참조를 반환합니다.
     *
     * @return 담당 Channel
     */
    public Channel getChannel() {
        return channel;
    }

    /**
     * 선택적 ProjectGroup 참조를 반환합니다.
     *
     * @return 선택적 ProjectGroup 또는 연결되지 않은 경우 null
     */
    public ProjectGroup getProjectGroup() {
        return projectGroup;
    }

    /**
     * Project 소유자 참조를 반환합니다.
     *
     * @return Project 소유자
     */
    public WorkspaceMember getOwnerMember() {
        return ownerMember;
    }

    /**
     * Project 최초 생성자 참조를 반환합니다.
     *
     * @return Project 최초 생성자
     */
    public WorkspaceMember getCreatedByMember() {
        return createdByMember;
    }

    /**
     * 보관 처리 사용자 참조를 반환합니다.
     *
     * @return 보관 처리 사용자 또는 연결되지 않은 경우 null
     */
    public WorkspaceMember getArchivedByMember() {
        return archivedByMember;
    }

    /**
     * 삭제 처리 사용자 참조를 반환합니다.
     *
     * @return 삭제 처리 사용자 또는 연결되지 않은 경우 null
     */
    public WorkspaceMember getDeletedByMember() {
        return deletedByMember;
    }
}
