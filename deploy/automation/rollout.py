"""EICE SSH 배포. 운영 파일과 Docker 출력은 호스트 밖으로 내보내지 않는다."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import zipfile

ROOT = Path('/opt/yms/deploy')
CONFIG = Path('/etc/yms')
STATE = Path('/var/lib/yms-release')
LIVE = CONFIG / 'release.env'
PROD = CONFIG / 'prod.env'
HOST = 'yms-studio.duckdns.org'
FILES = {
    'compose.yaml': '9cf861aeec5a6e1a0164a0b7d8527328d0926c2cd6ea934de3458328a2c4f065',
    'backup.sh': 'f69d99ab5732787770165aa18d6f04bb96994cf51aa32b2956fa0a44e91fc211',
}
PACKAGES = {'api': 'ghcr.io/heebaek200/yms-backend', 'web': 'ghcr.io/heebaek200/yms-frontend'}
PARAMETERS = {'Commit': '[a-f0-9]{40}', 'Web': '[a-f0-9]{64}', 'Api': '[a-f0-9]{64}',
              'Run': '[1-9][0-9]{0,18}', 'Attempt': '[1-9][0-9]{0,6}', 'Mode': 'check|auto'}


def require(condition):
    """검증을 생략하는 최적화 실행에서도 실패 조건을 유지한다."""
    if not condition:
        raise ValueError('validation')


def run(*args, timeout=90):
    """명령 실패 시 인자나 원문 출력은 실행 기록에 남기지 않는다."""
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                          timeout=timeout, text=True, cwd=ROOT).stdout.strip()


def compose(env, *args):
    """현재 DB와 볼륨을 유지하고 동일한 Compose 프로젝트만 사용한다."""
    return run('docker', 'compose', '-p', 'yms', '--env-file', PROD, '--env-file', env,
               '-f', 'compose.yaml', *args, timeout=300)


def digest(path):
    """백업과 호스트 파일을 메모리에 모두 올리지 않고 검사한다."""
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def config_matches(directory):
    """최초 Windows 배포본의 Compose 줄바꿈만 LF로 환산하고 원본은 유지한다."""
    for name, expected in FILES.items():
        path = directory / name
        if name == 'compose.yaml':
            actual = hashlib.sha256(path.read_bytes().replace(b'\r\n', b'\n')).hexdigest()
        else:
            actual = digest(path)
        if actual != expected:
            return False
    return True


def migrations(image, directory):
    """실행하지 않은 이미지에서 Flyway SQL과 애플리케이션 스키마 설정을 대조한다."""
    container = run('docker', 'create', '--network', 'none', image)
    jar = directory / 'app.jar'
    try:
        run('docker', 'cp', container + ':/app/app.jar', jar)
        with zipfile.ZipFile(jar) as archive:
            entries = [item for item in archive.infolist() if not item.is_dir()
                       and item.filename.startswith(('BOOT-INF/classes/db/migration/',
                                                     'BOOT-INF/classes/application.yaml',
                                                     'BOOT-INF/classes/application-prod.yaml'))]
            require(any(item.filename.endswith('.sql') for item in entries))
            return sorted((item.filename, hashlib.sha256(archive.read(item)).digest()) for item in entries)
    finally:
        jar.unlink(missing_ok=True)
        run('docker', 'rm', '-v', container)


def history():
    """Flyway 성공 이력과 체크섬을 배포 전후 및 복구 직전에 비교한다."""
    rows = compose(LIVE, 'exec', '-T', 'db', 'sh', '-c',
                   'MYSQL_PWD="$MYSQL_PASSWORD" mysql -NBu "$MYSQL_USER" yms -e "$1"', 'sh',
                   'SELECT installed_rank, version, checksum, success FROM flyway_schema_history ORDER BY installed_rank')
    require(rows and all(row.endswith('\t1') for row in rows.splitlines()))
    return rows


def images(env):
    """기존 릴리스와 실제 기동 컨테이너의 다이제스트 대조에 사용한다."""
    refs = compose(env, 'config', '--images').splitlines()
    result = {}
    for service, package in PACKAGES.items():
        matches = [ref for ref in refs if re.fullmatch(re.escape(package) + '@sha256:[a-f0-9]{64}', ref)]
        require(len(matches) == 1)
        result[service] = matches[0]
    return result


def verify(expected, baseline):
    """내부 준비 상태, DB 이력, 외부 도메인의 TLS·React·REST 응답을 확인한다."""
    for service, image in expected.items():
        identifier = compose(LIVE, 'ps', '-q', service)
        require(run('docker', 'inspect', '--format', '{{.Config.Image}}', identifier) == image)
    require(history() == baseline)
    ready = compose(LIVE, 'exec', '-T', 'api', 'wget', '-qO-', 'http://127.0.0.1:8080/actuator/health/readiness')
    require(json.loads(ready)['status'] == 'UP')
    for attempt in range(6):
        try:
            curl = ('curl', '-fsS', '--max-time', '5', '--resolve', HOST + ':443:127.0.0.1')
            require('id="root"' in run(*curl, 'https://' + HOST + '/'))
            require(json.loads(run(*curl, 'https://' + HOST + '/api/auth/policy'))['success'] is True)
            return
        except (ValueError, KeyError, subprocess.SubprocessError):
            if attempt == 5:
                raise
            time.sleep(2)


def install(source):
    """기존 파일 소유자를 유지하고 같은 파일시스템에서 릴리스를 교체한다."""
    with tempfile.NamedTemporaryFile(dir=CONFIG, delete=False) as tmp:
        tmp.write(source.read_bytes())
        os.fchown(tmp.fileno(), LIVE.stat().st_uid, LIVE.stat().st_gid)
        tmp.flush()
        os.fsync(tmp.fileno())
    os.replace(tmp.name, LIVE)


def start():
    """이미 검증한 로컬 이미지로 API와 웹만 교체한다."""
    compose(LIVE, 'up', '-d', '--no-deps', '--no-build', '--pull', 'never',
            '--wait', '--wait-timeout', '180', 'api', 'web')


def backup(directory):
    """API 중단 후 백업 스트림을 검사하고 호스트 안에 체크섬을 보존한다."""
    dump = Path(run('bash', 'backup.sh', directory, 'release', timeout=180))
    require(dump.parent == directory and dump.is_file() and dump.stat().st_size > 0)
    run('gzip', '-t', dump)
    checks = directory / 'SHA256SUMS'
    checks.write_text(''.join(f'{digest(path)}  {path}\n' for path in
                              [dump, directory / 'release.env', directory / 'prod.env']))
    run('sha256sum', '-c', checks)


def change(candidate, old, new, baseline, directory):
    """쓰기 중단 뒤 실패하면 이력이 같은 경우에만 이전 릴리스를 다시 기동한다."""
    marker = STATE / 'pending'
    marker.write_text(directory.name)
    stage = 'backup'
    try:
        compose(LIVE, 'stop', 'api')
        backup(directory)
        stage = 'switch'
        install(candidate)
        start()
        stage = 'health'
        verify(new, baseline)
    except Exception:
        try:
            # 변경된 스키마에 이전 API를 연결하거나 DB 덤프를 자동 복원하지 않는다.
            if stage != 'backup':
                compose(LIVE, 'stop', 'api')
            require(history() == baseline)
            install(directory / 'release.env')
            start()
            verify(old, baseline)
            marker.unlink()
            return stage + ':recovered'
        except Exception:
            return stage + ':blocked'
    marker.unlink()
    return 'deployed'


def rollout(params, temp):
    """중복·역순 실행과 호스트 구성 변경을 쓰기 중단 전에 거부한다."""
    commit = params['Commit']
    order = (int(params['Run']), int(params['Attempt']))
    tag = f'{commit}-{order[0]}-{order[1]}'
    if (STATE / 'pending').exists():
        return 'pending'
    previous = LIVE.read_text()
    match = re.search(r'^# image tag [a-f0-9]{40}-(\d+)-(\d+)$', previous, re.M)
    require(match)
    last = tuple(map(int, match.groups()))
    watermark = STATE / 'order'
    if watermark.exists():
        last = max(last, tuple(json.loads(watermark.read_text())))
    if order <= last:
        return 'stale'
    if params['Mode'] == 'auto':
        watermark.write_text(json.dumps(order))
    if not config_matches(ROOT):
        return 'config'
    if shutil.disk_usage(STATE).free < 2 * 1024**3:
        return 'disk'
    candidate = temp / 'release.env'
    candidate.write_text(f'# commit {commit}\n# image tag {tag}\n'
                         f'WEB_IMAGE={PACKAGES["web"]}\nWEB_SHA256={params["Web"]}\n'
                         f'API_IMAGE={PACKAGES["api"]}\nAPI_SHA256={params["Api"]}\n')
    old = images(LIVE)
    new = images(candidate)
    require(new == {s: pkg + '@sha256:' + params[s.title()] for s, pkg in PACKAGES.items()})
    try:
        compose(candidate, 'pull', 'api', 'web')
        for image in new.values():
            labels = run('docker', 'image', 'inspect', '--format', '{{json .Config.Labels}}', image)
            require(json.loads(labels)['org.opencontainers.image.revision'] == commit)
    except Exception:
        return 'pull'
    if migrations(old['api'], temp) != migrations(new['api'], temp):
        return 'schema'
    if shutil.disk_usage(STATE).free < 2 * 1024**3:
        return 'disk'
    baseline = history()
    verify(old, baseline)
    if params['Mode'] == 'check':
        return 'checked'
    directory = STATE / tag
    directory.mkdir(mode=0o700)
    for path in [LIVE, PROD]:
        saved = directory / path.name
        shutil.copyfile(path, saved)
        require(digest(path) == digest(saved))
    return change(candidate, old, new, baseline, directory)


def main():
    """SSH에서 고정된 매개변수만 받고 동일 EC2의 배포를 직렬화한다."""
    import fcntl
    os.umask(0o077)
    os.environ['HOME'] = '/root'
    params = dict(zip(PARAMETERS, sys.argv[1:], strict=True))
    require(all(re.fullmatch(pattern, params[name]) for name, pattern in PARAMETERS.items()))
    STATE.mkdir(mode=0o700, exist_ok=True)
    with (STATE / 'lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return 'busy'
        with tempfile.TemporaryDirectory(dir=STATE) as temp:
            return rollout(params, Path(temp))


if __name__ == '__main__':
    try:
        status = main()
    except Exception:
        status = 'unknown'
    print(status)
    sys.exit(0 if status in ('deployed', 'checked') else 1)
