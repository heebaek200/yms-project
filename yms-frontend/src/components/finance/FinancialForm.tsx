import { FINANCIAL_ENTRY_TYPES, type FinancialEntryKind } from '../../api/finance/financialEntries';
import { normalizeEditableMoneyInput } from '../../utils/decimal';
import FeedbackMessage from '../common/FeedbackMessage';
import type { FinancialFormValues } from './financialFormFields';

type FinancialFormProps = {
    formRef?: React.RefObject<HTMLFormElement | null>;
    children?: React.ReactNode;
    fixedGroup?: boolean;
    kind: FinancialEntryKind;
    values: FinancialFormValues;
    errors: Partial<Record<keyof FinancialFormValues, string>>;
    isSubmitting: boolean;
    isSubmitDisabled?: boolean;
    modalError: string | null;
    onChange: (field: keyof FinancialFormValues, value: string) => void;
    onCancel: () => void;
    onSubmit: (event: React.SubmitEvent<HTMLFormElement>) => void;
};

/** 비용·수익 등록과 수정에 사용하는 공통 입력 폼입니다. */
export default function FinancialForm({
    formRef,
    children,
    fixedGroup,
    kind,
    values,
    errors,
    isSubmitting,
    isSubmitDisabled,
    modalError,
    onChange,
    onCancel,
    onSubmit
}: FinancialFormProps) {
    return (
        <form ref={formRef} className="project-group-form" onSubmit={onSubmit} noValidate>
            {modalError && <FeedbackMessage type="error" message={modalError} />}
            <label className="project-group-field">
                <span>{kind === 'REVENUE' ? '수익 유형' : '비용 유형'} <em>필수</em></span>
                <select required data-autofocus value={values.entryType} disabled={isSubmitting}
                    aria-invalid={Boolean(errors.entryType)} aria-describedby={errors.entryType ? 'finance-type-error' : undefined}
                    onChange={event => onChange('entryType', event.target.value)}>
                    <option value="">선택</option>
                    {FINANCIAL_ENTRY_TYPES[kind].map(option => <option key={option.value} value={option.value}>{option.label}</option>)}
                </select>
                {errors.entryType && <small id="finance-type-error" role="alert">{errors.entryType}</small>}
            </label>
            {children}
            <div className="project-group-form__dates">
                <label className="project-group-field">
                    <span>금액 <em>필수</em></span>
                    <div className="project-group-amount-input">
                        <input required inputMode="decimal" value={values.amount} disabled={isSubmitting}
                            aria-invalid={Boolean(errors.amount)} aria-describedby={errors.amount ? 'finance-amount-error' : undefined}
                            onChange={event => onChange('amount', event.target.value)}
                            onBlur={() => {
                                const normalized = normalizeEditableMoneyInput(values.amount);
                                if (normalized.success) onChange('amount', normalized.value);
                            }} />
                        <span>원</span>
                    </div>
                    {errors.amount && <small id="finance-amount-error" role="alert">{errors.amount}</small>}
                </label>
                <label className="project-group-field">
                    <span>{kind === 'REVENUE' ? '발생일 또는 정산 기준일' : '발생일'} <em>필수</em></span>
                    <input required type="date" value={values.occurredOn} disabled={isSubmitting}
                        aria-invalid={Boolean(errors.occurredOn)} aria-describedby={errors.occurredOn ? 'finance-date-error' : undefined}
                        onChange={event => onChange('occurredOn', event.target.value)} />
                    {errors.occurredOn && <small id="finance-date-error" role="alert">{errors.occurredOn}</small>}
                </label>
            </div>
            <label className="project-group-field">
                <span>메모 <em>선택</em></span>
                <textarea value={values.memo} maxLength={500} rows={3} disabled={isSubmitting}
                    aria-invalid={Boolean(errors.memo)} aria-describedby={errors.memo ? 'finance-memo-error' : undefined}
                    onChange={event => onChange('memo', event.target.value)} />
                {errors.memo && <small id="finance-memo-error" role="alert">{errors.memo}</small>}
            </label>
            <p className="project-group-form__notice">{fixedGroup && '귀속 대상은 현재 프로젝트 그룹으로 고정됩니다. '}{kind === 'REVENUE' ? '실제로 발생했거나 금액이 확정된 수익만 등록해 주세요.' : '작업에서 관리하는 지급액을 여기에 다시 등록하면 실제 비용에 중복 집계됩니다.'}</p>
            <div className="project-group-form__actions">
                <button type="button" className="project-group-button" disabled={isSubmitting} onClick={onCancel}>취소</button>
                <button type="submit" className="project-group-button project-group-button--primary" disabled={isSubmitting || isSubmitDisabled}>{isSubmitting ? '저장 중...' : '저장'}</button>
            </div>
        </form>
    );
}
