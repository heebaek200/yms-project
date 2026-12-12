package com.yms._core.response;

import java.util.List;

import com.yms._core.response.PageResponse;
import com.yms._core.response.PageResponse.Numbering;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class PageResponseTest {

    @Test
    void keepsTheEndpointFirstPageWhenNoRowsAreAvailable() {
        assertThat(PageResponse.window(7, 20, 0, Numbering.ONE_BASED).page()).isEqualTo(1);
        assertThat(PageResponse.window(7, 20, 0, Numbering.ZERO_BASED).page()).isZero();
        assertThat(PageResponse.window(7, 20, 0, Numbering.ZERO_BASED).totalPages()).isEqualTo(1);
    }

    @Test
    void clampsThePageBeforeQueriesUseItsOffset() {
        PageResponse.Window lastPage = PageResponse.window(99, 20, 41, Numbering.ONE_BASED);
        assertThat(lastPage.offset()).isEqualTo(40);
        assertThat(lastPage.response(List.of("last")))
                .isEqualTo(new PageResponse<>(List.of("last"), 3, 20, 41, 3));
    }

    @Test
    void handlesMaximumCountAndRejectsInvalidSizes() {
        assertThat(PageResponse.window(Long.MAX_VALUE, 1, Long.MAX_VALUE, Numbering.ONE_BASED).offset())
                .isEqualTo(Long.MAX_VALUE - 1);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> PageResponse.window(1, 0, 1, Numbering.ONE_BASED));
    }
}
