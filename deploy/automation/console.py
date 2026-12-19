"""AWS 콘솔에 적용할 YMS 전용 EICE 배포 정책을 생성한다."""
import json
from pathlib import Path
import sys


def policy():
    """터널과 임시 공개 키를 지정한 서버 하나로 제한한다."""
    arn = 'arn:aws:ec2:ap-southeast-2:ACCOUNT_ID:'
    return {'Version': '2012-10-17', 'Statement': [
        {'Effect': 'Allow', 'Action': 'ec2:DescribeInstanceConnectEndpoints', 'Resource': '*',
         'Condition': {'StringEquals': {'aws:RequestedRegion': 'ap-southeast-2'}}},
        {'Effect': 'Allow', 'Action': 'ec2-instance-connect:OpenTunnel',
         'Resource': arn + 'instance-connect-endpoint/EICE_ID',
         'Condition': {'NumericEquals': {'ec2-instance-connect:remotePort': 22},
                       'IpAddress': {'ec2-instance-connect:privateIpAddress': 'PRIVATE_IP/32'},
                       'NumericLessThanEquals': {'ec2-instance-connect:maxTunnelDuration': 1800}}},
        {'Effect': 'Allow', 'Action': 'ec2-instance-connect:SendSSHPublicKey',
         'Resource': arn + 'instance/INSTANCE_ID',
         'Condition': {'StringEquals': {'ec2:osuser': 'ubuntu'}}},
    ]}


if __name__ == '__main__':
    directory = Path(sys.argv[1])
    directory.mkdir(parents=True, exist_ok=True)
    (directory / 'permissions.json').write_text(json.dumps(policy(), indent=2) + '\n')
