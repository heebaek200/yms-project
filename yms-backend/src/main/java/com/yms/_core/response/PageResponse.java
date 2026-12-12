package com.yms._core.response;

import java.util.List;

/** Carries the common YMS page metadata with the selected items. */
public record PageResponse<T>(
        List<T> items, long page, int pageSize, long totalCount, long totalPages) {

    /** Defines the first page number used by the calling endpoint. */
    public enum Numbering {
        ZERO_BASED(0),
        ONE_BASED(1);

        private final int firstPage;

        Numbering(int firstPage) {
            this.firstPage = firstPage;
        }
    }

    /**
     * Computes the page and offset-lookup parameters after the authorized, filtered count is known.
     *
     * @param requestedPage page requested in the endpoint's numbering
     * @param pageSize size accepted by the endpoint
     * @param totalCount number of results that pass the same filters and permissions
     * @param numbering first-page rule for the endpoint
     * @return the bounded page window
     * @throws IllegalArgumentException if a page, size or count is below its minimum
     */
    public static Window window(long requestedPage, int pageSize, long totalCount, Numbering numbering) {
        int firstPage = numbering.firstPage;
        if (requestedPage < firstPage || pageSize < 1 || totalCount < 0) {
            throw new IllegalArgumentException("Invalid pagination input.");
        }
        long totalPages = totalCount == 0 ? 1 : 1 + (totalCount - 1) / pageSize;
        long page = Math.min(requestedPage, totalPages - 1 + firstPage);
        long offset = (page - firstPage) * pageSize;
        return new Window(page, pageSize, totalCount, totalPages, offset);
    }

    /** Binds a clamped page and offset to the same result count used for its response. */
    public record Window(long page, int pageSize, long totalCount, long totalPages, long offset) {

        /**
         * Creates the response from the items read at this window's offset and size.
         *
         * @param items selected page items in the endpoint's order
         * @param <T> the item type
         * @return immutable result items and page metadata
         */
        public <T> PageResponse<T> response(List<T> items) {
            return new PageResponse<>(List.copyOf(items), page, pageSize, totalCount, totalPages);
        }
    }
}
