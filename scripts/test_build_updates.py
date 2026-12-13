import os
import secrets
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

from build_updates import BACK_HANDLER_TYPE, build_environment, bundle, has_back_handler
from release_plugin import openssl, sign_artifact, update_pass_args


class UpdateBundleTest(unittest.TestCase):
    def test_host_settings_entry_must_have_the_original_name_and_signature(self):
        owner = b"  Class descriptor  : 'Landroidx/activity/compose/BackHandlerKt;'"
        name = b"    name          : 'BackHandler'"
        signature = b"    type          : '" + BACK_HANDLER_TYPE + b"'"
        self.assertTrue(has_back_handler([owner, name, signature]))
        self.assertFalse(has_back_handler([owner, name, b"    type : '()V'"]))
        self.assertFalse(has_back_handler([owner, b"  Class descriptor : 'Lx;'", name, signature]))
        self.assertFalse(has_back_handler([owner, b"    name : 'a'", signature]))

    def test_gradle_never_inherits_release_credentials(self):
        with patch.dict(os.environ, {'SUN_UPDATE_PASS': 'a', 'SUN_STORE_PASS': 'b', 'SUN_KEY_PASS': 'c',
                                    'SUN_UPLOAD_TOKEN': 'd', 'ANDROID_HOME': 'sdk'}, clear=True):
            self.assertEqual(build_environment(), {'ANDROID_HOME': 'sdk'})

    def test_encrypted_key_signs_the_exact_artifact(self):
        with tempfile.TemporaryDirectory() as folder, patch.dict(os.environ, SUN_UPDATE_PASS=secrets.token_hex(32)):
            key = Path(folder) / 'test.pem'
            pub = Path(folder) / 'public.pem'
            artifact = Path(folder) / 'sun_2.apk'
            sig = Path(folder) / 'test.sig'
            artifact.write_bytes(b'sample')
            subprocess.run([openssl(), 'genrsa', '-aes256', '-passout', 'env:SUN_UPDATE_PASS', '-out', str(key), '2048'], check=True)
            subprocess.run([openssl(), 'rsa', '-in', str(key), *update_pass_args(), '-pubout', '-out', str(pub)], check=True)
            sig.write_bytes(sign_artifact(artifact, key))
            subprocess.run([openssl(), 'dgst', '-sha256', '-verify', str(pub), '-signature', str(sig)],
                           input=b'sun_2.apk\0sample', check=True)

    def test_bundle_contains_only_the_signed_pair_and_never_overwrites(self):
        with tempfile.TemporaryDirectory() as folder:
            directory = Path(folder)
            for filename in ['encrypted_123.jar', 'sun_2.apk']:
                artifact = directory / filename
                artifact.write_bytes(b'original bytes')
                result = bundle(artifact, b'binary signature', directory)
                with zipfile.ZipFile(result) as archive:
                    self.assertEqual(archive.namelist(), [filename, filename + '.sig'])
                    self.assertEqual(archive.getinfo(filename).compress_type, zipfile.ZIP_STORED)
                    self.assertEqual(archive.read(filename), artifact.read_bytes())
                    self.assertEqual(archive.read(filename + '.sig'), b'binary signature')
                with self.assertRaises(FileExistsError):
                    bundle(artifact, b'other signature', directory)
