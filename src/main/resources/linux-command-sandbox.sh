#!/bin/sh
# This script starts inside fresh user, mount, PID, network and IPC namespaces.
set -eu
umask 077
ulimit -c 0
# Root in this namespace must map to an unprivileged user outside it.
test "$(awk 'NR == 1 { print $2 }' /proc/self/uid_map)" -ne 0
java=$(readlink -f /usr/bin/java)
case "$java" in
    /usr/lib/jvm/*/bin/java) ;;
    *) exit 125 ;;
esac
test -x "$java"
jdk=${java%/bin/java}

# The mount exists only in this namespace. Nothing is mounted from the host workspace.
mount -t tmpfs -o size=384m,nosuid,nodev,mode=0700 tmpfs /tmp
root=/tmp/agent-root
mkdir -p "$root/usr/lib" "$root/dev" "$root/proc" "$root/tmp" "$root/workspace"
# Bind only runtime directories. WSL has host mounts under /usr/lib/wsl.
for directory in /usr/bin /usr/share /usr/lib64 /usr/lib/*-linux-gnu "$jdk"; do
    if [ -d "$directory" ]; then
        mkdir -p "$root$directory"
        mount --bind "$directory" "$root$directory"
        mount -o remount,bind,ro,nosuid,nodev "$root$directory"
    fi
done
ln -s usr/bin "$root/bin"
ln -s usr/lib "$root/lib"
ln -s usr/lib64 "$root/lib64"
mount -t proc -o ro,nosuid,nodev,noexec proc "$root/proc"
for device in null zero random urandom; do
    touch "$root/dev/$device"
    mount --bind "/dev/$device" "$root/dev/$device"
done

case "$1" in
    java_version)
        set -- "$java" -version
        ;;
    maven_test)
        maven=$(readlink -f /usr/bin/mvn)
        test -x "$maven"
        # Ubuntu packages symlink the classloader configuration into /etc.
        if [ -f /etc/maven/m2.conf ]; then
            mkdir -p "$root/etc/maven/logging"
            cp -- /etc/maven/m2.conf "$root/etc/maven/m2.conf"
        fi
        cp -RPx -- . "$root/workspace/"
        set -- /bin/sh -c '
            cd /workspace
            exec "$1" -o -B -ntp -Dstyle.color=never -Dmaven.repo.local=/workspace/.mvn/repository test
        ' maven "$maven"
        ;;
    *)
        exit 125
        ;;
esac

# The project runs after chroot and capability removal, with a fresh environment.
cd /
exec /usr/sbin/chroot "$root" /usr/bin/setpriv --no-new-privs --bounding-set=-all \
    --inh-caps=-all --ambient-caps=-all /usr/bin/env -i \
    HOME=/tmp PATH="$jdk/bin:/usr/bin:/bin" JAVA_HOME="$jdk" LC_ALL=C.UTF-8 \
    /bin/sh -c 'printf "ADAPTIVE_SANDBOX_READY\n"; exec "$@"' agent-command "$@"
