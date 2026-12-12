#!/usr/bin/env python3
"""Offline delivery regression. All writes are confined to a fresh private build/ sandbox."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import build_origin
import dual_release as delivery
from build_origin import (CERT, OUTPUTS, ROOT, VARIANTS, VERSION, evidence, json_bytes, output_apk,
                          read_json, receipt_path, sha256, source_identity)


class DualReleaseTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.identity = source_identity()
        cls.members = delivery.inventory(OUTPUTS, cls.identity)
        base = delivery.archive_dir('suite').parent.parent
        base.mkdir(parents=True, exist_ok=True)
        cls.temp = tempfile.TemporaryDirectory(prefix='test-', dir=base)
        cls.addClassCleanup(cls.temp.cleanup)
        cls.home = Path(cls.temp.name)

    def setUp(self):
        self.work = self.home / self._testMethodName
        self.work.mkdir()

    def copy_output(self, variant):
        apk, metadata = output_apk(OUTPUTS / 'apk' / variant, variant)
        folder = self.work / 'apk' / variant
        folder.mkdir(parents=True)
        shutil.copyfile(apk, folder / apk.name)
        shutil.copyfile(metadata, folder / metadata.name)
        receipt = receipt_path(self.work, variant)
        receipt.parent.mkdir(exist_ok=True)
        shutil.copyfile(receipt_path(OUTPUTS, variant), receipt)
        return folder / apk.name, folder / metadata.name, receipt

    def check_existing(self, variant='release', identity=None):
        return delivery.verified_output(self.work, variant, self.identity if identity is None else identity)

    def snapshot(self, directory):
        return {path.name: (sha256(path), path.stat().st_ino, path.stat().st_mtime_ns) for path in directory.iterdir()}

    def assert_archive(self, directory):
        self.assertEqual({entry.name for entry in directory.iterdir()}, self.members.keys())
        for variant in VARIANTS:
            name = delivery.apk_name(variant)
            subprocess.run(['sha256sum', '-c', name + '.sha256'], cwd=directory, check=True)
            info = read_json((directory / delivery.info_name(variant)).read_bytes())
            self.assertNotIn('localSignerWitness', info)
            self.assertEqual(info['apkSha256'], {name: sha256(directory / name)})
            self.assertEqual(info['sourceCommit'], self.identity['sourceCommit'])
            self.assertEqual(info['trackedBuildSourceSha256'], self.identity['trackedBuildSourceSha256'])
            self.assertEqual((info['variant'], info['certificateSha256']), (variant, CERT))
        self.assertNotEqual(sha256(directory / delivery.apk_name('debug')), sha256(directory / delivery.apk_name('release')))

    def test_real_entries_both_orders_and_idempotence(self):
        forward = delivery.archive_dir(self.home.name)
        for variant in VARIANTS:
            subprocess.run([ROOT / 'tools' / f'package_{variant}.sh', '--existing', '--rehearsal', self.home.name], check=True)
        self.assert_archive(forward)
        reverse = self.work / VERSION
        for variant in reversed(VARIANTS):
            delivery.install_group(reverse, self.members, variant)
        self.assert_archive(reverse)
        for directory in (forward, reverse):
            before = self.snapshot(directory)
            for variant in VARIANTS:
                delivery.install_group(directory, self.members, variant)
            self.assertEqual(before, self.snapshot(directory))
        self.assertEqual({name: sha256(forward / name) for name in self.members},
                         {name: sha256(reverse / name) for name in self.members})

    def test_swapped_signed_outputs_and_real_manifest_bits(self):
        for variant, other in (('debug', 'release'), ('release', 'debug')):
            with self.subTest(variant=variant):
                apk, _, _ = self.copy_output(variant)
                shutil.copyfile(self.members[delivery.apk_name(other)].content, apk)
                with self.assertRaisesRegex(ValueError, 'signed source marker'):
                    self.check_existing(variant)
                with self.assertRaisesRegex(AssertionError, 'debuggable flag'):
                    delivery.verify_manifest(apk, variant)

    def test_metadata_shape_version_and_output_confinement(self):
        apk, metadata, _ = self.copy_output('release')
        original = metadata.read_bytes()
        for section, key, value in (('doc', 'variantName', 'debug'), ('doc', 'applicationId', 'other.app'),
                                    ('doc', 'elements', []), ('doc', 'elements', [{}, {}]),
                                    ('entry', 'versionCode', 11), ('entry', 'versionCode', float(build_origin.CODE)), ('entry', 'versionName', '0.8.0'),
                                    ('entry', 'filters', ['split']), ('entry', 'outputFile', '../other.apk'),
                                    ('entry', 'outputFile', str(apk)), ('entry', 'outputFile', 'link.apk')):
            with self.subTest(field=key, value=value):
                doc = read_json(original)
                target = doc if section == 'doc' else doc['elements'][0]
                target[key] = value
                if value == 'link.apk':
                    (apk.parent / value).symlink_to(apk)
                metadata.write_bytes(json_bytes(doc))
                with self.assertRaises(ValueError):
                    self.check_existing()
        metadata.write_bytes(original.replace(b'"variantName":', b'"variantName":"debug", "variantName":'))
        with self.assertRaisesRegex(ValueError, 'Duplicate JSON field'):
            self.check_existing()
        metadata.unlink()
        metadata.symlink_to(OUTPUTS / 'apk/release/output-metadata.json')
        with self.assertRaisesRegex(ValueError, 'symlink'):
            self.check_existing()

    def test_stale_source_and_forged_or_changed_receipt(self):
        _, metadata, receipt = self.copy_output('release')
        for key in self.identity:
            stale = dict(self.identity, **{key: '0' * len(self.identity[key])})
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, 'signed source marker'):
                self.check_existing(identity=stale)
        metadata.write_bytes(metadata.read_bytes() + b'\n')
        with self.assertRaisesRegex(ValueError, 'receipt mismatch'):
            self.check_existing()
        shutil.copyfile(OUTPUTS / 'apk/release/output-metadata.json', metadata)
        receipt.write_bytes(json_bytes(dict(read_json(receipt.read_bytes()), outputApkSha256='0' * 64)))
        with self.assertRaisesRegex(ValueError, 'receipt mismatch'):
            self.check_existing()

    def test_unsigned_even_with_matching_metadata_marker_and_receipt(self):
        apk, _, receipt = self.copy_output('release')
        with zipfile.ZipFile(self.members[delivery.apk_name('release')].content) as signed, zipfile.ZipFile(apk, 'w') as unsigned:
            for entry in signed.infolist():
                if entry.filename.startswith('META-INF/') and entry.filename.upper().endswith(('.MF', '.RSA', '.DSA', '.EC', '.SF')):
                    continue
                unsigned.writestr(entry, signed.read(entry))
        _, forged = evidence(self.work, 'release', self.identity)
        receipt.write_bytes(json_bytes(forged))
        with self.assertRaisesRegex(ValueError, 'signature verification failed'):
            self.check_existing()

    def test_wrong_or_multiple_public_certificates(self):
        apk, _, _ = self.copy_output('release')
        valid = delivery.certificate_report(apk)
        for report in (valid.replace(CERT, '0' * 64), valid.replace('Number of signers: 1', 'Number of signers: 2'),
                       valid + f'\nSigner #2 certificate SHA-256 digest: {CERT}\n'):
            with patch.object(delivery, 'certificate_report', return_value=report), self.assertRaisesRegex(ValueError, 'pinned project signer'):
                self.check_existing()

    def test_missing_project_identity_never_created(self):
        script = self.work / 'tools/build.sh'
        script.parent.mkdir()
        shutil.copy2(ROOT / 'tools/build.sh', script)
        result = subprocess.run([script, '--offline', ':app:assembleRelease'], capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('缺少预设的项目本地签名文件', result.stderr)
        self.assertFalse((self.work / '.toolchain').exists())
        self.assertFalse((self.work / 'dist').exists())

    def test_existing_requires_unchanged_local_store_without_opening_it(self):
        self.copy_output('release')
        local = self.work / 'synthetic-location'
        with patch.object(build_origin, 'SIGNING_STORE', local):
            with self.assertRaisesRegex(ValueError, 'Missing preset local signing identity'):
                self.check_existing()
            local.touch()
            with self.assertRaisesRegex(ValueError, 'receipt mismatch'):
                self.check_existing()

    def test_conflicts_including_peer_never_backfill_sidecars(self):
        for index, name in enumerate((*self.members, 'unexpected.txt')):
            folder = self.work / str(index)
            folder.mkdir()
            (folder / name).write_bytes(b'already here; do not overwrite')
            before = self.snapshot(folder)
            for variant in VARIANTS:
                with self.subTest(member=name, entry=variant), self.assertRaisesRegex(ValueError, 'Archive conflict'):
                    delivery.install_group(folder, self.members, variant)
                self.assertEqual(before, self.snapshot(folder))

    def test_collision_after_preflight_keeps_other_writer_and_rolls_back_own_file(self):
        destination = self.work / VERSION
        move = delivery.move_new
        occupied = delivery.apk_name('debug') + '.sha256'

        def race(source, target):
            if target.name == occupied:
                target.write_bytes(b'other publisher')
            move(source, target)

        with patch.object(delivery, 'move_new', side_effect=race), self.assertRaises(FileExistsError):
            delivery.install_group(destination, self.members, 'debug')
        self.assertEqual([entry.name for entry in destination.iterdir()], [occupied])
        self.assertEqual((destination / occupied).read_bytes(), b'other publisher')

    def test_symlinks_staging_mutation_and_sandbox_boundary(self):
        with self.assertRaisesRegex(ValueError, 'rehearsal name'):
            delivery.archive_dir('../../dist')
        folder = self.work / VERSION
        folder.mkdir()
        (folder / 'INSTALL.md').symlink_to(self.work / 'missing-target')
        with self.assertRaisesRegex(ValueError, 'symlink'):
            delivery.install_group(folder, self.members, 'debug')
        self.assertEqual([path.name for path in folder.iterdir()], ['INSTALL.md'])
        changed = dict(self.members)
        debug = delivery.apk_name('debug')
        changed[debug] = delivery.Member(self.members[delivery.apk_name('release')].content, self.members[debug].digest)
        empty = self.work / 'absent'
        with self.assertRaisesRegex(ValueError, 'Input changed while staging'):
            delivery.install_group(empty, changed, 'debug')
        self.assertFalse(empty.exists())


if __name__ == '__main__':
    unittest.main(verbosity=2)
