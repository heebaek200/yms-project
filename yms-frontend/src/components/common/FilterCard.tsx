import type { ReactNode } from 'react';

import FilterResetButton from './FilterResetButton';
import './FilterCard.css';

type FilterCardProps = {
    label: string;
    children: ReactNode;
    onReset: () => void;
    resetDisabled?: boolean;
};

/** 조회 시점과 초기화 범위는 화면에 맡기고 필드와 초기화 버튼의 순서만 공유합니다. */
function FilterCard({ label, children, onReset, resetDisabled }: FilterCardProps) {
    return (
        <div className="filter-card paper-card" role="group" aria-label={label}>
            <div className="filter-card__fields">{children}</div>
            <FilterResetButton aria-label={`${label} 초기화`} disabled={resetDisabled} onClick={onReset} />
        </div>
    );
}

export default FilterCard;
