#!/usr/bin/env python3
"""Create a new private-beta invite verifier file; never write plaintext secrets."""
import argparse
import hashlib
import os
import re
import secrets
from pathlib import Path

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("output", type=Path, help="New absolute private file (outside Git and client package)")
    parser.add_argument("usernames", nargs="+", help="Canonical 2–12 character login names")
    args = parser.parse_args()
    names = args.usernames
    if (not args.output.is_absolute() or not 1 <= len(names) <= 64
        or len(names) != len(set(names))
        or any(not re.fullmatch(r"[a-z0-9][a-z0-9_]{0,10}[a-z0-9]", n) or "__" in n for n in names)):
        parser.error("Use absolute output and 1–64 unique canonical login names")
    if not args.output.parent.is_dir():
        parser.error("Create a private operator-only parent directory first")
    rows, credentials = [], []
    for name in names:
        # 96 random bits; ASCII input matches the legacy Java wire hash.
        password = secrets.token_hex(12)
        wire = hashlib.sha1(password.encode("ascii")).hexdigest().encode("ascii")
        salt = secrets.token_bytes(16)
        verifier = hashlib.pbkdf2_hmac("sha256", wire, salt, 120_000, 32)
        rows.append(f"{name}:{salt.hex()}:{verifier.hex()}\n")
        credentials.append((name, password))
    flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL
    if hasattr(os, "O_NOFOLLOW"):
        flags |= os.O_NOFOLLOW
    fd = os.open(args.output, flags, 0o600)
    with os.fdopen(fd, "w", encoding="ascii", newline="\n") as output:
        output.writelines(rows)
        output.flush()
        os.fsync(output.fileno())
    print("Invite file created. Give each friend only their own credential via a trusted private channel.")
    print("Do not save or paste these passwords into Git, chat logs, or the client package.")
    for name, password in credentials:
        print(f"{name}: {password}")

if __name__ == "__main__":
    main()
