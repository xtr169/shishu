#!/usr/bin/env python3
"""Negative guard checks on in-memory copies of real R8 stubs; no APK is modified."""
import struct
import sys
import zipfile
from inspect_apk import Dex, R8_STUBS, synthesized_stubs

path = sys.argv[1]
mapping = sys.argv[2] if len(sys.argv) > 2 else 'app/build/outputs/mapping/optimized/mapping.txt'
synthesized = synthesized_stubs(mapping)
checked = 0


def rejects(call):
    try:
        call()
    except AssertionError:
        return
    raise AssertionError('Modified framework stub was accepted')


with zipfile.ZipFile(path) as apk:
    for name in apk.namelist():
        if not name.endswith('.dex'):
            continue
        dex = Dex(apk.read(name))
        for descriptor, offset in dex.classes():
            if descriptor not in R8_STUBS:
                continue
            code = dex.verify_stub(descriptor, offset, synthesized)
            rejects(lambda: dex.verify_stub(descriptor, offset, set()))
            rejects(lambda: dex.verify_stub(b'Landroid/app/Activity;', offset, synthesized))
            mutation = bytearray(dex.data)
            struct.pack_into('<I', mutation, offset + 4, dex.u32(offset + 4) & ~0x1000)
            rejects(lambda: Dex(mutation).verify_stub(descriptor, offset, synthesized))
            mutation = bytearray(dex.data)
            mutation[dex.u32(offset + 24)] = 1  # Add a static field.
            rejects(lambda: Dex(mutation).verify_stub(descriptor, offset, synthesized))
            mutation = bytearray(dex.data)
            struct.pack_into('<H', mutation, code + 16 + 10, 0x000e)  # return-void instead of throw
            rejects(lambda: Dex(mutation).verify_stub(descriptor, offset, synthesized))
            checked += 1
assert checked == len(R8_STUBS), 'Expected all current R8 compatibility stubs'
print(f'PASS: {checked * 5} negative APK guard cases (mapping, unapproved class, non-synthetic, fields, executable code); APK untouched')
