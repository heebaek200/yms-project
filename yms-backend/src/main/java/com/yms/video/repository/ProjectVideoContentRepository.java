package com.yms.video.repository;

import com.yms.video.entity.ProjectVideoContent;
import com.yms.video.entity.ProjectVideoContentId;
import org.springframework.data.jpa.repository.JpaRepository;

/** 프로젝트와 영상 결과물의 연결의 기본 저장과 조회를 제공합니다. */
public interface ProjectVideoContentRepository extends JpaRepository<ProjectVideoContent, ProjectVideoContentId> {
}
