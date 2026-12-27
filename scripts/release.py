#!/usr/bin/env python3
"""本地正式发版打包脚本（只递增 versionCode + 打出固定签名 Release 包，绝不推送 GitHub）。

用法：
    python scripts/release.py            # versionCode + 1，versionName 不变
    python scripts/release.py 3.4.5      # versionCode + 1，versionName 改为 3.4.5

安全约定：
  - 仅当用户明确要求正式上传发版时才运行本脚本并手动上传产物。
  - 密码只从本机 keystore.properties 读取，脚本不打印、不写入日志。
"""
import hashlib
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def bump_gradle(version_name=None):
    gradle_path = os.path.join(ROOT, "app", "build.gradle")
    with open(gradle_path, "rb") as f:
        text = f.read().decode("utf-8")
    m = re.search(r"versionCode\s+(\d+)", text)
    if not m:
        raise SystemExit("未找到 versionCode")
    old_code = int(m.group(1))
    new_code = old_code + 1
    text = re.sub(r"versionCode\s+\d+", "versionCode %d" % new_code, text, count=1)
    if version_name:
        if not re.match(r"^\d+\.\d+\.\d+$", version_name):
            raise SystemExit("versionName 需形如 3.4.5")
        text = re.sub(r'versionName\s+"[^"]+"', 'versionName "%s"' % version_name, text, count=1)
    with open(gradle_path, "wb") as f:
        f.write(text.encode("utf-8"))
    return old_code, new_code


def main():
    version_name = sys.argv[1] if len(sys.argv) > 1 else None
    if not os.path.exists(os.path.join(ROOT, "keystore.properties")):
        raise SystemExit("缺少本机 keystore.properties，拒绝打正式包")
    old_code, new_code = bump_gradle(version_name)
    print("versionCode: %d -> %d" % (old_code, new_code))

    env = dict(os.environ)
    jdk = os.path.join(os.environ.get("TEMP", ""), "vkbuild", "jdk17")
    if os.path.isdir(jdk):
        env["JAVA_HOME"] = jdk
        env["PATH"] = os.path.join(jdk, "bin") + os.pathsep + env.get("PATH", "")
    env["GRADLE_OPTS"] = "-Dorg.gradle.native=false"
    gradlew = os.path.join(ROOT, "gradlew.bat" if os.name == "nt" else "gradlew")
    cmd = [gradlew, "--no-daemon", "--console=plain", ":app:assembleRelease"]
    aapt2 = os.path.join(os.environ.get("TEMP", ""), "vkbuild", "aapt2.exe")
    if os.path.exists(aapt2):
        cmd.append("-Pandroid.aapt2FromMavenOverride=" + aapt2)
    subprocess.check_call(cmd, cwd=ROOT, env=env)

    apk_dir = os.path.join(ROOT, "app", "build", "outputs", "apk", "release")
    apks = [f for f in os.listdir(apk_dir) if f.endswith(".apk")]
    if not apks:
        raise SystemExit("未找到 Release APK 产物")
    apk_path = os.path.join(apk_dir, sorted(apks)[-1])
    digest = hashlib.sha256(open(apk_path, "rb").read()).hexdigest()
    print("APK: %s" % apk_path)
    print("SHA256: %s" % digest)
    print("未执行任何 Git 提交或推送。确认用户明确要求上传后，再手动 commit/push 并更新 Release。")


if __name__ == "__main__":
    main()
