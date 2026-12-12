package com.yms.integration.youtube;

/** Provides public-video validation and raw metrics without modifying publication data. */
public interface YouTubeClient {

    /** Verifies that the normalized video ID currently identifies a public video. */
    void requirePublicVideo(String videoId);

    /** Returns the public video's raw metrics. Missing counts are represented by null. */
    Metrics fetchMetrics(String videoId);

    /** Public counts returned by YouTube for an individual video. */
    record Metrics(Long viewCount, Long likeCount, Long commentCount) {
    }
}
