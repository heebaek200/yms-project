"""웹 콘솔에 붙여 넣을 전용 SSM 문서와 IAM 정책을 생성한다."""
import json
from pathlib import Path
import sys
from rollout import PARAMETERS
from dispatch import DOCUMENT, REGION


def document():
    """배포 프로그램은 문서 버전에 고정하고 가변 입력은 환경 변수로만 받는다."""
    script = Path(__file__).with_name('rollout.py').read_text(encoding='utf-8')
    # Docker의 Go 템플릿 구분자가 SSM 매개변수 구문으로 해석되지 않게 한다.
    script = script.replace('{{', r'\x7b\x7b').replace('}}', r'\x7d\x7d')
    return {
        'schemaVersion': '2.2', 'description': 'YMS production release v1',
        'parameters': {name: {'type': 'String', 'interpolationType': 'ENV_VAR',
                              'allowedPattern': '^(' + pattern + ')$'} for name, pattern in PARAMETERS.items()},
        'mainSteps': [{'action': 'aws:runShellScript', 'name': 'release',
                       'inputs': {'timeoutSeconds': '1440',
                                  'runCommand': ["exec /usr/bin/python3 -I - <<'YMS_PY'\n" + script + '\nYMS_PY']}}],
    }


def policies():
    """현재 저장소의 불변 ID와 main 브랜치로 역할 신뢰를 제한한다."""
    provider = 'token.actions.githubusercontent.com'
    account = 'ACCOUNT_ID'
    return {
        DOCUMENT: document(),
        'trust': {'Version': '2012-10-17', 'Statement': [{
            'Effect': 'Allow', 'Principal': {'Federated': f'arn:aws:iam::{account}:oidc-provider/{provider}'},
            'Action': 'sts:AssumeRoleWithWebIdentity', 'Condition': {'StringEquals': {
                provider + ':aud': 'sts.amazonaws.com',
                provider + ':sub': 'repo:heebaek200@309934709/yms-project@1330289269:ref:refs/heads/main',
            }}}]},
        'permissions': {'Version': '2012-10-17', 'Statement': [
            {'Effect': 'Allow', 'Action': 'ssm:SendCommand', 'Resource': [
                f'arn:aws:ssm:{REGION}:{account}:document/{DOCUMENT}',
                f'arn:aws:ec2:{REGION}:{account}:instance/INSTANCE_ID']},
            {'Effect': 'Allow', 'Action': 'ssm:GetCommandInvocation', 'Resource': '*',
             'Condition': {'StringEquals': {'aws:RequestedRegion': REGION}}}]},
    }


if __name__ == '__main__':
    directory = Path(sys.argv[1])
    directory.mkdir(parents=True, exist_ok=True)
    for key, body in policies().items():
        (directory / (key + '.json')).write_text(json.dumps(body, indent=2, ensure_ascii=False), encoding='utf-8')
