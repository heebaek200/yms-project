package com.yms.project.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.project.entity.VideoProject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 잠근 프로젝트 그룹의 연결을 프로젝트 도메인에서 일괄 변경합니다. */
@Service
public class ProjectGroupProjects {
    private final EntityManager entities;

    /** 프로젝트 잠금과 변경 감지에 사용할 영속성 컨텍스트를 받습니다. */
    public ProjectGroupProjects(EntityManager entities) {
        this.entities = entities;
    }

    /** 검증한 모든 미연결 프로젝트를 ID 순서로 잠그고 한 번에 연결합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attach(long workspaceId, long groupId, Map<Long, Long> expectedVersions, Instant now) {
        List<VideoProject> projects = new ArrayList<>();
        for (Long id : expectedVersions.keySet().stream().sorted().toList()) {
            VideoProject project = lock(workspaceId, id);
            requireVersion(project, expectedVersions.get(id));
            if (project.getProjectGroupId() != null) {
                throw new ApiException(ApiErrorCode.PROJECT_ALREADY_GROUPED);
            }
            projects.add(project);
        }
        for (VideoProject project : projects) {
            project.changeGroup(groupId, now);
        }
        entities.flush();
    }

    /** 해당 그룹에 연결된 비삭제 프로젝트의 현재 버전을 확인한 뒤 연결을 해제합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void detach(long workspaceId, long groupId, long projectId, long expectedVersion, Instant now) {
        VideoProject project = lock(workspaceId, projectId);
        if (!Long.valueOf(groupId).equals(project.getProjectGroupId())) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
        }
        requireVersion(project, expectedVersion);
        project.changeGroup(null, now);
        entities.flush();
    }

    private VideoProject lock(long workspaceId, long id) {
        return entities.createQuery("""
                SELECT p FROM VideoProject p WHERE p.projectId = :id AND p.workspaceId = :workspace
                  AND p.deletedAt IS NULL
                """, VideoProject.class).setParameter("id", id).setParameter("workspace", workspaceId)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.PROJECT_NOT_FOUND));
    }

    private static void requireVersion(VideoProject project, long expected) {
        if (project.getVersion() != expected) {
            throw new ApiException(ApiErrorCode.PROJECT_VERSION_CONFLICT);
        }
    }
}
