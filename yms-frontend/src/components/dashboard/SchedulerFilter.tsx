import type { ScheduleRoleFilter, ScheduleStatusFilter } from '../../api/dashboard/schedule';
import type { ChannelSummary } from '../../types/workspace';
import { PROFESSIONAL_ROLE_OPTIONS } from '../../professionalRoles';
import { PROJECT_STATUS_LABELS } from '../../projectStatuses';
import FilterCard from '../common/FilterCard';

type SchedulerFilterProps = {
    status: ScheduleStatusFilter;
    role: ScheduleRoleFilter;
    mineOnly: boolean;
    channelId: number | null;
    channels: ChannelSummary[];
    keyword: string;
    onStatusChange: (status: ScheduleStatusFilter) => void;
    onRoleChange: (role: ScheduleRoleFilter) => void;
    onMineOnlyChange: (mineOnly: boolean) => void;
    onChannelChange: (channelId: number | null) => void;
    onKeywordChange: (keyword: string) => void;
    onReset: () => void;
};

/** 일정과 오늘 마감에 함께 적용할 담당 역할과 본인 배정 여부를 독립적으로 선택합니다. */
function SchedulerFilter({
    status,
    role,
    mineOnly,
    channelId,
    channels,
    keyword,
    onStatusChange,
    onRoleChange,
    onMineOnlyChange,
    onChannelChange,
    onKeywordChange,
    onReset
}: SchedulerFilterProps) {
    return (
        <FilterCard
            label="일정 필터"
            onReset={onReset}
            resetDisabled={status === 'ALL' && role === 'ALL' && !mineOnly && channelId === null && keyword === ''}
        >
            <label>
                <span>프로젝트 상태</span>
                <select
                    id="scheduler-status"
                    value={status}
                    onChange={event => onStatusChange(event.target.value as ScheduleStatusFilter)}
                >
                    <option value="ALL">전체</option>
                    {Object.entries(PROJECT_STATUS_LABELS).map(([value, label]) => (
                        <option key={value} value={value}>{label}</option>
                    ))}
                </select>
            </label>
            <label>
                <span>담당 역할</span>
                <select
                    id="scheduler-role"
                    value={role}
                    onChange={event => onRoleChange(event.target.value as ScheduleRoleFilter)}
                >
                    <option value="ALL">전체</option>
                    {PROFESSIONAL_ROLE_OPTIONS.map(option => (
                        <option key={option.value} value={option.value}>{option.label}</option>
                    ))}
                </select>
            </label>
            <label>
                <span>내 작업만 보기</span>
                <input
                    id="scheduler-mine-only"
                    type="checkbox"
                    checked={mineOnly}
                    onChange={event => onMineOnlyChange(event.target.checked)}
                />
            </label>
            <label>
                <span>채널</span>
                <select
                    id="scheduler-channel"
                    value={channelId ?? 'ALL'}
                    onChange={event => onChannelChange(event.target.value === 'ALL' ? null : Number(event.target.value))}
                >
                    <option value="ALL">전체</option>
                    {channels.map(channel => (
                        <option key={channel.channelId} value={channel.channelId}>{channel.name}</option>
                    ))}
                </select>
            </label>
            <label>
                <span>프로젝트 / 작업 검색</span>
                <input
                    id="scheduler-keyword"
                    type="search"
                    value={keyword}
                    maxLength={50}
                    placeholder="프로젝트 또는 작업 유형 검색"
                    onChange={event => onKeywordChange(event.target.value)}
                />
            </label>
        </FilterCard>
    );
}

export default SchedulerFilter;
