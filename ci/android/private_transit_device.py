#!/usr/bin/env python3
"""Run PocketIL's existing transit debug build on an isolated, offline Android device."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile
import tempfile
import time

PACKAGE = 'io.github.jcool_j.pocketil'
TEST_PACKAGE = PACKAGE + '.test'
RUNNER = TEST_PACKAGE + '/' + PACKAGE + '.transit.TransitProbeInstrumentation'
PIN_FILE = 'files/transit-local-test-pin'
STORE = 'files/transit-local-store'


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def checked(argv, **kwargs):
    return subprocess.run(argv, check=True, **kwargs)


def capture(argv):
    return checked(argv, stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout


def verify_pack(folder, pin_file):
    root = folder.resolve(strict=True)
    require(not pin_file.resolve(strict=True).is_relative_to(root), 'Trusted pin must be stored outside the pack')
    raw = pin_file.read_bytes()
    require(re.fullmatch(rb'[a-f0-9]{64}\n?', raw), 'Invalid separately supplied digest')
    pin = raw.strip().decode('ascii')
    manifest = root / 'generation.manifest'
    require(not manifest.is_symlink() and manifest.is_file() and manifest.stat().st_size <= 16384,
            'Missing or unsafe manifest')
    raw = manifest.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == pin, 'Manifest differs from trusted digest')
    lines = raw.decode('ascii').splitlines()
    require(lines[:2] == ['PocketIL-Transit-Pack 1', 'timetable-schema 3'], 'Unsupported manifest')
    require(not (root / 'foot').is_symlink() and (root / 'foot').is_dir(), 'Missing or unsafe foot directory')
    allowed = {'timetable.sqlite', 'fares.pifr', 'geometry.bin'}
    required = allowed | {'foot/' + p for p in ('nodes', 'edges', 'properties', 'location_index', 'geometry',
                                               'edgekv_keys', 'edgekv_vals', 'nodes_ch_foot', 'shortcuts_foot')}
    allowed = required | {'foot/turn_costs'}
    found = {}
    for line in lines[4:]:
        kind, name, size, digest = line.split(' ')
        require(kind == 'file' and name in allowed and name not in found, 'Unexpected manifest entry')
        path = root / name
        require(path.is_file() and not path.is_symlink() and path.stat().st_size == int(size), 'Invalid component')
        h = hashlib.sha256()
        with path.open('rb') as f:
            for block in iter(lambda: f.read(128 * 1024), b''):
                h.update(block)
        require(h.hexdigest() == digest, 'Pack component digest mismatch')
        found[name] = path
    require(required <= found.keys(), 'Missing pack component')
    return pin, {'generation.manifest': manifest, **found}


def assert_offline(call):
    network = call('shell', 'dumpsys', 'connectivity')
    airplane = call('shell', 'settings', 'get', 'global', 'airplane_mode_on').strip()
    require(airplane == b'1' and re.search(rb'^Active default network: none\s*$', network, re.M),
            'Target must be in airplane mode with no active default network; no action taken')


def verify_apk(aapt, apk, package):
    manifest = capture([aapt, 'dump', 'badging', str(apk)]).decode('utf-8','replace')
    require(re.search(r"^package: name='" + re.escape(package) + "'", manifest, re.M), 'Wrong APK package')
    if package == PACKAGE:
        require('application-debuggable' in manifest, 'App APK must be debuggable')


def check_png(data):
    require(data.startswith(b'\x89PNG\r\n\x1a\n') and b'IEND' in data[-16:], 'Invalid or missing screenshot')
    return data


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--adb', required=True, help='Local Android SDK adb path')
    p.add_argument('--aapt', required=True, help='Local Android SDK aapt path')
    p.add_argument('--serial', required=True, help='Explicit local USB or local emulator serial')
    p.add_argument('--app-apk', required=True, type=Path)
    p.add_argument('--test-apk', required=True, type=Path)
    p.add_argument('--output', required=True, type=Path, help='New private evidence directory, outside synced folders')
    p.add_argument('--isolated-target', action='store_true', required=True,
                   help='Confirm this device is authorized for a new disposable test install')
    p.add_argument('--real-pack', type=Path, help='Private, extracted generation directory')
    p.add_argument('--trusted-pin', type=Path, help='Separate locally recorded manifest digest')
    args = p.parse_args()
    require(bool(args.real_pack) == bool(args.trusted_pin), 'Supply both the private pack and the separate digest')
    require(not args.output.exists(), 'Evidence directory must not exist')
    # Do not pick up an external adb server, even if one is in the environment.
    for key in ('ADB_SERVER_SOCKET', 'ANDROID_ADB_SERVER_ADDRESS', 'ANDROID_ADB_SERVER_PORT'):
        os.environ.pop(key,None)
    os.umask(0o077)
    base = [args.adb, '-H', '127.0.0.1', '-P', '5037']
    listing = capture([*base,'devices','-l']).decode('utf-8','replace').splitlines()
    match = next((x.split() for x in listing if x.split()[:1] == [args.serial]),None)
    require(match and len(match) >= 2 and match[1] == 'device', 'Explicit target is not available and authorized')
    require(any(x.startswith('usb:') for x in match) or re.fullmatch(r'emulator-[0-9]+',args.serial),
            'Rejecting non-local target: use USB or a local Android emulator')
    if args.real_pack:
        require(any(x.startswith('usb:') for x in match), 'Real data is restricted to a local USB handset in this harness')
        pin, pack = verify_pack(args.real_pack,args.trusted_pin)
    verify_apk(args.aapt,args.app_apk,PACKAGE)
    verify_apk(args.aapt,args.test_apk,TEST_PACKAGE)
    device = [*base,'-s',args.serial]
    def call(*argv):
        return capture([*device,*argv])
    # Avoid replacing a signed install or modifying any existing app data.
    packages = call('shell','pm','list','packages','-u').decode('utf-8','replace').splitlines()
    require(not any('package:' + name in packages for name in (PACKAGE,TEST_PACKAGE)),
            'PocketIL or its test package already exists on target; refusing installation')
    assert_offline(call)
    args.output.mkdir(mode=0o700)
    def save(name, data):
        (args.output / name).write_bytes(data)
    save('apk-sha256.txt', ''.join(f'{hashlib.sha256(apk.read_bytes()).hexdigest()}  {apk.name}\n'
                                    for apk in (args.app_apk,args.test_apk)).encode())
    checked([*device,'install',str(args.app_apk)])
    checked([*device,'install','-t',str(args.test_apk)])
    assert_offline(call)
    result = call('shell','am','instrument','-w',RUNNER)
    save('synthetic-instrumentation.txt',result)
    require(b'TRANSIT_PROBE_OK:' in result and b'TRANSIT_PROBE_FAILED:' not in result, 'Synthetic instrumentation failed')
    assert_offline(call)
    save('synthetic-map.png',check_png(call('exec-out','run-as',PACKAGE,'cat','files/synthetic-transit-result.png')))
    if not args.real_pack:
        print('Synthetic checks captured. Inspect actual pixels before calling the map verified.')
        return
    # Stream a tar made only from the verified allowlisted payload. Device
    # staging is app-private, with no /sdcard copy, and no external host.
    t0 = time.monotonic()
    with tempfile.TemporaryFile() as archive:
        with tarfile.open(fileobj=archive,mode='w|') as tar:
            for name,path in sorted(pack.items()):
                tar.add(path,arcname=name,recursive=False)
        archive.seek(0)
        target = f'{STORE}/gen-{pin}'
        script = f'umask 077; mkdir {STORE} && mkdir {target} && tar -xf - -C {target}'
        checked([*device,'exec-in','run-as',PACKAGE,'sh','-c',"'"+script+"'"],stdin=archive)
    # Active pointer and separate pin written only after extraction succeeded.
    # The app verifies every installed digest before running a query.
    script = f'umask 077; printf %s {pin} > {STORE}/active.tmp && mv {STORE}/active.tmp {STORE}/active && printf %s {pin} > {PIN_FILE}'
    checked([*device,'shell','run-as',PACKAGE,'sh','-c',"'"+script+"'"])
    save('provision.txt',f'USB copy/staging elapsed seconds: {time.monotonic()-t0:.3f}\n'.encode())
    for case in ('covered-cold', 'covered-repeat', 'expired-if-available'):
        assert_offline(call)
        if case == 'covered-cold':
            call('shell','am','force-stop',PACKAGE)
            call('shell','am','start','-W','-n',PACKAGE+'/.MainActivity')
        if case == 'expired-if-available':
            print('Current UI uses the device clock; do not change a personal device clock. Skip this case unless an isolated target already has an expired test date.')
        marker = input(f'{case}: prepare the same test origin/destination and press Enter before tapping Transit, or type skip: ')
        if marker == 'skip':
            continue
        start = time.monotonic()
        input('Tap Transit now. Press Enter when the itinerary becomes visible (includes human reaction time). ')
        elapsed = time.monotonic() - start
        assert_offline(call)
        save(case+'.png',check_png(call('exec-out','screencap','-p')))
        save(case+'-post-meminfo.txt',call('shell','dumpsys','meminfo',PACKAGE))
        save(case+'-timing.txt',f'Manual elapsed seconds, includes human input/reaction: {elapsed:.3f}\n'.encode())
    print('Private evidence captured locally. Inspect screenshots and read metric limitations before reporting.')


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, subprocess.CalledProcessError, OSError) as error:
        print(f'Private test stopped: {error}',file=sys.stderr)
        sys.exit(1)
