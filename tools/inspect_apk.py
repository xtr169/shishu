#!/usr/bin/env python3
"""Inspect manifest/resources/DEX, including narrowly validated R8 API stubs. Never installs."""
import argparse
import json
from pathlib import Path
import re
import struct
import subprocess
import zipfile

if __package__:
    from .build_origin import CODE, ROOT, VERSION
else:
    from build_origin import CODE, ROOT, VERSION
# These minSdk26 API outlines have no framework implementation, only a throwing <clinit>.
R8_STUBS = {
    b'Landroid/app/AppComponentFactory;': (0x1001, b'Ljava/lang/Object;', []),
    b'Landroid/app/ServiceStartNotAllowedException;': (0x1001, b'Ljava/lang/IllegalStateException;', []),
    b'Landroid/app/ForegroundServiceStartNotAllowedException;': (0x1011, b'Landroid/app/ServiceStartNotAllowedException;', [b'Landroid/os/Parcelable;']),
    b'Landroid/view/WindowInsetsAnimation$Callback;': (0x1001, b'Ljava/lang/Object;', []),
    b'Landroid/view/translation/ViewTranslationCallback;': (0x1601, b'Ljava/lang/Object;', []),
    b'Landroid/window/OnBackInvokedCallback;': (0x1601, b'Ljava/lang/Object;', []),
    b'Landroid/window/OnBackAnimationCallback;': (0x1601, b'Ljava/lang/Object;', [b'Landroid/window/OnBackInvokedCallback;']),
}
SUPPORT_CLASSES = {b'Landroid/support/v4/app/RemoteActionCompatParcelizer;', b'Landroid/support/v4/graphics/drawable/IconCompatParcelizer;'}
for _type in ['app/INotificationSideChannel', 'os/IResultReceiver', 'os/IResultReceiver2']:
    SUPPORT_CLASSES.update(('Landroid/support/v4/' + _type + suffix + ';').encode()
                           for suffix in ['', '$Default', '$Stub', '$Stub$Proxy', '$_Parcel'])
SUPPORT_CLASSES.update(('Landroid/support/v4/os/ResultReceiver' + suffix + ';').encode()
                       for suffix in ['', '$1', '$MyResultReceiver', '$MyRunnable'])
FORBIDDEN = (b'Ljava/', b'Landroid/', b'Lcn/shishu/core/LiveSmoke', b'Lcn/shishu/core/PerformanceFixture', b'Lcn/shishu/core/StartupProbe', b'Lorg/sqlite/', b'Lcn/shishu/core/LegacyMethodFixture', b'Lcn/shishu/core/LegacyConceptFixture')


class Dex:
    def __init__(self, data):
        self.data = data
        assert data.startswith(b'dex\n'), 'Not a DEX'

    def u32(self, offset):
        return struct.unpack_from('<I', self.data, offset)[0]

    def leb(self, pos):
        value = 0
        for shift in range(0, 35, 7):
            byte = self.data[pos]
            pos += 1
            value |= (byte & 127) << shift
            if byte < 128:
                return value, pos
        raise AssertionError('Invalid DEX integer')

    def string(self, index):
        pos = self.leb(self.u32(self.u32(60) + index * 4))[1]
        return self.data[pos:self.data.index(b'\0', pos)]

    def type(self, index):
        return self.string(self.u32(self.u32(68) + index * 4))

    def method(self, index):
        owner, proto, name = struct.unpack_from('<HHI', self.data, self.u32(92) + index * 8)
        _, result, parameters = struct.unpack_from('<III', self.data, self.u32(76) + proto * 12)
        return self.type(owner), self.string(name), self.type(result), parameters

    def classes(self):
        for index in range(self.u32(96)):
            offset = self.u32(100) + index * 32
            yield self.type(self.u32(offset)), offset

    def signature(self, index):
        owner, name, result, pos = self.method(index)
        parameters = [self.type(struct.unpack_from('<H', self.data, pos + 4 + i * 2)[0])
                      for i in range(self.u32(pos))] if pos else []
        return owner, name, b'(' + b''.join(parameters) + b')' + result

    def definitions(self, offset):
        pos = self.u32(offset + 24)
        if not pos:
            return {}
        counts = []
        for _ in range(4):
            count, pos = self.leb(pos)
            counts.append(count)
        for _ in range(sum(counts[:2])):
            _, pos = self.leb(pos)
            _, pos = self.leb(pos)
        methods = {}
        for count in counts[2:]:
            index = 0
            for _ in range(count):
                delta, pos = self.leb(pos)
                index += delta
                flags, pos = self.leb(pos)
                code, pos = self.leb(pos)
                methods[self.signature(index)[1:]] = (flags, code)
        return methods

    def verify_stub(self, descriptor, offset, synthesized):
        assert descriptor in R8_STUBS, 'Unapproved framework class'
        assert descriptor in synthesized, 'Missing R8 synthesized mapping evidence'
        flags, superclass, expected_interfaces = R8_STUBS[descriptor]
        assert self.u32(offset + 4) == flags and self.type(self.u32(offset + 8)) == superclass, 'Unexpected stub class shape'
        pos = self.u32(offset + 12)
        interfaces = [self.type(struct.unpack_from('<H', self.data, pos + 4 + index * 2)[0]) for index in range(self.u32(pos))] if pos else []
        assert interfaces == expected_interfaces and self.u32(offset + 28) == 0, 'Stub has unexpected interfaces or static values'
        pos = self.u32(offset + 24)
        assert pos != 0, 'Stub missing class data'
        counts = []
        for _ in range(4):
            value, pos = self.leb(pos)
            counts.append(value)
        assert counts == [0, 0, 1, 0], 'Stub has fields or extra methods'
        method, pos = self.leb(pos)
        access, pos = self.leb(pos)
        code, _ = self.leb(pos)
        assert access == 0x11008, 'Stub method must be static synthetic constructor'
        assert self.method(method) == (descriptor, b'<clinit>', b'V', 0), 'Unexpected stub method'
        assert struct.unpack_from('<HHHHII', self.data, code) == (1, 0, 1, 0, 0, 6), 'Unexpected stub code structure'
        instructions = struct.unpack_from('<6H', self.data, code + 16)
        assert (instructions[0], instructions[2], instructions[4], instructions[5]) == (0x22, 0x1070, 0, 0x27), 'Stub executes other code'
        assert self.type(instructions[1]) == b'Ljava/lang/NoClassDefFoundError;', 'Stub constructs another class'
        assert self.method(instructions[3]) == (b'Ljava/lang/NoClassDefFoundError;', b'<init>', b'V', 0), 'Stub invokes another method'
        return code


def synthesized_stubs(mapping):
    found = set()
    current = None
    with Path(mapping).open() as lines:
        for line in lines:
            header = re.match(r'^([^ #].*) -> (.+):\s*$', line)
            if header:
                current = ('L' + header[2].replace('.', '/') + ';').encode()
                if current in R8_STUBS:
                    assert header[1] == header[2], 'Renamed framework stub'
            elif current in R8_STUBS and '"id":"com.android.tools.r8.synthesized"' in line.replace(' ', ''):
                found.add(current)
    return found


def verify_hierarchy_assets(names, classes):
    assert 'prompts/knowledge.md' in names, 'Knowledge protocol resource missing'
    assert 'prompts/auto_analysis.md' in names, 'Intake protocol resource missing'
    for name in ['KnowledgeProposal', 'KnowledgeReply', 'KnowledgeChange', 'KnowledgeRevision', 'KnowledgeSource', 'NodeDraft', 'IntakeReceipt', 'IntakeTarget', 'StudyNavState', 'ImportTicket', 'LibraryLocation', 'SearchFilter']:
        assert ('Lcn/shishu/core/' + name + '$$serializer;').encode() in classes, 'Missing knowledge serializer: ' + name
    fixtures = ('LegacyMethodFixture', 'LegacyConceptFixture', 'IntakeBodiesTest', 'IntakeFlowTest', 'IntakeReceiptTest', 'IntakeStorageTest', 'StudyNavTest')
    forbidden = tuple(('Lcn/shishu/core/' + name).encode() for name in fixtures) + (b'Lokhttp3/mockwebserver/',)
    assert not any(c.startswith(forbidden) for c in classes), 'Synthetic test or mock service packaged'


def verify_manifest(path, variant):
    badging = subprocess.check_output(['aapt2', 'dump', 'badging', str(path)], text=True)
    assert badging.startswith("package: name='cn.shishu.study' ") and "compileSdkVersion='34'" in badging.splitlines()[0]
    assert "launchable-activity: name='cn.shishu.study.MainActivity'" in badging, 'Wrong launcher activity'
    assert f"versionCode='{CODE}'" in badging and f"versionName='{VERSION}'" in badging
    assert "sdkVersion:'26'" in badging and "targetSdkVersion:'34'" in badging
    assert ('application-debuggable' in badging) == (variant == 'debug'), 'Wrong debuggable flag'
    for permission in ['FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_DATA_SYNC', 'POST_NOTIFICATIONS', 'RECEIVE_BOOT_COMPLETED']:
        assert 'android.permission.' + permission in badging, 'Missing permission: ' + permission
    manifest = subprocess.check_output(['aapt2', 'dump', 'xmltree', str(path), '--file', 'AndroidManifest.xml'], text=True)
    assert 'SystemForegroundService' in manifest and 'foregroundServiceType' in manifest
    assert 'CancelTaskReceiver' in manifest
    assert 'cn.shishu.study.StudyApplication' in manifest and 'cn.shishu.study.files' in manifest
    for attribute in ('allowBackup', 'fullBackupContent', 'usesCleartextTraffic'):
        assert re.search(rf':{attribute}\([^)]*\)=false\b', manifest), 'Unsafe application flag: ' + attribute
    resources = subprocess.check_output(['aapt2', 'dump', 'resources', path], text=True)
    def xml_resource(name, binding):
        entry = re.search(rf'resource (0x[0-9a-f]+) xml/{name}\n\s*\(\) \(file\) (res/\S+\.xml) type=XML', resources)
        assert entry and re.search(binding + entry[1] + r'\b', manifest), 'Unbound privacy resource: ' + name
        return subprocess.check_output(['aapt2', 'dump', 'xmltree', path, '--file', entry[2]], text=True)
    paths = xml_resource('file_paths', r'android.support.FILE_PROVIDER_PATHS[^\n]*\n[^\n]*:resource\([^)]*\)=@')
    assert re.findall(r'E: (\S+)', paths) == ['paths', 'files-path'] and 'A: path="capture/"' in paths
    rules = xml_resource('data_extraction_rules', r':dataExtractionRules\([^)]*\)=@')
    sections = re.split(r'E: (cloud-backup|device-transfer)\b', rules)
    assert sections[1::2] == ['cloud-backup', 'device-transfer']
    for section in sections[2::2]:
        assert re.findall(r'E: (\S+)', section) == ['exclude'] * 5
        assert set(re.findall(r'A: domain="([^"]+)"', section)) == {'root', 'file', 'database', 'sharedpref', 'external'}
        assert section.count('A: path="."') == 5, 'Incomplete backup exclusions'
    if variant == 'optimized':
        assert re.search(r'E: profileable[^\n]*\n\s+A: (?:android:|http://schemas.android.com/apk/res/android:)shell\([^)]*\)=(?:true|(?:\(type 0x12\))?0xffffffff)\b', manifest), 'Missing profileable shell flag'

def verify_reader_and_prompts(apk, names):
    for folder, prefix in [('app/src/main/assets/math', 'assets/math/'), ('core/src/main/resources/prompts', 'prompts/')]:
        root = ROOT / folder
        expected = {prefix + path.relative_to(root).as_posix(): path for path in root.rglob('*') if path.is_file()}
        assert {name for name in names if name.startswith(prefix) and not name.endswith('/')} == expected.keys()
        assert all(apk.read(name) == path.read_bytes() for name, path in expected.items()), 'Reader/font/prompt bytes differ'


def verify_room_schema(dex, offset):
    folder = ROOT / 'app/schemas/cn.shishu.study.data.StudyDatabase'
    databases = [json.loads((folder / f'{version}.json').read_bytes())['database'] for version in range(1, 8)]
    current = databases[-1]
    for version, database in enumerate(databases, 1):
        assert database['version'] == version and database['entities'] == current['entities'] and database['views'] == current['views']
        assert database['identityHash'] == current['identityHash'], 'Room physical schema no longer identical'
    statements = list(current['setupQueries'])
    for entity in current['entities']:
        statements.extend(item['createSql'].replace('${TABLE_NAME}', entity['tableName']) for item in (entity, *entity['indices']))
    assert all(sql.encode() + b'\0' in dex.data for sql in statements), 'Packaged Room SQL does not match exported schema'
    signature = (b'createOpenHelper', b'(Landroidx/room/DatabaseConfiguration;)Landroidx/sqlite/db/SupportSQLiteOpenHelper;')
    _, code = dex.definitions(offset)[signature]
    words = struct.unpack_from(f'<{dex.u32(code + 12)}H', dex.data, code + 16)
    delegate = (b'Lcn/shishu/study/data/StudyDatabase_Impl$1;', b'<init>', b'(Lcn/shishu/study/data/StudyDatabase_Impl;I)V')
    calls = [index for index in range(2, len(words) - 2) if words[index] == 0x3070 and words[index + 1] < dex.u32(88)
             and dex.signature(words[index + 1]) == delegate]
    assert len(calls) == 1, 'Missing unshrunk D8 Room delegate constructor call'
    call = calls[0]
    register = (words[call + 2] >> 8) & 15
    version = current['version']
    assert (version < 8 and words[call - 1] == (version << 12 | register << 8 | 0x12) or
            words[call - 2:call] == (register << 8 | 0x13, version)), 'Packaged Room delegate version differs from export'


def test_descriptors():
    forbidden = set()
    for folder in ('app/src/test', 'core/src/test', 'docs/verification'):
        for path in (ROOT / folder).rglob('*.kt'):
            text = path.read_text()
            package = re.search(r'^package ([\w.]+)', text, re.M)[1].replace('.', '/')
            names = re.findall(r'^(?:(?:internal|private|data|abstract|sealed) )*(?:class|object|interface) (\w+)', text, re.M)
            forbidden.update(('L' + package + '/' + name).encode() for name in (*names, path.stem + 'Kt'))
    return forbidden


def inspect(path, variant, mapping):
    verify_manifest(path, variant)
    synthesized = synthesized_stubs(mapping) if variant == 'optimized' else set()
    classes = set()
    stubs = set()
    with zipfile.ZipFile(path) as apk:
        names = set(apk.namelist())
        assert len(names) == len(apk.namelist()), 'Duplicate ZIP entry'
        for required in ['AndroidManifest.xml', 'classes.dex',
                         'prompts/base.md', 'prompts/auto_analysis.md', 'prompts/review.md', 'prompts/knowledge.md',
                         'prompts/method_observations.md']:
            assert required in names, 'Missing packaged resource: ' + required
        assert len([n for n in names if n.startswith('prompts/') and n.endswith('.md')]) == 14
        assert not any(n.startswith('assets/math/') for n in names), 'Obsolete web reader resources'
        assert not any(n.endswith(('.keystore', '.jks', '.p12', '.pem', '.key', '.db', '.log', 'schema1.json', 'android-all-14.jar')) or
                       {'.toolchain', '.env', 'local.properties'} & set(n.split('/')) for n in names)
        verify_reader_and_prompts(apk, names)
        for name in names:
            if not name.endswith('.dex'):
                continue
            dex = Dex(apk.read(name))
            for descriptor, offset in dex.classes():
                if descriptor == b'Lcn/shishu/study/data/StudyDatabase_Impl;' and variant != 'optimized':
                    verify_room_schema(dex, offset)
                assert descriptor not in classes, 'Duplicate DEX definition'
                if descriptor.startswith(FORBIDDEN) and descriptor not in SUPPORT_CLASSES:
                    assert variant == 'optimized', 'Build-only class bundled'
                    dex.verify_stub(descriptor, offset, synthesized)
                    stubs.add(descriptor)
                classes.add(descriptor)
        required_classes = [b'Lcn/shishu/study/background/StudyWorker;', b'Landroidx/work/impl/WorkManagerImpl;',
                            b'Lcn/shishu/study/data/StudyDatabase;', b'Lcn/shishu/study/data/StudyDatabase_Impl;',
                            b'Lcn/shishu/study/data/StoredRecord;']
        required_classes += [('Lcn/shishu/core/' + name + '$$serializer;').encode() for name in
                             ['Snapshot', 'Provider', 'StudyTask', 'CaptureSession', 'PendingImage', 'ItemMedia', 'ImageSegment', 'CropSpec', 'ReviewDialogue', 'ReviewTurn', 'ReviewReply', 'ReviewApplication', 'KnowledgePoint', 'MethodAttempt', 'MethodPerformance', 'AttemptRevision', 'ItemMethodLink', 'KnowledgeProposal', 'KnowledgeReply', 'KnowledgeChange', 'KnowledgeRevision', 'KnowledgeSource', 'NodeDraft']]
        for descriptor in required_classes:
            assert descriptor in classes, 'Missing runtime/reflection/serialization class: ' + descriptor.decode()
        verify_hierarchy_assets(names, classes)
        if variant != 'optimized':
            assert {b'Lcn/shishu/core/InlineDocument;', b'Lcn/shishu/core/MathParser;', b'Lcn/shishu/core/ReaderInkKt;',
                    b'Lcn/shishu/study/ui/AndroidMath;', b'Lcn/shishu/study/ui/ReadingPageKt;',
                    b'Lcn/shishu/study/ui/ReaderSurfaceKt;'} <= classes, 'Missing native reader implementation'
            assert not {b'Lcn/shishu/core/ReaderHtml;', b'Lcn/shishu/study/ui/ReaderWebPageKt;',
                        b'Lcn/shishu/study/ui/ReaderView;'} & classes, 'Obsolete web reader classes'
            tooling = {b'Landroidx/compose/ui/tooling/PreviewActivity;', b'Landroidx/compose/ui/tooling/ComposeViewAdapter;'}
            assert tooling & classes == (tooling if variant == 'debug' else set()), 'Wrong debug-only tooling in final DEX'
            assert {b'Lcn/shishu/study/data/KeyVault;', b'Lcn/shishu/study/AiController;', b'Lcn/shishu/core/TaskQueue;',
                    b'Lcn/shishu/core/RequestPolicy;', b'Lcn/shishu/core/ProtocolAdapter;', b'Lcn/shishu/core/Backup;'} <= classes
            forbidden = test_descriptors()
            assert not any(owner[:-1].split(b'$')[0] in forbidden or owner.startswith((b'Lorg/junit/', b'Ljunit/framework/'))
                           for owner in classes), 'Packaged test fixture'
    print(f'APK verified: cn.shishu.study {VERSION}/code{CODE}, {variant}, min26/target34, 14 prompts and native offline math')
    print('DEX definitions:', len(classes), '; Room, Worker and core serializers retained')
    print('Strictly verified R8 API stubs:', len(stubs), '; other SDK boot classes/test harnesses forbidden')
    print('APK bytes:', path.stat().st_size)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', nargs='?', type=Path, default=Path(f'dist/{VERSION}/MathStudyApp-{VERSION}-debug.apk'))
    parser.add_argument('--variant', choices=['debug', 'release', 'optimized'], default='debug')
    parser.add_argument('--mapping', type=Path, default=Path('app/build/outputs/mapping/optimized/mapping.txt'))
    args = parser.parse_args()
    inspect(args.apk, args.variant, args.mapping)
