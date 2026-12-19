"""운영 연결 없이 EICE 연결·배포 순서·실패 복구 계약을 검증한다."""
import json
import os
from pathlib import Path
from types import SimpleNamespace
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import console
import dispatch
import rollout as app

SHA = 'a' * 40
WEB = 'b' * 64
API = 'c' * 64
PARAMS = dict(Commit=SHA, Run='12', Attempt='1', Mode='auto', Web=WEB, Api=API)
NEW = {'api': app.PACKAGES['api'] + '@sha256:' + API, 'web': app.PACKAGES['web'] + '@sha256:' + WEB}
OLD = {key: value.split('@')[0] + '@sha256:' + '0' * 64 for key, value in NEW.items()}


class RolloutTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = root = Path(temp.name)
        self.live = root / 'release.env'
        self.old = '# image tag ' + '0' * 40 + '-10-1\n'
        self.live.write_text(self.old)
        (root / 'prod.env').write_text('fixture')
        self.temp = root / 'incoming'
        self.temp.mkdir()
        self.enterContext(patch.multiple(app, ROOT=Path(__file__).resolve().parents[1], CONFIG=root,
                                         STATE=root, LIVE=self.live, PROD=root / 'prod.env'))
        self.enterContext(patch.object(app.shutil, 'disk_usage', return_value=SimpleNamespace(free=4 * 1024**3)))
        for name in ['run', 'compose', 'backup', 'start', 'history', 'migrations', 'verify', 'images']:
            mock = self.enterContext(patch.object(app, name))
            setattr(self, name, mock)
        self.run.return_value = json.dumps({'org.opencontainers.image.revision': SHA})
        self.images.side_effect = lambda path: OLD if path == self.live else NEW
        self.history.return_value = 'baseline'
        self.migrations.return_value = ['V1']
        if not hasattr(os, 'fchown'):
            self.enterContext(patch.object(os, 'fchown', create=True))

    def deploy(self, **overrides):
        return app.rollout({**PARAMS, **overrides}, self.temp)

    def test_check_does_not_stop_or_replace(self):
        self.assertEqual(self.deploy(Mode='check'), 'checked')
        self.compose.assert_called_once_with(self.temp / 'release.env', 'pull', 'api', 'web')
        self.assertEqual(self.live.read_text(), self.old)
        self.backup.assert_not_called()
        self.assertFalse((self.root / 'order').exists())

    def test_auto_preserves_snapshot_and_rejects_replay(self):
        self.assertEqual(self.deploy(), 'deployed')
        directory = self.root / (SHA + '-12-1')
        self.assertEqual((directory / 'release.env').read_text(), self.old)
        self.assertEqual((directory / 'prod.env').read_text(), 'fixture')
        self.backup.assert_called_once_with(directory)
        self.verify.assert_called_with(NEW, 'baseline')
        params = dispatch.release(self.live.read_text(), SHA, '12', '1', 'auto')
        self.assertEqual(params, PARAMS)
        for text in [self.live.read_text() + 'EXTRA=1', self.live.read_text().replace(SHA, '1' * 40)]:
            with self.assertRaises(ValueError):
                dispatch.release(text, SHA, '12', '1', 'auto')
        self.assertEqual(self.deploy(), 'stale')
        self.assertEqual(self.deploy(Run='11'), 'stale')
        self.start.assert_called_once()

    def test_schema_change_blocks_before_stop(self):
        self.migrations.side_effect = [['V1'], ['V1', 'V2']]
        self.assertEqual(self.deploy(), 'schema')
        self.compose.assert_called_once()
        self.backup.assert_not_called()
        self.assertEqual(self.live.read_text(), self.old)

    def test_wrong_revision(self):
        self.run.return_value = '{}'
        self.assertEqual(self.deploy(), 'pull')
        self.start.assert_not_called()

    def test_new_images_must_leave_backup_space(self):
        app.shutil.disk_usage.side_effect = [SimpleNamespace(free=4 * 1024**3), SimpleNamespace(free=1024**3)]
        self.assertEqual(self.deploy(), 'disk')
        self.backup.assert_not_called()
        self.compose.assert_called_once()

    def test_host_drift_blocks_download(self):
        with patch.object(app, 'FILES', {'compose.yaml': 'changed'}):
            self.assertEqual(self.deploy(), 'config')
        self.compose.assert_not_called()

    def test_legacy_crlf_compose_passes_check_without_rewriting_host(self):
        compose = self.root / 'compose.yaml'
        legacy = (app.ROOT / 'compose.yaml').read_bytes().replace(b'\r\n', b'\n').replace(b'\n', b'\r\n')
        compose.write_bytes(legacy)
        (self.root / 'backup.sh').write_bytes((app.ROOT / 'backup.sh').read_bytes())
        with patch.object(app, 'ROOT', self.root):
            self.assertEqual(self.deploy(Mode='check'), 'checked')
        self.assertEqual(compose.read_bytes(), legacy)
        self.compose.assert_called_once_with(self.temp / 'release.env', 'pull', 'api', 'web')
        self.backup.assert_not_called()

    def test_content_change_or_crlf_script_blocks_before_pull(self):
        original = (app.ROOT / 'compose.yaml').read_bytes().replace(b'\r\n', b'\n')
        script = (app.ROOT / 'backup.sh').read_bytes()
        for compose, backup in [(original.replace(b'\n', b'\r\n') + b'# changed\r\n', script),
                                (original.replace(b'\n', b'\r', 1), script),
                                (original, script.replace(b'\n', b'\r\n'))]:
            with self.subTest(size=(len(compose), len(backup))), patch.object(app, 'ROOT', self.root):
                (self.root / 'compose.yaml').write_bytes(compose)
                (self.root / 'backup.sh').write_bytes(backup)
                self.assertEqual(self.deploy(Mode='check'), 'config')
        self.compose.assert_not_called()
        self.backup.assert_not_called()

    def test_dump_failure_recovers_only_old_images(self):
        self.backup.side_effect = OSError()
        self.assertEqual(self.deploy(), 'backup:recovered')
        self.assertEqual(self.live.read_text(), self.old)
        self.verify.assert_called_with(OLD, 'baseline')
        self.start.assert_called_once()

    def test_health_failure_rolls_back_without_success(self):
        self.verify.side_effect = [None, ValueError(), None]
        self.assertEqual(self.deploy(), 'health:recovered')
        self.assertEqual(self.live.read_text(), self.old)
        self.assertEqual(self.start.call_count, 2)
        self.assertFalse((self.root / 'pending').exists())

    def test_unexpected_schema_blocks_recovery_and_next_release(self):
        self.start.side_effect = OSError()
        self.history.side_effect = ['baseline', 'new']
        self.assertEqual(self.deploy(), 'switch:blocked')
        self.assertEqual(self.deploy(Run='13'), 'pending')
        self.start.assert_called_once()

    def test_failed_recovery_preserves_marker(self):
        self.start.side_effect = OSError()
        self.assertEqual(self.deploy(), 'switch:blocked')
        self.assertTrue((self.root / 'pending').exists())
        self.assertEqual(self.start.call_count, 2)


class ContractTest(unittest.TestCase):
    def test_runner_checks_crlf_compose_before_ssh(self):
        env = dict(GITHUB_REPOSITORY=dispatch.REPO, GITHUB_REF='refs/heads/main', GITHUB_SHA=SHA,
                   GITHUB_RUN_ID='12', DEPLOY_MODE='auto', PUBLISH_ATTEMPT='1', RELEASE_FILE=__file__)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            compose = root / 'compose.yaml'
            source = Path(__file__).resolve().parents[1]
            content = (source / 'compose.yaml').read_bytes().replace(b'\r\n', b'\n')
            compose.write_bytes(content.replace(b'\n', b'\r\n'))
            (root / 'backup.sh').write_bytes((source / 'backup.sh').read_bytes())
            with patch.dict(os.environ, env), patch.object(dispatch, '__file__', root / 'automation/dispatch.py'), \
                    patch.object(dispatch, 'release', return_value=PARAMS), patch.object(dispatch, 'report'), \
                    patch.object(dispatch.subprocess, 'check_output', return_value=SHA), \
                    patch.object(dispatch, 'send', return_value='busy') as send:
                self.assertEqual(dispatch.main(), 'busy')
                compose.write_bytes(compose.read_bytes() + b' ')
                self.assertEqual(dispatch.main(), 'config')
                send.assert_called_once()

    def test_retired_main_cannot_send_command(self):
        env = {'GITHUB_REPOSITORY': dispatch.REPO, 'GITHUB_REF': 'refs/heads/main', 'GITHUB_SHA': SHA,
               'GITHUB_RUN_ID': '12', 'DEPLOY_MODE': 'auto', 'PUBLISH_ATTEMPT': '1',
               'INSTANCE_ID': 'i-' + '0' * 17, 'AWS_ROLE_ARN': 'arn:aws:iam::123456789012:role/YmsDeploy',
               'RELEASE_FILE': __file__}
        with patch.dict(os.environ, env), patch.object(dispatch, 'release', return_value=PARAMS), \
                patch.object(dispatch, 'report'), patch.object(dispatch.subprocess, 'check_output', return_value='new'), \
                patch.object(dispatch, 'send') as send:
            self.assertEqual(dispatch.main(), 'stale')
            send.assert_not_called()

    def test_policy_restricts_destination_port_and_user(self):
        lookup, tunnel, key = console.policy()['Statement']
        self.assertEqual(lookup['Action'], 'ec2:DescribeInstanceConnectEndpoints')
        self.assertEqual(lookup['Condition']['StringEquals']['aws:RequestedRegion'], dispatch.REGION)
        self.assertTrue(tunnel['Resource'].endswith(':instance-connect-endpoint/EICE_ID'))
        self.assertEqual(tunnel['Condition']['IpAddress']['ec2-instance-connect:privateIpAddress'], 'PRIVATE_IP/32')
        self.assertEqual(tunnel['Condition']['NumericEquals']['ec2-instance-connect:remotePort'], 22)
        self.assertEqual(tunnel['Condition']['NumericLessThanEquals']['ec2-instance-connect:maxTunnelDuration'], 1800)
        self.assertTrue(key['Resource'].endswith(':instance/INSTANCE_ID'))
        self.assertEqual(key['Condition']['StringEquals']['ec2:osuser'], 'ubuntu')

    def test_migration_checksum_includes_modified_sql(self):
        def docker(*args):
            if args[1] == 'cp':
                with ZipFile(args[-1], 'w') as jar:
                    jar.writestr('BOOT-INF/classes/db/migration/V1.sql', args[2])
            return args[-1]
        with tempfile.TemporaryDirectory() as tmp, patch.object(app, 'run', side_effect=docker):
            self.assertNotEqual(app.migrations('old', Path(tmp)), app.migrations('new', Path(tmp)))


class TunnelTest(unittest.TestCase):
    env = dict(INSTANCE_ID='i-' + 'a' * 17, EICE_ID='eice-' + 'b' * 17, PRIVATE_IP='172.31.1.2',
               SSH_HOST_KEY='ssh-ed25519 ' + 'A' * 68)
    registered = SimpleNamespace(returncode=0, stdout=b'{"Success":true}')

    def test_pinned_host_and_ordered_arguments(self):
        def invoke(args, **kwargs):
            if args[0] == 'ssh':
                hosts = Path(next(arg.split('=', 1)[1] for arg in args if str(arg).startswith('UserKnownHostsFile=')))
                self.assertEqual(hosts.read_text(), 'yms-production ' + self.env['SSH_HOST_KEY'] + '\n')
                self.assertIn('StrictHostKeyChecking=yes', args)
                self.assertIn('HostKeyAlias=yms-production', args)
                self.assertIn('ProxyCommand=aws ec2-instance-connect open-tunnel --region ap-southeast-2 '
                              '--instance-connect-endpoint-id ' + self.env['EICE_ID'] +
                              ' --private-ip-address 172.31.1.2 --remote-port 22 --max-tunnel-duration 1800', args)
                self.assertEqual(args[-2], 'ubuntu@172.31.1.2')
                self.assertEqual(args[-1].split()[-6:], [SHA, WEB, API, '12', '1', 'check'])
                self.assertEqual(kwargs['input'], Path(app.__file__).read_bytes())
                return SimpleNamespace(returncode=0, stdout=b'checked\n')
            if args[0] == 'aws':
                self.assertIn('send-ssh-public-key', args)
                self.assertIn(self.env['INSTANCE_ID'], args)
                self.assertIn('ubuntu', args)
            return self.registered
        with patch.object(dispatch.subprocess, 'run', side_effect=invoke) as run:
            self.assertEqual(dispatch.send(self.env, dict(PARAMS, Mode='check')), 'checked')
            self.assertEqual(run.call_count, 3)
            self.assertFalse(Path(run.call_args_list[0].args[0][-1]).parent.exists())

    def test_invalid_target_or_arguments_blocked_before_key_registration(self):
        with patch.object(dispatch.subprocess, 'run') as run:
            for field, value in [('EICE_ID', 'eice-123;exit'), ('PRIVATE_IP', '8.8.8.8'),
                                 ('SSH_HOST_KEY', self.env['SSH_HOST_KEY'] + '\nextra')]:
                with self.assertRaises(ValueError):
                    dispatch.send(dict(self.env, **{field: value}), PARAMS)
            with self.assertRaises(ValueError):
                dispatch.send(self.env, dict(PARAMS, Run='12;exit'))
            run.assert_not_called()

    def test_key_rejection_never_opens_tunnel(self):
        with patch.object(dispatch.subprocess, 'run', side_effect=[
                None, SimpleNamespace(returncode=0, stdout=b'{"Success":false}')]) as run:
            self.assertEqual(dispatch.send(self.env, PARAMS), 'key')
            self.assertEqual(run.call_count, 2)

    def test_no_retry_or_false_success_after_dispatch(self):
        for code, value, expected in [(0, 'checked', 'unknown'), (1, 'deployed', 'unknown'),
                                      (1, 'health:recovered', 'health:recovered'), (1, 'sensitive', 'unknown'),
                                      (255, 'deployed', 'ssh'), (0, 'deployed', 'deployed'), (0, 'noise', 'unknown')]:
            with patch.object(dispatch.subprocess, 'run', side_effect=[
                    None, self.registered, SimpleNamespace(returncode=code, stdout=value.encode())]) as run:
                self.assertEqual(dispatch.send(self.env, PARAMS), expected)
                self.assertEqual(run.call_count, 3)
        with patch.object(dispatch.subprocess, 'run', side_effect=[
                None, self.registered, dispatch.subprocess.TimeoutExpired('ssh', 1650)]) as run:
            self.assertEqual(dispatch.send(self.env, PARAMS), 'unknown')
            self.assertEqual(run.call_count, 3)


if __name__ == '__main__':
    unittest.main()
