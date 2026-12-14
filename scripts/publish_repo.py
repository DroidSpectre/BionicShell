#!/usr/bin/env python3
"""Publish a built .bpkg pool as a signed static repository.

Copies pool/*.bpkg into the output tree, generates
stable/<arch>/<abi>/index.json via bpkg.py, signs it, and verifies the
whole repo (signature + every package manifest/payload). Signing key is
passed by argument/env only and is never copied into the output.
"""
import argparse
import shutil
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
BPKG = HERE / "bpkg.py"


def fail(message):
    print("[publish] error: " + message, file=sys.stderr)
    return 1


def run(cmd):
    result = subprocess.run([str(p) for p in cmd], text=True, capture_output=True)
    if result.returncode != 0:
        sys.stderr.write(result.stdout)
        sys.stderr.write(result.stderr)
        raise SystemExit(fail("command failed (%d): %s" % (
            result.returncode, " ".join(str(p) for p in cmd))))
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", required=True, help="built repo dir containing pool/")
    parser.add_argument("--out", required=True, help="publish staging dir (created)")
    parser.add_argument("--channel", default="stable")
    parser.add_argument("--arch", default="arm64-v8a")
    parser.add_argument("--abi", default="bionic", choices=["bionic", "glibc", "musl"])
    parser.add_argument("--sign-key", required=True, help="ECDSA private key PEM (never copied out)")
    parser.add_argument("--pubkey", required=True, help="ECDSA public key PEM for verification")
    parser.add_argument("--no-check-elf", action="store_true",
                        help="skip ELF checks (host smoke packages only)")
    args = parser.parse_args(argv)

    src_repo = Path(args.repo).resolve()
    out = Path(args.out).resolve()
    sign_key = Path(args.sign_key).resolve()
    pubkey = Path(args.pubkey).resolve()
    src_pool = src_repo / "pool"
    if not src_pool.is_dir():
        return fail("repository pool is missing: %s" % src_pool)
    if not sign_key.is_file() or not pubkey.is_file():
        return fail("sign/pubkey missing: %s / %s" % (sign_key, pubkey))

    out_pool = out / "pool"
    if out_pool.exists():
        shutil.rmtree(out_pool)
    shutil.copytree(src_pool, out_pool)

    index_cmd = [sys.executable, str(BPKG), "index", "--repo", str(out),
                 "--channel", args.channel, "--arch", args.arch, "--abi", args.abi,
                 "--sign-key", str(sign_key)]
    if args.no_check_elf:
        index_cmd.append("--no-check-elf")
    run(index_cmd)

    verify_cmd = [sys.executable, str(BPKG), "verify-repo", "--repo", str(out),
                  "--channel", args.channel, "--arch", args.arch, "--abi", args.abi,
                  "--pubkey", str(pubkey)]
    if args.no_check_elf:
        verify_cmd.append("--no-check-elf")
    run(verify_cmd)

    index_path = out / args.channel / args.arch / args.abi / "index.json"
    print("[publish] published %s (%s/%s/%s)" % (out, args.channel, args.arch, args.abi))
    print("[publish] index: %s" % index_path)
    return 0


if __name__ == "__main__":
    sys.exit(main())
