"""Use the same JDK17 for both compilation and controlled JVM execution."""
import os
from pathlib import Path
import shutil
import subprocess


def jdk17():
    root = Path(os.environ['JAVA_HOME']) if os.environ.get('JAVA_HOME') else Path(shutil.which('javac')).resolve().parents[1]
    result = subprocess.run([str(root / 'bin/java'), '-version'], capture_output=True, text=True, check=True)
    if 'version "17.' not in result.stderr + result.stdout:
        raise ValueError('Set JAVA_HOME to JDK17 for the controlled compatibility probes')
    return root
