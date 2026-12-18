/** 제작팀 초대의 이메일 비교 키를 정규화합니다. */
export function normalizeAccountEmail(email: string): string {
    return email.trim().toLowerCase();
}
