#!/usr/bin/env python3
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later
"""Says whether a Windows installer is the version it should be and signed by who it should be, Sykino.exe inside included.

    tools/check-windows-signature.py <file.msi> <versionCode> <signer> [win-test]

GitHub's run checks that signature and contents belong together (osslsigncode); this looks at who signed. With win-test
(a throwaway certificate) only the installer is signed, not what's in it.
"""
import glob, os, struct, subprocess, sys, tempfile

msi, code, signer = os.path.abspath(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
test = sys.argv[4:] == ["win-test"]


def fail(why):
    sys.exit(f"{os.path.basename(msi)}: {why}")


def signers(der):
    """The names on the certificates in a signature."""
    r = subprocess.run(["openssl", "pkcs7", "-inform", "DER", "-print_certs", "-noout"], input=der, capture_output=True)
    return [l.split("=", 1)[1].strip() for l in r.stdout.decode(errors="replace").splitlines() if l.startswith("subject")]


def named(subjects):
    return any(p.split("=", 1)[-1].strip().strip('"') == signer or f"CN = {signer}" in s or f"CN={signer}" in s
               for s in subjects for p in s.split(", "))


table = subprocess.run(["msiinfo", "export", msi, "Property"], capture_output=True, text=True).stdout
version = dict(l.rstrip("\r").split("\t", 1) for l in table.splitlines() if "\t" in l).get("ProductVersion")
want = f"{code // 16777216}.{code // 65536 % 256}.{code % 65536}"
if version != want:
    fail(f"is version {version}, not {want}")

with tempfile.TemporaryDirectory() as d:
    der = subprocess.run(["msiinfo", "extract", msi, "\x05DigitalSignature"], capture_output=True).stdout
    if not der:
        fail("isn't signed")
    if not named(signers(der)):
        fail(f"is signed by {signers(der)}, not {signer}")
    if not test:
        subprocess.run(["msiextract", "-C", d, msi], stdout=subprocess.DEVNULL, check=True)
        exe = glob.glob(d + "/**/Sykino.exe", recursive=True)
        if len(exe) != 1:
            fail("has no Sykino.exe")
        b = open(exe[0], "rb").read()
        pe = struct.unpack_from("<I", b, 60)[0]
        at, size = struct.unpack_from("<II", b, pe + 24 + 112 + 4 * 8)
        if not size:
            fail("Sykino.exe inside isn't signed")
        if not named(signers(b[at + 8:at + struct.unpack_from("<I", b, at)[0]])):
            fail(f"Sykino.exe inside isn't signed by {signer}")
print(f"{os.path.basename(msi)}: signed by {signer}")
