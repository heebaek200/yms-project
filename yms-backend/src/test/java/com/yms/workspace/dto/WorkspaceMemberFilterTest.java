package com.yms.workspace.dto;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.user.entity.UserRoleName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkspaceMemberFilterTest {
    @Test
    void keepsProfessionalRoleIndependentAndEscapesLiteralKeywordCharacters() {
        WorkspaceMemberFilter filter = WorkspaceMemberFilter.parse("LEFT", "  ST%D_IO!  ", "EDITOR", "MEMBER",
                "42", "3", "100");

        assertThat(filter.status()).isEqualTo("LEFT");
        assertThat(filter.keywordPattern()).isEqualTo("%st!%d!_io!!%");
        assertThat(filter.professionalRole()).isEqualTo(UserRoleName.EDITOR);
        assertThat(filter.workspaceRole()).isEqualTo("MEMBER");
        assertThat(filter.workspaceMemberId()).isEqualTo(42);
        assertThat(filter.page()).isEqualTo(3);
        assertThat(filter.size()).isEqualTo(100);
    }

    @Test
    void rejectsUsingAWorkspaceRoleAsAProfessionalRole() {
        assertThatThrownBy(() -> WorkspaceMemberFilter.parse(null, null, "ADMIN", null, null, "1", "20"))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_FILTER_OPTION));
    }
}
