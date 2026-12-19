"""검증된 GitHub 릴리스를 고정된 EICE와 인스턴스에 전달한다."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
from urllib.request import urlopen
from rollout import FILES, PARAMETERS, digest
from ipaddress import IPv4Address
import shlex

REGION = 'ap-southeast-2'
REPO = 'heebaek200/yms-project'
PREFLIGHT = {
    'config': 'EC2의 Compose 또는 백업 스크립트를 확인하세요.',
    'disk': 'EC2 여유 공간이 2 GiB 미만입니다.',
    'pull': '이미지 다운로드 또는 커밋 대조 실패. GHCR 읽기 권한과 릴리스를 확인하세요.',
    'schema': 'DB 마이그레이션 또는 실행 설정이 변경됐습니다. 별도 복원 검증이 필요합니다.',
    'busy': '기존 배포가 실행 중입니다.',
    'stale': '이전 실행 또는 이미 처리된 실행입니다.',
    'pending': '완료되지 않은 배포가 있어 차단했습니다. EC2의 배포 상태를 확인하세요.',
    'key': '임시 공개 키 등록 실패. AWS 인증과 대상 인스턴스 권한을 확인하세요.',
    'ssh': 'SSH 연결 실패 또는 단절. EICE·보안 그룹·호스트 키와 운영 상태를 확인하세요. 재전송하지 않았습니다.',
    'unknown': '호스트 검증 실패 또는 결과 불명. 운영 상태를 확인하세요.',
    'external': 'EC2 기동은 정상이지만 외부 HTTPS 확인 실패. 도메인과 서비스 화면을 확인하세요.',
    'checked': '사전 점검 통과. 운영 버전은 유지했습니다.',
    'deployed': '배포 성공. 백업·다이제스트·Flyway·readiness·HTTPS 검증을 통과했습니다.',
}
STAGES = {'backup': '쓰기 중단·백업', 'switch': '이미지 전환', 'health': '기동 검증'}


def describe(value):
    """SSH 원문 대신 미리 정한 결과만 사용자에게 표시한다."""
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
    return dict(Commit=sha, Web=match[1], Api=match[2], Run=run, Attempt=attempt, Mode=mode)


def send(env, params):
    """한 번만 접속하며 SSH가 끊겨도 이미 시작한 호스트 작업은 독립적으로 마친다."""
    instance, endpoint = env['INSTANCE_ID'], env['EICE_ID']
    ip, host_key = IPv4Address(env['PRIVATE_IP']), env['SSH_HOST_KEY'].strip()
    if (not re.fullmatch('i-[a-f0-9]{17}', instance) or not re.fullmatch('eice-[a-f0-9]{17}', endpoint)
            or not ip.is_private or ip.is_loopback or ip.is_link_local or ip.is_unspecified
            or not re.fullmatch('ssh-ed25519 [A-Za-z0-9+/]{68}', host_key)
            or not all(re.fullmatch(pattern, params[name]) for name, pattern in PARAMETERS.items())):
        raise ValueError()
    with tempfile.TemporaryDirectory() as tmp:
        identity = Path(tmp) / 'identity'
        hosts = Path(tmp) / 'known_hosts'
        hosts.write_text(f'yms-production {host_key}\n')
        subprocess.run(['ssh-keygen', '-q', '-t', 'ed25519', '-N', '', '-f', identity],
                       check=True, capture_output=True, timeout=15)
        aws = ['aws', 'ec2-instance-connect']
        key = subprocess.run([*aws, 'send-ssh-public-key', '--region', REGION, '--instance-id', instance,
                              '--instance-os-user', 'ubuntu', '--ssh-public-key', 'file://' + str(identity) + '.pub',
                              '--output', 'json'], capture_output=True, timeout=45)
        if key.returncode or json.loads(key.stdout).get('Success') is not True:
            return 'key'
        proxy = shlex.join([*aws, 'open-tunnel', '--region', REGION, '--instance-connect-endpoint-id', endpoint,
                            '--private-ip-address', str(ip), '--remote-port', '22', '--max-tunnel-duration', '1800'])
        # 별도 systemd 서비스가 stdin에서 전체 프로그램을 읽은 뒤에만 배포를 시작한다.
        remote = shlex.join(['sudo', '-n', '/usr/bin/systemd-run', '--quiet', '--pipe', '--wait', '--collect',
                             '/usr/bin/python3', '-I', '-', *(params[name] for name in PARAMETERS)])
        command = ['ssh', '-F', '/dev/null', '-T', '-i', identity, '-o', 'BatchMode=yes',
                   '-o', 'IdentitiesOnly=yes', '-o', 'ConnectTimeout=25', '-o', 'HostKeyAlias=yms-production',
                   '-o', 'StrictHostKeyChecking=yes', '-o', f'UserKnownHostsFile={hosts}',
                   '-o', 'GlobalKnownHostsFile=/dev/null', '-o', 'ProxyCommand=' + proxy, f'ubuntu@{ip}', remote]
        try:
            result = subprocess.run(command, input=Path(__file__).with_name('rollout.py').read_bytes(),
                                    capture_output=True, timeout=1650)
        except subprocess.TimeoutExpired:
            return 'unknown'
    if result.returncode == 255:
        return 'ssh'
    value = result.stdout.decode().strip()
    expected = 'checked' if params['Mode'] == 'check' else 'deployed'
    if result.returncode == 0:
        return expected if value == expected else 'unknown'
    return value if value not in ('checked', 'deployed') and describe(value) != PREFLIGHT['unknown'] else 'unknown'


def report(message):
    """GitHub 실행 요약에 결과를 기록한다."""
    print(message, flush=True)
    with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as summary:
        summary.write(message + '\n\n')


def main():
    """현재 main의 게시 실행에만 EICE 터널을 사용한다."""
    env = os.environ
    sha, run, mode = env['GITHUB_SHA'], env['GITHUB_RUN_ID'], env['DEPLOY_MODE']
    if env['GITHUB_REPOSITORY'] != REPO or env['GITHUB_REF'] != 'refs/heads/main':
        raise ValueError()
    params = release(Path(env['RELEASE_FILE']).read_text(), sha, run, env['PUBLISH_ATTEMPT'], mode)
    report(f'## EC2 · {mode} · {sha}')
    report('Web \x60' + params['Web'] + '\x60 · API \x60' + params['Api'] + '\x60')
    latest = subprocess.check_output(['gh', 'api', 'repos/' + REPO + '/commits/main', '--jq', '.sha'], text=True).strip()
    if sha != latest:
        return 'stale'
    if any(digest(Path(__file__).resolve().parents[1] / name) != value for name, value in FILES.items()):
        return 'config'
    result = send(env, params)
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
