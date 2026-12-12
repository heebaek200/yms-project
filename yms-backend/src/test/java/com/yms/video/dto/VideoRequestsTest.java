package com.yms.video.dto;

import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.video.dto.VideoRequests.Create;
import com.yms.video.dto.VideoRequests.CreateValues;
import com.yms.video.dto.VideoRequests.Edit;
import com.yms.video.dto.VideoRequests.EditValues;
import com.yms.video.dto.VideoRequests.Primary;
import com.yms.video.dto.VideoRequests.PrimaryValues;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VideoRequestsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void creationCountsUnicodeCharactersAfterTrimmingAndAcceptsNullInitialPublication() {
        String title = "🎬".repeat(150);
        CreateValues values = JSON.readValue("""
                {"title":"  %s  ","videoType":"LONG","initialPublication":null}
                """.formatted(title), Create.class).validated();
        assertThat(values.title()).isEqualTo(title);
        assertThat(values.publication()).isNull();
        assertThatThrownBy(() -> JSON.readValue("""
                {"title":"%sX","videoType":"LONG"}
                """.formatted(title), Create.class).validated()).isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
    }

    @Test
    void partialEditNeedsAFieldAndAnExactNonnegativeJsonIntegerVersion() {
        EditValues edit = JSON.readValue("""
                {"videoType":"SHORTS","expectedVersion":0}
                """, Edit.class).validated();
        assertThat(edit.title()).isNull();
        assertThat(edit.type()).isEqualTo("SHORTS");
        assertThat(edit.version()).isZero();
        for (String body : List.of("{\"expectedVersion\":0}",
                "{\"title\":null,\"videoType\":\"LONG\",\"expectedVersion\":0}",
                "{\"title\":\"Cut\",\"expectedVersion\":\"0\"}",
                "{\"title\":\"Cut\",\"expectedVersion\":0.0}",
                "{\"title\":\"Cut\",\"expectedVersion\":-1}",
                "{\"title\":\"Cut\",\"expectedVersion\":9223372036854775808}")) {
            assertThatThrownBy(() -> JSON.readValue(body, Edit.class).validated()).as(body)
                    .isInstanceOfSatisfying(ApiException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
        }
    }

    @Test
    void primaryChangeRequiresAValidReasonAndPositiveProjectId() {
        PrimaryValues values = JSON.readValue("""
                {"primaryProjectId":7,"changeReasonType":"PERFORMANCE_ATTRIBUTION","changeReason":"   ","expectedVersion":1}
                """, Primary.class).validated();
        assertThat(values).isEqualTo(new PrimaryValues(7, "PERFORMANCE_ATTRIBUTION", null, 1));
        for (String body : List.of("""
                {"primaryProjectId":0,"changeReasonType":"OTHER","expectedVersion":1}
                """, """
                {"primaryProjectId":7,"changeReasonType":"UNAVAILABLE","expectedVersion":1}
                """, """
                {"primaryProjectId":7,"changeReasonType":"OTHER","changeReason":"%s","expectedVersion":1}
                """.formatted("x".repeat(256)))) {
            assertThatThrownBy(() -> JSON.readValue(body, Primary.class).validated()).as(body)
                    .isInstanceOfSatisfying(ApiException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
        }
    }
}
