export type FinancialFormValues = {
    entryType: string;
    amount: string;
    occurredOn: string;
    memo: string;
};

export const EMPTY_FINANCIAL_FORM: FinancialFormValues = {
    entryType: '',
    amount: '',
    occurredOn: '',
    memo: ''
};
