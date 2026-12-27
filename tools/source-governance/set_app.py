#!/usr/bin/env python3
"""改 App 运行参数并重启（线程数 / 校验超时 / 域名预检 / 报错注释）

用法: python3 set_app.py <threadCount> <timeoutMs>
"""
import re
import subprocess
import sys
import time

ADB = "/Users/linhongyi/Library/Android/sdk/platform-tools/adb"
PKG = "com.legado.app.debug"
PREFS = f"/data/data/{PKG}/shared_prefs/{PKG}_preferences.xml"
DB = f"/data/data/{PKG}/databases/legado.db"


def sh(*args):
    return subprocess.run([ADB, *args], capture_output=True, text=True)


def main():
    threads = sys.argv[1] if len(sys.argv) > 1 else "64"
    timeout = sys.argv[2] if len(sys.argv) > 2 else "30000"
    sh("shell", "am", "force-stop", PKG)
    time.sleep(2)
    sh("pull", PREFS, "/tmp/_prefs.xml")
    s = open("/tmp/_prefs.xml").read()
    if 'name="threadCount"' in s:
        s = re.sub(r'<int name="threadCount" value="\d+" />',
                   f'<int name="threadCount" value="{threads}" />', s)
    else:
        s = s.replace("</map>", f'    <int name="threadCount" value="{threads}" />\n</map>')
    open("/tmp/_prefs.xml", "w").write(s)
    sh("push", "/tmp/_prefs.xml", PREFS)
    uid = sh("shell", "stat", "-c", "%u", f"/data/data/{PKG}").stdout.strip()
    sh("shell", f"chown {uid}:{uid} {PREFS}; chmod 660 {PREFS}")
    sh("shell", f"rm -f {DB}-wal {DB}-shm")
    sh("shell", "sqlite3", DB,
       f"insert or replace into caches values('checkSourceTimeout','{timeout}',0),"
       "('checkDomain','false',0),('wSourceComment','false',0);")
    sh("shell", "am", "start", "-n", f"{PKG}/io.legado.app.ui.main.MainActivity")
    time.sleep(8)
    sh("shell", "am", "start-foreground-service", "-n", f"{PKG}/io.legado.app.service.WebService")
    time.sleep(3)
    sh("forward", "tcp:1122", "tcp:1122")
    print(f"app restarted: threads={threads} timeout={timeout}ms")


if __name__ == "__main__":
    main()
