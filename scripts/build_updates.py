#!/usr/bin/env python3
"""Build signed, offline ZIPs for the release dashboard. Never upload or generate private keys."""
import argparse
import base64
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

from release_plugin import openssl, package_jar, sign_artifact, update_pass_args

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / 'app/build'
BACK_HANDLER = b'Landroidx/activity/compose/BackHandlerKt;'
BACK_HANDLER_TYPE = b'(ZLkotlin/jvm/functions/Function0;Landroidx/compose/runtime/Composer;II)V'


def has_back_handler(lines):
    # A reference to the class, or its synthetic lambda, is not a callable definition.
    in_class = method = False
    for line in lines:
        label, _, value = line.strip().partition(b':')
        label, value = label.rstrip(), value.strip().strip(b"'")
        if label == b'Class descriptor':
            in_class, method = value == BACK_HANDLER, False
        elif in_class and label == b'name':
            method = value == b'BackHandler'
        elif method and label == b'type' and value == BACK_HANDLER_TYPE:
            return True
    return False


def verify_settings_abi(apk, tools, temp):
    # R8 cannot see calls made only from independently compiled DEX plugins.
    dump = tools / ('dexdump.exe' if os.name == 'nt' else 'dexdump')
    with zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            if not re.fullmatch(r'classes\d*\.dex', name):
                continue
            dex = archive.read(name)
            if BACK_HANDLER not in dex:
                continue
            # Windows dexdump cannot reliably mmap compressed entries inside an APK.
            path = temp / 'settings-abi.dex'
            path.write_bytes(dex)
            with tempfile.TemporaryFile() as output:
                subprocess.run([str(dump), '-e', '-n', str(path)], stdout=output, check=True, env=build_environment())
                output.seek(0)
                if has_back_handler(output):
                    return
    raise ValueError('Host APK lacks BackHandlerKt.BackHandler required by the settings JAR; check R8 rules')


def build_environment():
    # Gradle also spawns third-party build tools; only signing processes need passwords.
    excluded = {'SUN_UPDATE_PASS', 'SUN_STORE_PASS', 'SUN_KEY_PASS', 'SUN_UPLOAD_TOKEN'}
    return {k: v for k, v in os.environ.items() if k.upper() not in excluded}


def bundle(artifact, signature, output):
    if artifact.stat().st_size > 256 * 1024 * 1024:
        raise ValueError('Update exceeds the 256 MiB limit')
    output.mkdir(parents=True, exist_ok=True)
    dest = output / (artifact.name + '.zip')
    with zipfile.ZipFile(dest, 'x', compression=zipfile.ZIP_STORED) as archive:
        archive.write(artifact, artifact.name)
        archive.writestr(artifact.name + '.sig', signature)
    print('Upload:', dest)
    return dest


def build_apk(args, folder):
    variant = 'debug' if args.debug else 'release'
    directory = BUILD / 'outputs/apk' / variant
    metadata = json.loads((directory / 'output-metadata.json').read_text(encoding='utf8'))
    element, = metadata['elements']
    if element['versionCode'] != args.apk_version or metadata['applicationId'] != 'com.coc.suncode':
        raise ValueError('Unexpected Android package or version')
    source = directory / element['outputFile']
    artifact = folder / f'sun_{args.apk_version}.apk'
    sdk = Path(os.environ.get('ANDROID_HOME') or os.environ['ANDROID_SDK_ROOT'])
    signer = sdk / 'build-tools/36.0.0/lib/apksigner.jar'
    tool = ['java', '-jar', str(signer)]
    if args.debug:
        # Only the debug variant is already signed by Gradle.
        shutil.copyfile(source, artifact)
    else:
        verify_settings_abi(source, signer.parent.parent, folder)
        command = tool + ['sign', '--ks', str(args.keystore), '--ks-key-alias', args.alias]
        for option, variable in [('--ks-pass', 'SUN_STORE_PASS'), ('--key-pass', 'SUN_KEY_PASS')]:
            if os.getenv(variable):
                command += [option, 'env:' + variable]
        subprocess.run(command + ['--out', str(artifact), str(source)], check=True)
    subprocess.run(tool + ['verify', '--print-certs', str(artifact)], check=True)
    return artifact, sign_artifact(artifact, args.key)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('kind', choices=['jar', 'apk', 'all'])
    parser.add_argument('--key', type=Path, required=True, help='RSA update signing key (PEM)')
    parser.add_argument('--jar-version', type=int, default=int(time.time()) - 1770000000)
    parser.add_argument('--apk-version', type=int, help='New Android versionCode')
    parser.add_argument('--keystore', type=Path, help='Original Android signing keystore')
    parser.add_argument('--alias', help='Android signing key alias')
    parser.add_argument('--debug', action='store_true', help='Only for devices running the same debug certificate')
    parser.add_argument('--output', type=Path, default=BUILD / 'updates')
    args = parser.parse_args()
    if not args.key.is_file() or not 0 < args.jar_version < 10**15:
        parser.error('Provide an existing PEM key and a valid JAR version')
    if args.kind != 'jar':
        if not args.apk_version or not 0 < args.apk_version <= 2100000000:
            parser.error('APK requires --apk-version (1..2100000000)')
        if not args.debug and not (args.keystore and args.keystore.is_file() and args.alias):
            parser.error('APK requires --keystore and --alias, or explicitly --debug')
        if not os.getenv('ANDROID_HOME') and not os.getenv('ANDROID_SDK_ROOT'):
            parser.error('Set ANDROID_HOME or ANDROID_SDK_ROOT')
    public = subprocess.check_output([openssl(), 'rsa', '-in', str(args.key), *update_pass_args(), '-pubout', '-outform', 'DER'])
    public64 = base64.b64encode(public).decode('ascii')
    if len(public) < 270:
        parser.error('Use a 2048-bit or larger RSA key')
    print('PLUGIN_PUBLIC_KEY=' + public64, flush=True)
    wrapper = ROOT / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
    command = [str(wrapper), ':app:validateUploadJarGuard', '-Ppython=' + sys.executable, '-PupdatePublicKey=' + public64]
    if args.kind != 'apk':
        command.append(':app:buildJar')
    if args.kind != 'jar':
        command += [':app:assembleDebug' if args.debug else ':app:assembleRelease', f'-PhostVersionCode={args.apk_version}']
    subprocess.run(command, cwd=ROOT, check=True, env=build_environment())
    with tempfile.TemporaryDirectory() as temp:
        folder = Path(temp)
        if args.kind != 'apk':
            bundle(*package_jar(BUILD / 'plugin/code.jar', args.key, folder, args.jar_version), args.output)
        if args.kind != 'jar':
            bundle(*build_apk(args, folder), args.output)


if __name__ == '__main__':
    main()
