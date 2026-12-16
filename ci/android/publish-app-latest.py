#!/usr/bin/env python3
"""Replace the three stable signed downloads. Keep their old assets until commit."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

NAMES = tuple(f'app-{abi}-release.apk' for abi in ('arm64-v8a', 'armeabi-v7a', 'universal'))
TAG = 'app-latest'


def run(*cmd, **kwargs):
    return subprocess.run(cmd, check=True, **kwargs)


def digest(path):
    with open(path, 'rb') as f:
        return 'sha256:' + hashlib.file_digest(f, 'sha256').hexdigest()


def promote(moves, rename, verify, move_tag, write_notes, restore_notes):
    """Journal attempted operations so ambiguous API responses can also roll back."""
    journal = []
    tag_started = notes_started = False
    try:
        for old, staged, stable, backup in moves:
            journal.append((old, stable))
            rename(old, backup)
            journal.append((staged, staged['name']))
            rename(staged, stable)
        verify()
        tag_started = True
        move_tag(False)
        notes_started = True
        write_notes()
    except BaseException:
        failures = []
        if notes_started:
            try:
                restore_notes()
            except Exception:
                failures.append('notes')
        if tag_started:
            try:
                move_tag(True)
            except Exception:
                failures.append('tag')
        for asset, original in reversed(journal):
            try:
                rename(asset, original)
            except Exception:
                failures.append(str(asset['id']))
        if failures:
            raise RuntimeError('Rollback incomplete: ' + ', '.join(failures))
        raise


def main():
    repo, sha, folder = sys.argv[1:]
    if not re.fullmatch(r'[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+', repo) or not re.fullmatch(r'[0-9a-f]{40}', sha):
        raise ValueError('Invalid repository or source SHA')
    gradle = Path('app/build.gradle.kts').read_text()
    version, = re.findall(r'versionName\s*=\s*"([0-9.]+)"', gradle)
    code, = re.findall(r'versionCode\s*=\s*([0-9]+)', gradle)
    base = f'repos/{repo}/releases'
    prefix = 'not-for-install-' + os.environ['GITHUB_RUN_ID'] + '-' + os.environ['GITHUB_RUN_ATTEMPT'] + '-'

    def api(path, *args):
        return json.loads(run('gh', 'api', path, *args, stdout=subprocess.PIPE, text=True).stdout)

    release = api(f'{base}/tags/{TAG}')
    if release.get('draft') or release.get('immutable'):
        raise RuntimeError('Expected existing mutable app-latest release')
    rid = release['id']
    old_body = release.get('body') or ''
    if not re.fullmatch(r'[0-9]+-[0-9]+', os.environ['GITHUB_RUN_ID'] + '-' + os.environ['GITHUB_RUN_ATTEMPT']):
        raise RuntimeError('Unexpected workflow run identifiers')
    def verify_main():
        live = run('git', 'ls-remote', '--refs', 'origin', 'refs/heads/main',
                   stdout=subprocess.PIPE, text=True).stdout.split()
        if live != [sha, 'refs/heads/main']:
            raise RuntimeError('A newer main push superseded this publication')
    verify_main()
    ref = 'refs/tags/' + TAG
    old_ref, = run('git', 'ls-remote', '--refs', 'origin', ref, stdout=subprocess.PIPE,
                   text=True).stdout.splitlines()
    old_sha, location = old_ref.split()
    if location != ref or not re.fullmatch(r'[0-9a-f]{40}', old_sha):
        raise RuntimeError('Unexpected existing tag')

    def assets():
        return {a['name']: a for a in api(f'{base}/{rid}/assets?per_page=100')}

    def rename(asset, name):
        path = f'{base}/assets/{asset["id"]}'
        if api(path)['name'] != name:
            changed = api(path, '-X', 'PATCH', '-f', 'name=' + name)
            if changed['name'] != name:
                raise RuntimeError('Asset rename not confirmed')

    def delete(asset):
        run('gh', 'api', '-X', 'DELETE', f'{base}/assets/{asset["id"]}', stdout=subprocess.DEVNULL)

    def verify_asset(asset, path, tmp):
        if asset['state'] != 'uploaded' or asset['size'] != path.stat().st_size or asset.get('digest') != digest(path):
            raise RuntimeError('Asset metadata mismatch: ' + asset['name'])
        url = f'https://github.com/{repo}/releases/download/{TAG}/{asset["name"]}'
        run('curl', '--fail', '--silent', '--show-error', '--location', '--retry', '2',
            '--proto', '=https', '--proto-redir', '=https', '--max-time', '150', '--output', str(tmp), url)
        if digest(tmp) != digest(path):
            raise RuntimeError('Public download digest mismatch: ' + asset['name'])

    def move_tag(restore):
        wanted, expected = (old_sha, sha) if restore else (sha, old_sha)
        live = run('git', 'ls-remote', '--refs', 'origin', ref, stdout=subprocess.PIPE,
                   text=True).stdout.split()[0]
        if live == wanted:
            return
        if live != expected:
            raise RuntimeError('Tag changed independently; will not overwrite')
        # The checkout may be shallow; fetch the old tagged object before restoring.
        if restore:
            run('git', 'fetch', '--no-tags', 'origin', old_sha)
        run('git', 'push', f'--force-with-lease={ref}:{expected}', 'origin', f'{wanted}:{ref}')

    def write_notes(body):
        current = api(f'{base}/{rid}', '-X', 'PATCH', '-f', 'body=' + body)
        if current.get('body') != body:
            raise RuntimeError('Release notes update not confirmed')

    with tempfile.TemporaryDirectory() as directory:
        working = Path(directory)
        current = assets()
        if any(re.fullmatch(r'not-for-install-[0-9]+-[0-9]+-backup-[0-2]\.pending', name) for name in current):
            raise RuntimeError('Unresolved backup assets from an earlier run; review before publishing')
        moves = []
        try:
            for i, name in enumerate(NAMES):
                old = current[name]
                if old['state'] != 'uploaded' or not old.get('digest'):
                    raise RuntimeError('Existing signed download is not safe to rotate: ' + name)
                old_copy = working / f'old-{i}.apk'
                run('gh', 'release', 'download', TAG, '-R', repo, '--pattern', name,
                    '-O', str(old_copy))
                if digest(old_copy) != old['digest']:
                    raise RuntimeError('Existing download could not be verified: ' + name)
                path = Path(folder) / name
                staged_path = working / f'{prefix}staged-{i}.pending'
                shutil.copyfile(path, staged_path)
                run('gh', 'release', 'upload', TAG, '-R', repo, str(staged_path))
                item = assets()[staged_path.name]
                verify_asset(item, path, working / 'verify.apk')
                moves.append((old, item, name, f'{prefix}backup-{i}.pending'))

            def verify():
                confirmed = assets()
                for _old, item, name, _backup in moves:
                    if confirmed[name]['id'] != item['id']:
                        raise RuntimeError('Stable download points to unexpected asset: ' + name)
                    verify_asset(confirmed[name], Path(folder) / name, working / 'verify.apk')

            verify_main()
            promote(moves, rename, verify, move_tag,
                    lambda: write_notes(f'versionName={version} (build {sha[:7]}). versionCode={code} '
                                        'להתקנה בחרו באחד משלושת קובצי release.apk החתומים. '
                                        'קובצי debug ו-unsigned שנותרו כאן הם מגרסאות קודמות. '
                                        'נתוני האופליין מופצים בגרסאות data-*.'),
                    lambda: write_notes(old_body))
        except BaseException:
            # Never delete an asset holding a working stable name, including
            # if rollback could not finish. Backup records remain recoverable.
            for name, item in assets().items():
                if name.startswith(prefix + 'staged-'):
                    delete(item)
            raise
        for old, _item, _name, backup in moves:
            try:
                if assets().get(backup, {}).get('id') == old['id']:
                    delete(old)
            except Exception:
                print(f'::warning::Backup cleanup failed: {backup}', file=sys.stderr)


if __name__ == '__main__':
    main()
