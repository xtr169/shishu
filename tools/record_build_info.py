#!/usr/bin/env python3
"""Render public, deterministic per-APK information from verified package evidence. No writer."""
from build_origin import CERT, sha256
from check_android_sdk import configured_jar


def build_info(proof, archive_name):
    return {
        'variant': proof['variant'], 'applicationId': proof['applicationId'],
        'version': proof['versionName'], 'versionName': proof['versionName'], 'versionCode': proof['versionCode'],
        'minSdk': 26, 'targetSdk': 34, 'compileSdk': 34, 'schema': 7,
        'sourceCommit': proof['sourceCommit'], 'trackedBuildSourceSha256': proof['trackedBuildSourceSha256'],
        'agpOutputFile': proof['outputFile'], 'outputMetadataSha256': proof['outputMetadataSha256'],
        'apkSha256': {archive_name: proof['outputApkSha256']}, 'certificateSha256': CERT,
        'debuggable': proof['variant'] == 'debug', 'codeShrinking': False, 'resourceShrinking': False,
        'gradle': '8.10.2', 'agp': '8.7.3', 'javaBuild': '17', 'sdkJarSha256': sha256(configured_jar()),
        'buildToolsStatus': 'SDK34 public platform; project ARM compatible tools, not a complete official ARM SDK',
        'deviceValidation': 'Not performed: no ART cold start, device upgrade or real image recognition',
    }


if __name__ == '__main__':
    raise SystemExit('Use package_debug.sh --existing or package_release.sh --existing. No standalone receipt generation.')
