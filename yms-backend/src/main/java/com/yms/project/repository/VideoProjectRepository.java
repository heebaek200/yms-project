package com.yms.project.repository;

import com.yms.project.entity.VideoProject;
import org.springframework.data.jpa.repository.JpaRepository;

/** 영상 제작과 협업을 관리하는 프로젝트의 기본 저장과 조회를 제공합니다. */
public interface VideoProjectRepository extends JpaRepository<VideoProject, Long> {
}
