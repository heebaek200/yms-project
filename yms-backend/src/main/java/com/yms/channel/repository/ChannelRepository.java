package com.yms.channel.repository;

import com.yms.channel.entity.Channel;
import org.springframework.data.jpa.repository.JpaRepository;

/** 제작팀의 YouTube 채널의 기본 저장과 조회를 제공합니다. */
public interface ChannelRepository extends JpaRepository<Channel, Long> {
}
