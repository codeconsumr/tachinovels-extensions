"""Builds the extension repo (index.min.json, repo.json, apk/, icon/) from the release APKs.

    python tools/build_repo.py            # build every extension and write ./repo
    python tools/build_repo.py --publish  # and push ./repo to the `repo` branch

The app reads the repo from https://raw.githubusercontent.com/codeconsumr/tachinovels-extensions/repo.
Run it with signing.properties in place, so every release is signed with the same key.
"""
import glob
import hashlib
import json
import os
import shutil
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "repo")
REPO_META = {
    "name": "TachiNovels extensions",
    "shortName": "tachinovels",
    "website": "https://github.com/codeconsumr/tachinovels-extensions",
}


def sdk_dir():
    for line in open(os.path.join(ROOT, "local.properties"), encoding="utf-8"):
        if line.startswith("sdk.dir="):
            return line.split("=", 1)[1].strip().replace("\\:", ":").replace("\\\\", "\\")
    return os.environ.get("ANDROID_HOME", "")


def apksigner():
    tools = sorted(glob.glob(os.path.join(sdk_dir(), "build-tools", "*")))
    name = "apksigner.bat" if os.name == "nt" else "apksigner"
    return os.path.join(tools[-1], name)


def source_id(name, lang, version_id=1):
    """Same as HttpSource.id in the app: the first 8 bytes of md5("name/lang/version"), as a positive long."""
    digest = hashlib.md5(f"{name.lower()}/{lang}/{version_id}".encode()).digest()
    return int.from_bytes(digest[:8], "big") & 0x7FFFFFFFFFFFFFFF


def fingerprint(apk):
    out = subprocess.run([apksigner(), "verify", "--print-certs", apk], capture_output=True, text=True, check=True).stdout
    for line in out.splitlines():
        if "certificate SHA-256 digest:" in line:
            return line.split(":", 1)[1].strip().lower()
    raise SystemExit(f"No signer in {apk}")


def main():
    if not os.path.exists(os.path.join(ROOT, "signing.properties")):
        raise SystemExit("signing.properties is missing: releases must be signed with the repo key")
    gradlew = os.path.join(ROOT, "gradlew.bat" if os.name == "nt" else "gradlew")
    subprocess.run([gradlew, "-q", "assembleRelease", "writeExtensionInfo"], cwd=ROOT, check=True)

    keep_git = os.path.isdir(os.path.join(OUT, ".git"))
    if os.path.isdir(OUT):
        for entry in os.listdir(OUT):
            if entry != ".git":
                path = os.path.join(OUT, entry)
                shutil.rmtree(path) if os.path.isdir(path) else os.remove(path)
    os.makedirs(os.path.join(OUT, "apk"), exist_ok=True)
    os.makedirs(os.path.join(OUT, "icon"), exist_ok=True)

    index, keys = [], set()
    for info_file in sorted(glob.glob(os.path.join(ROOT, "src", "*", "*", "build", "extension-info.json"))):
        ext_dir = os.path.dirname(os.path.dirname(info_file))
        info = json.load(open(info_file, encoding="utf-8"))
        apk = os.path.join(ext_dir, "build", "outputs", "apk", "release", info["apk"])
        keys.add(fingerprint(apk))
        shutil.copy(apk, os.path.join(OUT, "apk", info["apk"]))
        icon = os.path.join(ext_dir, "res", "mipmap-xxxhdpi", "ic_launcher.png")
        if os.path.exists(icon):
            shutil.copy(icon, os.path.join(OUT, "icon", info["pkg"] + ".png"))
        index.append({
            "name": "TachiNovels: " + info["name"],
            "pkg": info["pkg"],
            "apk": info["apk"],
            "lang": info["lang"],
            "code": info["code"],
            "version": info["version"],
            "nsfw": 0,
            "sources": [
                {"name": s["name"], "lang": s["lang"], "id": str(source_id(s["name"], s["lang"], s.get("versionId", 1))),
                 "baseUrl": s.get("baseUrl", "")}
                for s in info["sources"]
            ],
        })
    if len(keys) != 1:
        raise SystemExit(f"Every APK must share one signing key, found {len(keys)}")

    json.dump(index, open(os.path.join(OUT, "index.min.json"), "w", encoding="utf-8"), separators=(",", ":"), ensure_ascii=False)
    json.dump(index, open(os.path.join(OUT, "index.json"), "w", encoding="utf-8"), indent=2, ensure_ascii=False)
    json.dump({"meta": {**REPO_META, "signingKeyFingerprint": keys.pop()}},
              open(os.path.join(OUT, "repo.json"), "w", encoding="utf-8"), indent=2)
    print(f"Wrote {len(index)} extensions to {OUT}")

    if "--publish" in sys.argv:
        publish(keep_git)


def publish(keep_git):
    origin = subprocess.run(["git", "remote", "get-url", "origin"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.strip()
    git = lambda *a: subprocess.run(["git", *a], cwd=OUT, check=True)
    if not keep_git:
        git("init", "-q")
        git("checkout", "-q", "-b", "repo")
        git("remote", "add", "origin", origin)
        # Keep the branch's history when it already exists.
        if subprocess.run(["git", "fetch", "-q", "origin", "repo"], cwd=OUT).returncode == 0:
            git("reset", "-q", "--soft", "FETCH_HEAD")
    git("add", "-A")
    if subprocess.run(["git", "diff", "--cached", "--quiet"], cwd=OUT).returncode == 0:
        print("Repo unchanged")
        return
    git("commit", "-q", "-m", "Update extensions")
    git("push", "-q", "origin", "repo")
    print("Published to the repo branch")


if __name__ == "__main__":
    main()
