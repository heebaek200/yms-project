package com.yms.projectgroup.controller;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms._core.validation.ApiInput;
import com.yms.projectgroup.dto.ProjectGroupCommands.Create;
import com.yms.projectgroup.dto.ProjectGroupCommands.Edit;
import com.yms.projectgroup.dto.ProjectGroupCommands.Filter;
import com.yms.projectgroup.dto.ProjectGroupResponses.Deleted;
import com.yms.projectgroup.dto.ProjectGroupResponses.Detail;
import com.yms.projectgroup.dto.ProjectGroupResponses.Page;
import com.yms.projectgroup.service.ProjectGroupService;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** 제작팀 관리자의 그룹 CRUD와 버전 기반 일괄 연결 REST 계약입니다. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}/project-groups")
public class ProjectGroupApiController {
    private static final Set<String> STATUSES = Set.of("PLANNING", "ACTIVE", "COMPLETED", "CANCELLED");
    private final ProjectGroupService groups;

    /** 프로젝트 그룹 업무를 제공하는 서비스를 받습니다. */
    public ProjectGroupApiController(ProjectGroupService groups) {
        this.groups = groups;
    }

    /** 상태, 날짜, 검색어가 일치하는 그룹의 보정된 페이지를 반환합니다. */
    @GetMapping
    public ApiResponse<Page> list(@AuthenticationPrincipal YmsPrincipal principal, @PathVariable @Positive long workspaceId,
            @RequestParam(required = false) String status, @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate, @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        if (status != null && !"ALL".equals(status) && !STATUSES.contains(status)) {
            throw invalid();
        }
        LocalDate start = date(startDate, ApiErrorCode.INVALID_DATE_RANGE);
        LocalDate end = date(endDate, ApiErrorCode.INVALID_DATE_RANGE);
        if (start != null && end != null && start.isAfter(end)) {
            throw new ApiException(ApiErrorCode.INVALID_DATE_RANGE);
        }
        long actualPage = page == null ? 1L : queryNumber(page, 1);
        long actualSize = size == null ? 20L : queryNumber(size, 1);
        if (actualSize > 100) {
            throw new ApiException(ApiErrorCode.INVALID_FILTER_OPTION);
        }
        Filter filter = new Filter("ALL".equals(status) ? null : status, start, end,
                keyword == null || keyword.isBlank() ? null : keyword.strip(), actualPage, (int) actualSize);
        return ApiResponse.success(groups.list(principal.userId(), workspaceId, filter));
    }

    /** 검증된 그룹과 선택한 프로젝트를 동시에 등록합니다. */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Detail> create(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId, @RequestBody JsonNode body) {
        object(body);
        Create request = new Create(ApiInput.requiredText(body.get("name"), 150), description(body.get("description")),
                dateField(body.get("startDate")), dateField(body.get("endDate")), projectVersions(body, false));
        return ApiResponse.success(groups.create(principal.userId(), workspaceId, request));
    }

    /** 현재 제작팀에 속한 그룹의 상세 정보를 반환합니다. */
    @GetMapping("/{projectGroupId}")
    public ApiResponse<Detail> get(@AuthenticationPrincipal YmsPrincipal principal, @PathVariable @Positive long workspaceId,
            @PathVariable @Positive long projectGroupId) {
        return ApiResponse.success(groups.get(principal.userId(), workspaceId, projectGroupId));
    }

    /** 변경할 그룹 설정만 적용하고 생략한 필드는 유지합니다. */
    @PatchMapping(path = "/{projectGroupId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Detail> edit(@AuthenticationPrincipal YmsPrincipal principal, @PathVariable @Positive long workspaceId,
            @PathVariable @Positive long projectGroupId, @RequestBody JsonNode body) {
        object(body);
        JsonNode name = body.get("name");
        JsonNode description = body.get("description");
        JsonNode start = body.get("startDate");
        JsonNode end = body.get("endDate");
        JsonNode state = body.get("status");
        if (name == null && description == null && start == null && end == null && state == null) {
            throw invalid();
        }
        String status = state == null ? null : ApiInput.requiredText(state, 20);
        if (status != null && !STATUSES.contains(status)) {
            throw invalid();
        }
        Edit command = new Edit(name == null ? null : ApiInput.requiredText(name, 150), description(description),
                description != null, dateField(start), start != null, dateField(end), end != null, status);
        return ApiResponse.success(groups.edit(principal.userId(), workspaceId, projectGroupId, command));
    }

    /** 열린 그룹에 미연결 프로젝트를 버전 확인 후 한꺼번에 연결합니다. */
    @PostMapping(path = "/{projectGroupId}/projects", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Detail> attach(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId, @PathVariable @Positive long projectGroupId,
            @RequestBody JsonNode body) {
        object(body);
        return ApiResponse.success(groups.attach(principal.userId(), workspaceId, projectGroupId, projectVersions(body, true)));
    }

    /** 프로젝트와 재무 출처는 유지하고 해당 그룹 연결만 해제합니다. */
    @DeleteMapping("/{projectGroupId}/projects/{projectId}")
    public ApiResponse<Detail> detach(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId, @PathVariable @Positive long projectGroupId,
            @PathVariable @Positive long projectId, @RequestParam String expectedVersion) {
        if (!expectedVersion.matches("[0-9]+")) {
            throw invalid();
        }
        long version;
        try {
            version = Long.parseLong(expectedVersion);
        } catch (NumberFormatException exception) {
            throw invalid();
        }
        return ApiResponse.success(groups.detach(principal.userId(), workspaceId, projectGroupId, projectId, version));
    }

    /** 보존해야 할 연결 이력이 없는 그룹을 삭제합니다. */
    @DeleteMapping("/{projectGroupId}")
    public ApiResponse<Deleted> delete(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId, @PathVariable @Positive long projectGroupId) {
        return ApiResponse.success(groups.delete(principal.userId(), workspaceId, projectGroupId));
    }

    private static Map<Long, Long> projectVersions(JsonNode body, boolean required) {
        JsonNode projects = body.get("projectIds");
        JsonNode versions = body.get("expectedProjectVersions");
        Set<Long> ids = new LinkedHashSet<>();
        if (projects != null) {
            if (!projects.isArray()) {
                throw invalid();
            }
            for (JsonNode project : projects) {
                if (!ids.add(number(project, 1))) {
                    throw invalid();
                }
            }
        }
        if (required && ids.isEmpty()) {
            throw invalid();
        }
        Map<Long, Long> expected = new LinkedHashMap<>();
        if (versions != null) {
            if (!versions.isArray()) {
                throw invalid();
            }
            for (JsonNode version : versions) {
                object(version);
                long id = number(version.get("projectId"), 1);
                if (expected.putIfAbsent(id, number(version.get("expectedVersion"), 0)) != null) {
                    throw invalid();
                }
            }
        }
        if (!expected.keySet().equals(ids)) {
            throw invalid();
        }
        return Map.copyOf(expected);
    }

    private static long number(JsonNode value, long minimum) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < minimum) {
            throw invalid();
        }
        return value.longValue();
    }

    private static long queryNumber(String value, long minimum) {
        try {
            if (!value.matches("[0-9]+")) {
                throw new NumberFormatException();
            }
            long result = Long.parseLong(value);
            if (result >= minimum) {
                return result;
            }
        } catch (NumberFormatException exception) {
            throw new ApiException(ApiErrorCode.INVALID_FILTER_OPTION);
        }
        throw new ApiException(ApiErrorCode.INVALID_FILTER_OPTION);
    }

    private static void object(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid();
        }
    }

    private static String description(JsonNode field) {
        String value = ApiInput.optionalText(field, 65535);
        if (value != null && value.getBytes(StandardCharsets.UTF_8).length > 65535) {
            throw invalid();
        }
        return value;
    }

    private static LocalDate dateField(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw invalid();
        }
        return date(value.stringValue(), ApiErrorCode.INVALID_INPUT_VALUE);
    }

    private static LocalDate date(String value, ApiErrorCode error) {
        if (value == null) {
            return null;
        }
        try {
            if (value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") && !value.startsWith("0000")) {
                return LocalDate.parse(value);
            }
        } catch (DateTimeParseException exception) {
            throw new ApiException(error);
        }
        throw new ApiException(error);
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
