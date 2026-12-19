"""검증된 GitHub 릴리스를 고정된 리전·문서·인스턴스에 전달한다."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
from urllib.request import Request, urlopen
from rollout import FILES, digest

REGION = 'ap-southeast-2'
DOCUMENT = 'YmsDeployV1'
REPO = 'heebaek200/yms-project'
PREFLIGHT = {
    'config': 'EC2의 Compose 또는 백업 스크립트를 확인하세요.',
    'disk': 'EC2 여유 공간이 2 GiB 미만입니다.',
    'pull': '이미지 다운로드 또는 커밋 대조 실패. GHCR 읽기 권한과 릴리스를 확인하세요.',
    'schema': 'DB 마이그레이션 또는 실행 설정이 변경됐습니다. 별도 복원 검증이 필요합니다.',
    'busy': '기존 배포가 실행 중입니다.',
    'stale': '이전 실행 또는 이미 처리된 실행입니다.',
    'pending': '완료되지 않은 배포가 있어 차단했습니다. Systems Manager의 명령 기록을 확인하세요.',
    'unknown': '호스트 검증 실패 또는 결과 불명. 운영 상태를 확인하세요.',
    'external': 'EC2 기동은 정상이지만 외부 HTTPS 확인 실패. 도메인과 서비스 화면을 확인하세요.',
    'checked': '사전 점검 통과. 운영 버전은 유지했습니다.',
    'deployed': '배포 성공. 백업·다이제스트·Flyway·readiness·HTTPS 검증을 통과했습니다.',
}
STAGES = {'backup': '쓰기 중단·백업', 'switch': '이미지 전환', 'health': '기동 검증'}


def describe(value):
    """SSM 원문 대신 미리 정한 결과만 사용자에게 표시한다."""
    if value in PREFLIGHT:
        return PREFLIGHT[value]
    stage, _, result = value.partition(':')
    if stage in STAGES and result in ('recovered', 'blocked'):
        outcome = '이전 릴리스 복구 확인' if result == 'recovered' else '복구 미확인, 후속 배포 차단'
        return STAGES[stage] + ' 실패 · ' + outcome
    return PREFLIGHT['unknown']


def release(text, sha, run, attempt, mode):
    """실행별 아티팩트의 커밋, 태그, 패키지와 해시를 순서까지 대조한다."""
    match = re.fullmatch(
        re.escape(f'# commit {sha}\n# image tag {sha}-{run}-{attempt}\n')
        + r'WEB_IMAGE=ghcr\.io/heebaek200/yms-frontend\nWEB_SHA256=([a-f0-9]{64})\n'
          r'API_IMAGE=ghcr\.io/heebaek200/yms-backend\nAPI_SHA256=([a-f0-9]{64})\n', text)
    if not match or mode not in ('check', 'auto'):
        raise ValueError()
    return {'Commit': [sha], 'Web': [match[1]], 'Api': [match[2]],
            'Run': [run], 'Attempt': [attempt], 'Mode': [mode]}


def aws(*args):
    """AWS CLI의 인증 및 명령 출력은 Actions 로그에서 제외한다."""
    return subprocess.run(['aws', 'ssm', *args, '--region', REGION, '--output', 'json'],
                          capture_output=True, text=True, timeout=45)


def send(instance, parameters):
    """제출 결과가 불확실하면 재전송하지 않고 이미 발급된 명령 ID만 조회한다."""
    result = aws('send-command', '--document-name', DOCUMENT, '--document-version', '1',
                 '--instance-ids', instance, '--timeout-seconds', '120', '--parameters', json.dumps(parameters))
    command = json.loads(result.stdout)['Command']['CommandId']
    if not re.fullmatch('[a-f0-9-]{36}', command):
        raise ValueError()
    report(f'[SSM 명령 {command}](https://{REGION}.console.aws.amazon.com/systems-manager/run-command/{command}?region={REGION})')
    deadline = time.monotonic() + 1650
    while time.monotonic() < deadline:
        time.sleep(8)
        result = aws('get-command-invocation', '--command-id', command, '--instance-id', instance)
        if result.returncode:
            if 'InvocationDoesNotExist' in result.stderr:
                continue
            return 'unknown'
        item = json.loads(result.stdout)
        if item['Status'] in ('Pending', 'InProgress', 'Delayed', 'Cancelling'):
            continue
        value = item['StandardOutputContent'].strip()
        if item['Status'] == 'Failed' and value not in ('deployed', 'checked'):
            return value
        expected = 'checked' if parameters['Mode'] == ['check'] else 'deployed'
        if item['Status'] == 'Success' and item['ResponseCode'] == 0 and value == expected:
            return value
        return 'unknown'
    return 'unknown'


def report(message):
    """GitHub 실행 요약에 결과를 기록한다."""
    print(message, flush=True)
    with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as summary:
        summary.write(message + '\n\n')


def main():
    """현재 main의 게시 실행에만 OIDC 임시 권한을 사용한다."""
    env = os.environ
    sha, run, mode = env['GITHUB_SHA'], env['GITHUB_RUN_ID'], env['DEPLOY_MODE']
    instance, role = env['INSTANCE_ID'], env['AWS_ROLE_ARN']
    if env['GITHUB_REPOSITORY'] != REPO or env['GITHUB_REF'] != 'refs/heads/main':
        raise ValueError()
    if not re.fullmatch('i-[a-f0-9]{17}', instance) or not re.fullmatch('arn:aws:iam::[0-9]{12}:role/YmsDeploy', role):
        raise ValueError()
    params = release(Path(env['RELEASE_FILE']).read_text(), sha, run, env['PUBLISH_ATTEMPT'], mode)
    report(f'## EC2 · {mode} · {sha}')
    report('Web \x60' + params['Web'][0] + '\x60 · API \x60' + params['Api'][0] + '\x60')
    latest = subprocess.check_output(['gh', 'api', 'repos/' + REPO + '/commits/main', '--jq', '.sha'], text=True).strip()
    if sha != latest:
        return 'stale'
    if any(digest(Path(__file__).resolve().parents[1] / name) != value for name, value in FILES.items()):
        return 'config'
    # 장기 액세스 키 없이 웹 ID 토큰 파일을 AWS CLI 기본 인증 체인에 전달한다.
    with tempfile.TemporaryDirectory() as tmp:
        request = Request(env['ACTIONS_ID_TOKEN_REQUEST_URL'] + '&audience=sts.amazonaws.com',
                          headers={'Authorization': 'Bearer ' + env['ACTIONS_ID_TOKEN_REQUEST_TOKEN']})
        with urlopen(request, timeout=15) as response:
            token = json.load(response)['value']
        path = Path(tmp) / 'identity'
        path.write_text(token)
        env.update(AWS_WEB_IDENTITY_TOKEN_FILE=str(path), AWS_ROLE_SESSION_NAME='yms-' + run,
                   AWS_MAX_ATTEMPTS='1', AWS_EC2_METADATA_DISABLED='true')
        result = send(instance, params)
    if result in ('checked', 'deployed'):
        try:
            base = 'https://yms-studio.duckdns.org'
            with urlopen(base + '/', timeout=15) as response:
                if response.status != 200 or b'id="root"' not in response.read(65536):
                    return 'external'
            with urlopen(base + '/api/auth/policy', timeout=15) as response:
                if response.status != 200 or json.load(response)['success'] is not True:
                    return 'external'
        except Exception:
            return 'external'
    return result


if __name__ == '__main__':
    try:
        status = main()
    except Exception:
        status = 'unknown'
    report(describe(status))
    if status not in ('deployed', 'checked'):
        report('결과 불명·복구 차단 시 재실행하지 마세요. 원인 해소 후 Actions → Publish YMS images → Run workflow → main → publish를 선택하세요.')
        sys.exit(1)
