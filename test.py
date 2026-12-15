"""Run JVM rule & UI-selector regression tests."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parent


def find_jdk_bin() -> Path:
    env_home = os.environ.get("JAVA_HOME", "")
    if env_home and (Path(env_home) / "bin/javac.exe").exists():
        return Path(env_home) / "bin"
    default_jdk = Path("C:/Program Files/Java/jdk-21")
    if (default_jdk / "bin/javac.exe").exists():
        return default_jdk / "bin"
    javac = shutil.which("javac")
    if javac:
        return Path(javac).parent
    raise RuntimeError("JDK not found.")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--tools", type=Path, default=ROOT / ".android-tools")
    parser.add_argument("--build", type=Path, default=ROOT / "build")
    args = parser.parse_args()

    tools = args.tools.resolve()
    build = args.build.resolve()
    out = build / "ui-tests"
    flow = build / "flow-tests"
    for directory in (out, flow):
        if directory.resolve() != directory:
            raise RuntimeError("Unexpected test output path: " + str(directory))
        if directory.exists():
            shutil.rmtree(directory)
        directory.mkdir(parents=True)
    android = tools / "platform-35_r02/android-35/android.jar"
    jdk_bin = find_jdk_bin()

    sources = (
        list((ROOT / "app/src/main/java").rglob("*.java"))
        + list((build / "gen").rglob("*.java"))
        + [p for p in (ROOT / "tests").rglob("*.java")
           if p.relative_to(ROOT / "tests").parts[0] != "runtime" and p.name != "EngineFlowTest.java"]
    )
    cmd = [str(jdk_bin / "javac.exe"), "-encoding", "UTF-8", "--release", "8", "-classpath", str(android), "-d", str(out)] + [str(p) for p in sources]
    with (build / "ui-test-compile.log").open("w", encoding="utf-8") as log:
        res = subprocess.run(cmd, stdout=log, stderr=log)
    if res.returncode:
        raise RuntimeError("Compilation failed; see " + str(build / "ui-test-compile.log"))
    # Compile device-free flow tests separately so the Android API surface of the app
    # is still checked against android.jar. Only the replay JVM sees these tiny stubs.
    cp = str(out) + os.pathsep + str(android)
    replay = [ROOT / "tests/EngineFlowTest.java"] + list((ROOT / "tests/runtime").rglob("*.java"))
    subprocess.run([str(jdk_bin / "javac.exe"), "-encoding", "UTF-8", "--release", "8", "-classpath", cp,
                    "-d", str(flow)] + [str(p) for p in replay], check=True)
    subprocess.run([str(jdk_bin / "java.exe"), "-cp", str(flow) + os.pathsep + cp,
                    "local.yuanbao.helper.EngineFlowTest"], check=True)
    for main_cls in ["RulesTest", "local.yuanbao.helper.UiTest", "local.yuanbao.helper.UpdateCacheTest", "local.yuanbao.helper.UpdateTransferTest"]:
        subprocess.run([str(jdk_bin / "java.exe"), "-cp", str(out) + os.pathsep + str(android), main_cls], check=True)


if __name__ == "__main__":
    main()
