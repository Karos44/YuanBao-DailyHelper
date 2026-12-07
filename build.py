"""Build YuanBao-DailyHelper APK with official Android platform/build tools (no Gradle needed)."""
import argparse
import hashlib
import os
import re
from pathlib import Path
import shutil
import subprocess
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parent


def find_jdk() -> Path:
    env_home = os.environ.get("JAVA_HOME", "")
    if env_home and (Path(env_home) / "bin/javac.exe").exists():
        return Path(env_home)
    default_jdk = Path("C:/Program Files/Java/jdk-21")
    if (default_jdk / "bin/javac.exe").exists():
        return default_jdk
    javac = shutil.which("javac")
    if javac:
        return Path(javac).resolve().parent.parent
    raise RuntimeError("JDK not found. Please install JDK 17+ or set JAVA_HOME.")


def main():
    parser = argparse.ArgumentParser(description="Build YuanBao-DailyHelper APK")
    parser.add_argument("--release", action="store_true", help="Build release APK (debuggable=false, release.keystore)")
    parser.add_argument("--tools", type=Path, default=ROOT / ".android-tools")
    parser.add_argument("--build", type=Path, default=ROOT / "build")
    parser.add_argument("--keystore", type=Path, default=None)
    parser.add_argument("--storepass", default="yuanbao-release")
    parser.add_argument("--alias", default="yuanbao")
    args = parser.parse_args()

    tools = args.tools.resolve()
    build = args.build.resolve()
    tools.mkdir(parents=True, exist_ok=True)
    build.mkdir(parents=True, exist_ok=True)

    packages = [
        ("platform-35_r02.zip", "0bb560a90a7a2cbd0dd8348224d518b638fe7949"),
        ("build-tools_r35_windows.zip", "af059bb67cf7786f45ee0db85e2d24985df1b4b6"),
    ]
    for name, digest in packages:
        dest = tools / name.removesuffix(".zip")
        if dest.exists() and list(dest.iterdir()):
            continue
        archive = tools / name
        if not archive.exists():
            print(f"Downloading {name}...", flush=True)
            urllib.request.urlretrieve("https://dl.google.com/android/repository/" + name, archive)
        if hashlib.sha1(archive.read_bytes()).hexdigest() != digest:
            raise RuntimeError("Official SDK archive checksum mismatch: " + name)
        with zipfile.ZipFile(archive) as z:
            z.extractall(dest)

    jdk = find_jdk()
    env = os.environ.copy()
    env["JAVA_HOME"] = str(jdk)
    env["PATH"] = str(jdk / "bin") + os.pathsep + env["PATH"]

    def run(*command):
        subprocess.run([str(x) for x in command], check=True, env=env)

    bt = tools / "build-tools_r35_windows/android-15"
    platform = tools / "platform-35_r02/android-35/android.jar"
    main_dir = ROOT / "app/src/main"
    gen = build / "gen"
    classes = build / "classes"
    dex = build / "dex"
    for p in (gen, classes, dex):
        if p.exists():
            shutil.rmtree(p)
        p.mkdir(parents=True, exist_ok=True)

    manifest_src = main_dir / "AndroidManifest.xml"
    manifest_text = manifest_src.read_text(encoding="utf-8")
    ver_match = re.search(r'android:versionName="([^"]+)"', manifest_text)
    version_name = ver_match.group(1) if ver_match else "0.0.0"

    manifest_use = manifest_src
    if args.release:
        manifest_use = build / "AndroidManifest.release.xml"
        manifest_use.write_text(
            manifest_text.replace('android:debuggable="true"', 'android:debuggable="false"'),
            encoding="utf-8",
        )

    run(bt / "aapt2.exe", "compile", "--dir", main_dir / "res", "-o", build / "resources.zip")
    link_cmd = [
        bt / "aapt2.exe", "link", "-o", build / "base.apk", "-I", platform,
        "--manifest", manifest_use, "--java", gen,
        "--min-sdk-version", "26", "--target-sdk-version", "35", "--auto-add-overlay",
    ]
    if (main_dir / "assets").exists():
        link_cmd += ["-A", main_dir / "assets"]
    link_cmd += [build / "resources.zip"]
    run(*link_cmd)

    sources = list((main_dir / "java").rglob("*.java")) + list(gen.rglob("*.java"))
    response = build / "sources.txt"
    response.write_text("\n".join('"' + str(p).replace("\\", "/") + '"' for p in sources), "utf-8")
    run(jdk / "bin/javac.exe", "-encoding", "UTF-8", "--release", "8", "-classpath", platform, "-d", classes, "@" + str(response))
    run(jdk / "bin/jar.exe", "cf", build / "classes.jar", "-C", classes, ".")
    run(jdk / "bin/java.exe", "-cp", bt / "lib/d8.jar", "com.android.tools.r8.D8", "--lib", platform, "--min-api", "26", "--output", dex, build / "classes.jar")

    shutil.copyfile(build / "base.apk", build / "unsigned.apk")
    with zipfile.ZipFile(build / "unsigned.apk", "a", zipfile.ZIP_DEFLATED) as z:
        for p in dex.glob("*.dex"):
            z.write(p, p.name)
    run(bt / "zipalign.exe", "-f", "4", build / "unsigned.apk", build / "aligned.apk")

    if args.release:
        key = args.keystore or (ROOT / "release.keystore")
        alias = args.alias
        storepass = args.storepass
        if not key.exists():
            run(
                jdk / "bin/keytool.exe", "-genkeypair", "-keystore", key, "-alias", alias,
                "-storepass", storepass, "-keypass", storepass, "-keyalg", "RSA",
                "-keysize", "2048", "-validity", "10000", "-dname", "CN=Karos44,O=YuanBao-DailyHelper,C=CN",
            )
    else:
        key = args.keystore or (ROOT / "debug.keystore")
        alias = "androiddebugkey"
        storepass = "android"
        if not key.exists():
            run(
                jdk / "bin/keytool.exe", "-genkeypair", "-keystore", key, "-alias", alias,
                "-storepass", storepass, "-keypass", storepass, "-keyalg", "RSA",
                "-keysize", "2048", "-validity", "10000", "-dname", "CN=Android Debug,O=Personal,C=CN",
            )

    dist = ROOT / "dist"
    dist.mkdir(exist_ok=True)
    suffix = "" if args.release else "-debug"
    out = dist / f"YuanBao-DailyHelper_v{version_name}{suffix}.apk"
    run(
        jdk / "bin/java.exe", "-jar", bt / "lib/apksigner.jar", "sign",
        "--ks", key, "--ks-key-alias", alias, "--ks-pass", "pass:" + storepass,
        "--out", out, build / "aligned.apk",
    )
    run(jdk / "bin/java.exe", "-jar", bt / "lib/apksigner.jar", "verify", "--verbose", out)
    print("APK:", out, flush=True)


if __name__ == "__main__":
    main()
