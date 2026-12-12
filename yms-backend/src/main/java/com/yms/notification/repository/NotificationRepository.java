package com.yms.notification.repository;

import com.yms.notification.entity.Notification;
import org.springframework.data.jpa.repository.JpaRepository;

/** 사용자에게 전달된 알림의 기본 저장과 조회를 제공합니다. */
public interface NotificationRepository extends JpaRepository<Notification, Long> {
}
