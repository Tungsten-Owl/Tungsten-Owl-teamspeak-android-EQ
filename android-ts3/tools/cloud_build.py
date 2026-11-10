#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""一行命令完成云端编译：打包 → 上传 → 远端 Gradle → 回传 APK。

用法（在 android-ts3/ 或仓库根目录都可以）：
    python android-ts3/tools/cloud_build.py
    python tools/cloud_build.py --tasks :app:assembleRelease
    python tools/cloud_build.py --skip-upload      # 复用远端已有源码包

连接信息读取 ServerConnet.txt（见 tools/cloud_ssh.py），编译机已预装：
  - JDK 21        /usr/lib/jvm/java-21-openjdk-amd64
  - Android SDK   /opt/android-sdk（platform 37.0 / build-tools 37.0.0 /
                  NDK 30.0.16248370 / cmake 3.22.1）
  - Gradle 由项目的 gradle-wrapper.jar 在远端自助下载到 ~/.gradle

本机不需要任何 JDK / SDK：源码包 + 该脚本即可产出 APK。
产物：android-ts3/dist/cloud/TS3Mobile-<版本>-debug.apk
"""
import argparse
import os
import re
import sys
import tarfile
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cloud_ssh import connect, find_config, parse_config, exec_stream, put_file  # noqa: E402

SRC_DIR = 'android-ts3'
MODULE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))  # android-ts3/
OUT_DIR = os.path.join(MODULE, 'dist', 'cloud')
REMOTE_HOME = '/home/tungsten'
REMOTE_TAR = REMOTE_HOME + '/ts3src.tgz'
REMOTE_WORK = REMOTE_HOME + '/ts3build'

BUILD_SCRIPT = r"""
set -eo pipefail
exec 2>&1
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
export PATH="$JAVA_HOME/bin:$PATH"
WORK=__WORK__
rm -rf "$WORK"
mkdir -p "$WORK"
tar -xzf __TAR__ -C "$WORK"
cd "$WORK"/__SRC__
echo "== java: $(java -version 2>&1 | head -1)"
echo "== sdk: platforms=$(ls $ANDROID_HOME/platforms | tr '\n' ' ') ndk=$(ls $ANDROID_HOME/ndk | tr '\n' ' ')"
echo "== build start $(date '+%F %T')"
# android-ts3 只提交了 gradlew.bat（Windows 项目）。Linux 上直接驱动同目录的
# wrapper jar，等价于 ./gradlew，且仍然使用项目声明的 Gradle 9.8.0。
java -Dorg.gradle.appname=gradlew \
     -classpath gradle/wrapper/gradle-wrapper.jar \
     org.gradle.wrapper.GradleWrapperMain \
     --no-daemon --console=plain __TASKS__
echo "== build done $(date '+%F %T')"
ls -lh app/build/outputs/apk/*/*.apk 2>/dev/null || true
"""


def package_source():
    os.makedirs(OUT_DIR, exist_ok=True)
    tar_path = os.path.join(OUT_DIR, 'ts3src.tgz')
    if not os.path.isdir(MODULE):
        raise SystemExit('找不到模块目录 %s' % MODULE)
    excluded = {'.git', 'build', '.gradle', 'dist', '.idea', '__pycache__'}
    count = 0
    with tarfile.open(tar_path, 'w:gz') as tar:
        for dirpath, dirnames, filenames in os.walk(MODULE):
            # dist/ 里是本脚本自己的产物（源码包 + APK），不进包
            dirnames[:] = [d for d in dirnames if d not in excluded]
            for name in filenames:
                full = os.path.join(dirpath, name)
                rel = os.path.relpath(full, MODULE).replace(os.sep, '/')
                info = tar.gettarinfo(full, arcname=SRC_DIR + '/' + rel)
                # 统一属主，避免远端解包出现 uid 1000 归属问题
                info.uid = info.gid = 0
                info.uname = info.gname = 'root'
                with open(full, 'rb') as handle:
                    tar.addfile(info, handle)
                count += 1
    size = os.path.getsize(tar_path) / 1024.0 / 1024.0
    print('== 源码打包 %d 个文件, %.1f MB -> %s' % (count, size, tar_path))
    return tar_path


def sync_back_version(sftp, remote_path, remote_build):
    """Build number is incremented by the build itself, on the server.

    The remote workspace is recreated from the source package on every run, so
    without writing the result back the next build would start from the same
    number again and every APK would carry the same version. The repo expects
    that bump to be committed, and this is the cloud equivalent.
    """
    local_path = os.path.join(MODULE, 'version.properties')
    current = None
    if os.path.isfile(local_path):
        text = open(local_path, encoding='utf-8', errors='replace').read()
        match = re.search(r'build=(\d+)', text)
        if match:
            current = int(match.group(1))
    if current is not None and current >= remote_build:
        return
    try:
        sftp.get(remote_path, local_path)
        print('== version.properties 回写本地 build=%d（下次构建从 %d 起算）'
              % (remote_build, remote_build + 1))
    except IOError:
        pass


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--tasks', default=':app:assembleDebug',
                    help='Gradle 任务（默认 :app:assembleDebug）')
    ap.add_argument('--skip-upload', action='store_true', help='复用远端已有源码包')
    ap.add_argument('--env', action='append', default=[], metavar='KEY=VALUE',
                    help='给远端构建/测试进程传环境变量，可重复（如 --env TS3_HOST=1.2.3.4）')
    args = ap.parse_args()

    cfg = parse_config(find_config())
    print("== 云端编译机 %s@%s:%d" % (cfg['user'], cfg['host'], cfg['port']))

    client = connect(cfg)
    try:
        sftp = client.open_sftp()
        if not args.skip_upload:
            tar_path = package_source()
            put_file(sftp, tar_path, REMOTE_TAR)
            print('== 上传完成 %s' % REMOTE_TAR)

        exports = ''.join('export %s\n' % item for item in args.env)
        script = (exports + BUILD_SCRIPT
                  .replace('__WORK__', REMOTE_WORK)
                  .replace('__TAR__', REMOTE_TAR)
                  .replace('__SRC__', SRC_DIR)
                  .replace('__TASKS__', args.tasks))
        local_script = os.path.join(OUT_DIR, 'remote_build.sh')
        with open(local_script, 'w', encoding='utf-8', newline='\n') as handle:
            handle.write(script)
        put_file(sftp, local_script, REMOTE_HOME + '/remote_build.sh')

        started = time.time()
        code, output = exec_stream(client,
                                   'bash %s/remote_build.sh' % REMOTE_HOME, timeout=7200)
        print('== 远端编译退出码 %d，耗时 %.1f 分钟' % (code, (time.time() - started) / 60.0))

        version = 'unknown'
        version_file = REMOTE_WORK + '/' + SRC_DIR + '/version.properties'
        remote_build = None
        try:
            with sftp.open(version_file) as handle:
                match = re.search(r'build=(\d+)', handle.read().decode('utf-8', 'replace'))
                if match:
                    remote_build = int(match.group(1))
                    version = '1.5.%d' % remote_build
        except IOError:
            pass

        if code == 0 and remote_build is not None:
            sync_back_version(sftp, version_file, remote_build)

        apks = []
        for abi in ('universal', ''):
            remote = '%s/%s/app/build/outputs/apk/debug/app-debug.apk' % (REMOTE_WORK, SRC_DIR)
            if abi:
                remote = '%s/%s/app/build/outputs/apk/debug/app-%s-debug.apk' % (
                    REMOTE_WORK, SRC_DIR, abi)
            try:
                sftp.stat(remote)
            except IOError:
                continue
            local = os.path.join(OUT_DIR, 'TS3Mobile-%s-debug.apk' % version)
            sftp.get(remote, local)
            apks.append(local)
            break

        sftp.close()
        if apks:
            for path in apks:
                print('== APK: %s (%.1f MB)' % (path, os.path.getsize(path) / 1024.0 / 1024.0))
        else:
            print('== 没有找到 APK，编译可能失败，见上面的日志')
        return 0 if code == 0 else code
    finally:
        client.close()


if __name__ == '__main__':
    sys.exit(main())
