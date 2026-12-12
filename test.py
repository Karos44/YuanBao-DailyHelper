"""Run JVM rule & UI-selector regression tests."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess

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
    raise RuntimeError("JDK not found.")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--tools", type=Path, default=ROOT / ".android-tools")
    parser.add_argument("--build", type=Path, default=ROOT / "build")
    args = parser.parse_args()

    tools = args.tools.resolve()
    build = args.build.resolve()
    out = build / "ui-tests"
    out.mkdir(parents=True, exist_ok=True)
    android = tools / "platform-35_r02/android-35/android.jar"
    jdk = find_jdk()

    sources = (
        list((ROOT / "app/src/main/java").rglob("*.java"))
        + list((build / "gen").rglob("*.java"))
        + list((ROOT / "tests").rglob("*.java"))
    )
    cmd = [str(jdk / "bin/javac.exe"), "-encoding", "UTF-8", "--release", "8", "-classpath", str(android), "-d", str(out)] + [str(p) for p in sources]
    with (build / "ui-test-compile.log").open("w", encoding="utf-8") as log:
        res = subprocess.run(cmd, stdout=log, stderr=log)
    if res.returncode:
        raise RuntimeError("Compilation failed; see " + str(build / "ui-test-compile.log"))
    for main_cls in ["RulesTest", "local.yuanbao.helper.UiTest", "local.yuanbao.helper.UpdateCacheTest", "local.yuanbao.helper.UpdateTransferTest"]:
        subprocess.run([str(jdk / "bin/java.exe"), "-cp", str(out) + os.pathsep + str(android), main_cls], check=True)


if __name__ == "__main__":
    main()
