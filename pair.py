"""Provision a single TV for optional TMDB poster lookups."""

import argparse
import base64
import getpass
import re
import subprocess
import tempfile

from device import PACKAGE, selected_device


def broadcast(serial, *extras):
    result = subprocess.run(
        ["adb", "-s", serial, "shell", "am", "broadcast",
         "-a", PACKAGE + ".MOVIE_TOKEN", "-n", PACKAGE + "/.MovieToken", *extras],
        check=True, capture_output=True, text=True,
    )
    if "Broadcast completed: result=1" not in result.stdout:
        raise SystemExit("TV could not verify the token. Check the app version, network and token.")
    return result.stdout


def seal(key, token):
    # The temporary file contains only the public key. OpenSSL reads the token via stdin.
    with tempfile.NamedTemporaryFile() as public:
        public.write(key)
        public.flush()
        result = subprocess.run(
            ["openssl", "pkeyutl", "-encrypt", "-pubin", "-keyform", "DER",
             "-inkey", public.name, "-pkeyopt", "rsa_padding_mode:oaep",
             "-pkeyopt", "rsa_oaep_md:sha256", "-pkeyopt", "rsa_mgf1_md:sha1"],
            input=token.encode("ascii"), capture_output=True, check=True,
        )
    return base64.b64encode(result.stdout).decode("ascii")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="ADB serial of your Fire TV")
    serial = selected_device(parser.parse_args().serial)
    print(f"Requesting the app public key from {serial}…", flush=True)
    match = re.search(r'data="([A-Za-z0-9+/=]+)"', broadcast(serial))
    if not match:
        raise SystemExit("Missing TV public key.")
    key = base64.b64decode(match[1], validate=True)
    token = getpass.getpass("TMDB API Read Access Token (hidden): ").strip()
    if not re.fullmatch(r"eyJ[\w-]+\.[\w-]+\.[\w-]+", token, re.ASCII):
        raise SystemExit("Expected a TMDB API Read Access Token.")
    broadcast(serial, "--es", "sealed", seal(key, token))
    print("Verified by TMDB and stored on the selected TV.")


if __name__ == "__main__":
    main()
