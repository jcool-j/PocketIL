import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location('publisher', Path(__file__).with_name('publish-app-latest.py'))
publisher = importlib.util.module_from_spec(spec)
spec.loader.exec_module(publisher)


class PromoteTests(unittest.TestCase):
    def check_flow(self, failure):
        old, new = {'id': 1}, {'id': 2, 'name': 'stage'}
        initial = {1: 'stable', 2: 'stage'}
        names = initial.copy()
        state = {'tag': 'old', 'notes': 'old'}
        def rename(asset, name):
            if name in names.values() and names[asset['id']] != name:
                raise RuntimeError('name conflict')
            names[asset['id']] = name
            if name == 'stable' and asset['id'] == 2 and failure == 'rename':
                raise OSError('ambiguous rename')
        def verify():
            self.assertEqual(state, {'tag': 'old', 'notes': 'old'})
            self.assertEqual(names, {1: 'backup', 2: 'stable'})
            if failure == 'verify':
                raise OSError('bad digest')
        def move_tag(restore):
            state['tag'] = 'old' if restore else 'new'
            if not restore and failure == 'tag':
                raise OSError('ambiguous tag')
        def write_notes():
            self.assertEqual(state['tag'], 'new')
            state['notes'] = 'new'
            if failure == 'notes':
                raise OSError('ambiguous notes')
        def restore_notes():
            state['notes'] = 'old'
        args = ([(old, new, 'stable', 'backup')], rename, verify, move_tag, write_notes, restore_notes)
        if failure:
            with self.assertRaises(OSError):
                publisher.promote(*args)
            self.assertEqual(names, initial)
            self.assertEqual(state, {'tag': 'old', 'notes': 'old'})
        else:
            publisher.promote(*args)
            self.assertEqual(names, {1: 'backup', 2: 'stable'})
            self.assertEqual(state, {'tag': 'new', 'notes': 'new'})

    def test_promote(self):
        self.check_flow(None)

    def test_rollback(self):
        for fail in ('rename', 'verify', 'tag', 'notes'):
            with self.subTest(fail=fail):
                self.check_flow(fail)


if __name__ == '__main__':
    unittest.main()
