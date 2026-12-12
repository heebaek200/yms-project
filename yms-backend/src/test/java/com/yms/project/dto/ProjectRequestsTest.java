package com.yms.project.dto;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.project.entity.VideoProject.Details;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProjectRequestsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final LocalDate DUE_DATE = LocalDate.of(2026, 9, 2);
    private static final LocalDate PLANNED_UPLOAD = LocalDate.of(2026, 9, 3);
    private static final Details ORIGINAL = new Details("Pilot", "Original brief", 5L, 7L, "LONG", "EDITING",
            DUE_DATE, PLANNED_UPLOAD);

    @Test
    void clearsSelectedNullableFieldsAndKeepsOmittedProjectDetails() {
        ProjectRequests.Update patch = JSON.readValue("""
                {"expectedVersion":0,"projectGroupId":null,"dueDate":null,"content":null}
                """, ProjectRequests.Update.class);

        Details changed = patch.apply(ORIGINAL);

        assertThat(changed.projectGroupId()).isNull();
        assertThat(changed.dueDate()).isNull();
        assertThat(changed.content()).isNull();
        assertThat(changed.plannedUploadDate()).isEqualTo(PLANNED_UPLOAD);
        assertThat(changed.title()).isEqualTo("Pilot");
        assertThat(changed.status()).isEqualTo("EDITING");
        assertThat(ORIGINAL.projectGroupId()).isEqualTo(7);
    }

    @Test
    void comparesUpdatedUploadDateWithTheRetainedDueDate() {
        ProjectRequests.Update patch = JSON.readValue("""
                {"expectedVersion":0,"plannedUploadDate":"2026-09-01"}
                """, ProjectRequests.Update.class);

        assertThatThrownBy(() -> patch.apply(ORIGINAL)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "0.0", "9223372036854775808", "\"0\""})
    void rejectsVersionsOutsideTheNonnegativeLongIntegerContract(String value) {
        assertThatThrownBy(() -> ProjectRequests.version(JSON.readTree(value)))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
    }

    @Test
    void rejectsAssigningTheSameContentToTwoReplacementProjects() {
        ProjectRequests.Delete request = JSON.readValue("""
                {"expectedVersion":0,"primaryProjectReassignments":[
                    {"videoContentId":31,"newPrimaryProjectId":12},
                    {"videoContentId":31,"newPrimaryProjectId":13}]}
                """, ProjectRequests.Delete.class);

        assertThatThrownBy(request::assignments).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
    }
}
