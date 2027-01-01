import contextlib
import io
import json
from pathlib import Path
import sys
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))
import sm_runtime_gate as gate  # noqa: E402


def complete_fixture():
    """Synthetic policy fixture only; none of these runtime facts are observed."""
    capabilities = {}
    for name, allowed, _ in gate.REQUIRED:
        evidence = 'static' if (name == 'binary_source_verified' or name == 'elf_closure') else 'runtime'
        capabilities[name] = {'state': 'pass', 'evidence': evidence}
    return capabilities


class RuntimeGate(unittest.TestCase):
    def test_complete_synthetic_capability_fixture_allows(self):
        result = gate.evaluate(complete_fixture())
        self.assertEqual(result['decision'], 'ALLOW')
        self.assertTrue(result['allow_launch'])
        self.assertEqual(result['accepted'], result['requirements'])
        self.assertEqual(result['blockers'], [])

    def test_static_trial_and_synthetic_cannot_fill_runtime_only_slots(self):
        capabilities = complete_fixture()
        capabilities['linker_config_accepted'] = {'state': 'pass', 'evidence': 'trial'}
        capabilities['dev_kmsg_ready'] = {'state': 'pass', 'evidence': 'synthetic'}
        capabilities['selinux_policy_ready'] = {'state': 'pass', 'evidence': 'static'}
        result = gate.evaluate(capabilities)
        self.assertEqual(result['decision'], 'DENY')
        blocked = {item['name']: item['reason'] for item in result['blockers']}
        self.assertEqual(set(blocked), {'linker_config_accepted', 'dev_kmsg_ready', 'selinux_policy_ready'})
        self.assertIn('insufficient', blocked['linker_config_accepted'])
        self.assertIn('insufficient', blocked['dev_kmsg_ready'])
        self.assertIn('insufficient', blocked['selinux_policy_ready'])

    def test_dated_repository_baseline_denies_launch_with_exact_blockers(self):
        result = gate.evaluate(gate.REPOSITORY_BASELINE)
        self.assertEqual(result['decision'], 'DENY')
        self.assertEqual(result['accepted'], 1)
        accepted = [item['name'] for item in result['checks'] if item['accepted']]
        self.assertEqual(accepted, ['elf_closure'])
        blocked = [item['name'] for item in result['blockers']]
        self.assertEqual(blocked, [
            'binary_source_verified', 'linker_config_accepted', 'dev_binder_ready',
            'dev_kmsg_ready', 'property_service_ready', 'service_identity_ready',
            'selinux_policy_ready', 'launch_harness_ready',
        ])
        linker = next(item for item in result['checks'] if item['name'] == 'linker_config_accepted')
        self.assertEqual((linker['state'], linker['evidence']), ('not_run', 'trial'))
        self.assertFalse(linker['accepted'])
        self.assertIn('state is not_run', linker['reason'])

    def test_missing_and_invalid_records_fail_closed(self):
        result = gate.evaluate({})
        self.assertEqual(result['decision'], 'DENY')
        self.assertEqual(len(result['blockers']), len(gate.REQUIRED))
        capabilities = complete_fixture()
        capabilities['dev_binder_ready'] = {'state': 'pass', 'evidence': 'unknown'}
        capabilities['property_service_ready'] = {'state': 'pass', 'evidence': 'none'}
        result = gate.evaluate(capabilities)
        self.assertEqual(result['decision'], 'DENY')
        self.assertEqual({item['name'] for item in result['blockers']},
                         {'dev_binder_ready', 'property_service_ready'})

    def test_cli_exit_codes_and_stdin_only(self):
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            code = gate.main(['--repository-baseline'])
        self.assertEqual(code, 1)
        self.assertIn('Decision: DENY', stdout.getvalue())
        self.assertIn('do not treat static/synthetic/trial evidence as runtime', stdout.getvalue())

        payload = json.dumps({'capabilities': complete_fixture()})
        stdout = io.StringIO()
        with mock.patch.object(sys, 'stdin', io.StringIO(payload)), contextlib.redirect_stdout(stdout):
            code = gate.main(['--input', '-'])
        self.assertEqual(code, 0)
        self.assertIn('Decision: ALLOW', stdout.getvalue())

        with mock.patch.object(sys, 'stdin', io.StringIO('{"capabilities": 1}')), \
             contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(gate.main(['--input', '-']), 2)
        bad = json.dumps({'capabilities': {'elf_closure': {'state': 'pass', 'evidence': 'none'}}})
        with mock.patch.object(sys, 'stdin', io.StringIO(bad)), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(gate.main(['--input', '-']), 1)


if __name__ == '__main__':
    unittest.main()
