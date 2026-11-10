#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""读取 ServerConnet.txt，通过 SSH 在云端编译机上执行命令 / 传输文件。

ServerConnet.txt（由用户维护，放在仓库目录或其父目录均可）：

    <user>@<host> -p <port>
    passwd:<password>

脚本只解析 user@host -p port 与 passwd/password/密码 两项，其余说明文字会被忽略。
该文件已被 .gitignore 排除；真实连接信息请勿写进代码或提交到仓库。

用法：
    python tools/cloud_ssh.py "uname -a"
    python tools/cloud_ssh.py -f build_cloud.sh          # 执行本地脚本（base64 传输，无换行/引号问题）
    python tools/cloud_ssh.py --put LOCAL REMOTE         # 上传
    python tools/cloud_ssh.py --get REMOTE LOCAL         # 下载
    python tools/cloud_ssh.py --put-dir LOCALDIR REMOTEDIR  # 递归上传目录

注意（Git Bash）：远端绝对路径会被 MSYS 改写成 Windows 路径，
调用时请加 MSYS_NO_PATHCONV=1。
"""
import argparse
import base64
import os
import re
import stat
import sys

import paramiko

HERE = os.path.dirname(os.path.abspath(__file__))
CANDIDATES = [
    os.path.join(HERE, '..', 'ServerConnet.txt'),
    os.path.join(HERE, '..', '..', 'ServerConnet.txt'),
    os.path.join(HERE, '..', '..', '..', 'ServerConnet.txt'),
]


def find_config():
    for path in CANDIDATES:
        path = os.path.abspath(path)
        if os.path.isfile(path):
            return path
    raise SystemExit('未找到 ServerConnet.txt')


def parse_config(path):
    text = open(path, 'r', encoding='utf-8', errors='replace').read()
    m = re.search(r'([\w.\-]+)@([\w.\-]+)\s*-p\s*(\d+)', text)
    if not m:
        raise SystemExit('ServerConnet.txt 未找到 user@host -p port')
    pm = re.search(r'(?:passwd|password|密码)\s*[:：]\s*(\S+)', text, re.I)
    if not pm:
        raise SystemExit('ServerConnet.txt 未找到密码')
    return {'user': m.group(1), 'host': m.group(2), 'port': int(m.group(3)),
            'password': pm.group(1)}


def connect(cfg, timeout=25):
    client = paramiko.SSHClient()
    client.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    client.connect(hostname=cfg['host'], port=cfg['port'], username=cfg['user'],
                   password=cfg['password'], timeout=timeout,
                   allow_agent=False, look_for_keys=False)
    return client


def exec_stream(client, command, quiet=False, timeout=3600):
    """执行命令并实时回显，返回 (exit_code, output)。"""
    chan = client.get_transport().open_session()
    chan.settimeout(timeout)
    chan.exec_command(command)
    chunks = []
    reader = chan.makefile('rb')
    for raw in iter(reader.readline, b''):
        line = raw.decode('utf-8', 'replace')
        chunks.append(line)
        if not quiet:
            sys.stdout.write(line)
            sys.stdout.flush()
    reader.close()
    code = chan.recv_exit_status()
    chan.close()
    return code, ''.join(chunks)


def run_script(client, script_path, quiet=False):
    data = open(script_path, 'rb').read().replace(b'\r\n', b'\n')
    payload = base64.b64encode(data).decode('ascii')
    command = "echo '%s' | base64 -d | bash -s" % payload
    return exec_stream(client, command, quiet=quiet)


def put_file(sftp, local, remote):
    if os.path.isdir(local):
        try:
            sftp.stat(remote)
        except IOError:
            sftp.mkdir(remote)
        for name in sorted(os.listdir(local)):
            put_file(sftp, os.path.join(local, name), remote.rstrip('/') + '/' + name)
        return sorted(os.listdir(local))
    sftp.put(local, remote, confirm=True)
    return remote


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('command', nargs='?')
    ap.add_argument('-f', '--file', help='执行本地脚本内容（自动去 CRLF）')
    ap.add_argument('--put', nargs=2, metavar=('LOCAL', 'REMOTE'))
    ap.add_argument('--get', nargs=2, metavar=('REMOTE', 'LOCAL'))
    ap.add_argument('--raw', action='store_true', help='静默输出')
    args = ap.parse_args()

    cfg = parse_config(find_config())
    print(f"[cloud] {cfg['user']}@{cfg['host']}:{cfg['port']}", file=sys.stderr)
    client = connect(cfg)
    try:
        if args.put:
            sftp = client.open_sftp()
            put_file(sftp, os.path.abspath(args.put[0]), args.put[1])
            sftp.close()
            print('uploaded', args.put[0], '->', args.put[1])
            return 0
        if args.get:
            sftp = client.open_sftp()
            local = os.path.abspath(args.get[1])
            parent = os.path.dirname(local)
            if parent and not os.path.isdir(parent):
                os.makedirs(parent)
            sftp.get(args.get[0], local)
            sftp.close()
            print('downloaded', args.get[0], '->', local)
            return 0
        if args.file:
            code, out = run_script(client, args.file, quiet=args.raw)
            if args.raw:
                sys.stdout.write(out)
            return code
        if not args.command:
            ap.error('需要命令、--file、--put 或 --get')
        code, out = exec_stream(client, args.command, quiet=args.raw)
        if args.raw:
            sys.stdout.write(out)
        return code
    finally:
        client.close()


if __name__ == '__main__':
    sys.exit(main())
