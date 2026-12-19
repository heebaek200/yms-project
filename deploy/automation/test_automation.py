"""운영 연결 없이 SSM 문서·배포 순서·실패 복구 계약을 검증한다."""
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
        self.assertEqual(params, {k: [v] for k, v in PARAMS.items()})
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
    def test_retired_main_cannot_send_command(self):
        env = {'GITHUB_REPOSITORY': dispatch.REPO, 'GITHUB_REF': 'refs/heads/main', 'GITHUB_SHA': SHA,
               'GITHUB_RUN_ID': '12', 'DEPLOY_MODE': 'auto', 'PUBLISH_ATTEMPT': '1',
               'INSTANCE_ID': 'i-' + '0' * 17, 'AWS_ROLE_ARN': 'arn:aws:iam::123456789012:role/YmsDeploy',
               'RELEASE_FILE': __file__}
        with patch.dict(os.environ, env), patch.object(dispatch, 'release', return_value={'Web': [WEB], 'Api': [API]}), \
                patch.object(dispatch, 'report'), patch.object(dispatch.subprocess, 'check_output', return_value='new'), \
                patch.object(dispatch, 'urlopen') as oidc, patch.object(dispatch, 'send') as send:
            self.assertEqual(dispatch.main(), 'stale')
            oidc.assert_not_called()
            send.assert_not_called()

    def test_generated_script_and_policy(self):
        docs = console.policies()
        doc = docs[dispatch.DOCUMENT]
        self.assertLess(len(json.dumps(doc).encode()), 64000)
        script = doc['mainSteps'][0]['inputs']['runCommand'][0]
        self.assertNotIn('{{', script)
        compile(script.split('\n', 1)[1].rsplit('\nYMS_PY', 1)[0], '<ssm>', 'exec')
        self.assertEqual(set(doc['parameters']), set(PARAMS))
        self.assertEqual(len(docs['permissions']['Statement'][0]['Resource']), 2)
        self.assertNotIn('AWS-RunShellScript', json.dumps(docs))

    def test_migration_checksum_includes_modified_sql(self):
        def docker(*args):
            if args[1] == 'cp':
                with ZipFile(args[-1], 'w') as jar:
                    jar.writestr('BOOT-INF/classes/db/migration/V1.sql', args[2])
            return args[-1]
        with tempfile.TemporaryDirectory() as tmp, patch.object(app, 'run', side_effect=docker):
            self.assertNotEqual(app.migrations('old', Path(tmp)), app.migrations('new', Path(tmp)))

    def test_ssm_result_does_not_expose_raw_output_or_accept_false_success(self):
        def response(body):
            return SimpleNamespace(returncode=0, stdout=json.dumps(body))
        with patch.object(dispatch, 'aws') as aws, patch.object(dispatch, 'report'), patch.object(dispatch.time, 'sleep'):
            for status, output, expected in [('Failed', 'health:recovered', 'health:recovered'),
                                              ('Failed', 'deployed', 'unknown'), ('Success', 'noise', 'unknown'),
                                              ('Success', 'deployed', 'deployed')]:
                aws.side_effect = [response({'Command': {'CommandId': 'a' * 36}}),
                                   response({'Status': status, 'StandardOutputContent': output, 'ResponseCode': 0})]
                self.assertEqual(dispatch.send('instance', {'Mode': ['auto']}), expected)
        self.assertNotIn('sensitive', dispatch.describe('sensitive'))


if __name__ == '__main__':
    unittest.main()
