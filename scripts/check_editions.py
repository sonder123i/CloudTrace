"""Offline release checks for two APKs. Pass --previous to check Standard continuity."""
import argparse
import re
import subprocess
import zipfile
from pathlib import Path

from make_update_manifest import ROOT, PACKAGES, find_aapt2, read_version


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def dump(apk, kind, *extra):
    return subprocess.check_output(
        [find_aapt2(), "dump", kind, str(apk), *extra], encoding="utf8", errors="replace"
    )


def signer(apk):
    signer_jar = Path(find_aapt2()).parent / "lib/apksigner.jar"
    command = ["java", "-jar", str(signer_jar)] if signer_jar.exists() else ["apksigner"]
    info = subprocess.check_output(command + ["verify", "--print-certs", str(apk)], encoding="utf8")
    digests = re.findall(r"certificate SHA-256 digest: ([a-f0-9]{64})", info)
    require(digests, f"{apk}: missing signing certificate")
    return set(digests)


def permissions(apk):
    return set(re.findall(r"^uses-permission: name='([^']+)'", dump(apk, "badging"), re.M))


def inspect(apk, channel):
    package = PACKAGES[channel]
    code, version = read_version(apk, channel)
    label = "云迹 Lab" if channel == "lab" else "云迹"
    require(f"application-label:'{label}'" in dump(apk, "badging"), f"wrong label: {apk}")
    manifest = dump(apk, "xmltree", "--file", "AndroidManifest.xml")
    authorities = set(re.findall(r':authorities\([^)]+\)="([^"]+)"', manifest))
    require({package + ".fileProvider", package + ".shizuku"} <= authorities,
            f"{apk}: wrong provider authorities")
    resources = dump(apk, "resources")
    path = re.search(r" xml/shortcuts\s+\(\) \(file\) (\S+)", resources)
    require(path, f"{apk}: no shortcut XML")
    shortcuts = dump(apk, "xmltree", "--file", path[1])
    targets = re.findall(r':targetPackage\([^)]+\)="([^"]+)"', shortcuts)
    require(len(targets) == 3 and set(targets) == {package}, f"{apk}: wrong shortcut target")
    with zipfile.ZipFile(apk) as z:
        dex = b"".join(z.read(p) for p in z.namelist() if re.fullmatch(r"classes\d*\.dex", p))
        for other in PACKAGES:
            if other != channel:
                require(f"/update/{other}.json".encode() not in dex, f"{apk}: other update feed found")
    print(f"{package} {version} ({code}), {channel}: {len(authorities)} providers, {len(targets)} shortcuts")
    return authorities, signer(apk), code


def built(edition):
    folder = ROOT / "app/build/outputs/apk" / edition / "release"
    import json
    meta = json.loads((folder / "output-metadata.json").read_text(encoding="utf8"))
    return folder / meta["elements"][0]["outputFile"]


def main():
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--previous", type=Path)
    previous = args.parse_args().previous
    standard, lab = built("standard"), built("lab")
    standard_ids, certs, code = inspect(standard, "stable")
    lab_ids, _, _ = inspect(lab, "lab")
    require(not standard_ids.intersection(lab_ids), "provider collision")
    if previous:
        prior_code, _ = read_version(previous, "stable")
        require(code >= prior_code, "Standard version downgrade")
        require(signer(previous) == certs, "Standard signer changed")
        require(permissions(standard) == permissions(previous), "Standard permissions changed")
    print("Edition checks passed")


if __name__ == "__main__":
    main()
