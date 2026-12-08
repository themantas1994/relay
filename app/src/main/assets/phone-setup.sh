bash <<'RELAY_PHONE_SETUP'
set -eu
case "$(dpkg --print-architecture)" in
  aarch64|x86_64) ;;
  *) echo 'Relay needs 64-bit ARM or x86 Termux.'; exit 1 ;;
esac
pkg update -y </dev/tty
pkg install -y git openssh codex proot-distro </dev/tty
runtime="$HOME/.relay-phone"
project="$HOME/relay-project"
mkdir -p "$runtime/bin" "$project"
chmod 700 "$runtime"
if ! git -C "$project" rev-parse --git-dir >/dev/null 2>&1; then
  git -C "$project" init
fi
if ! proot-distro list --quiet | grep -Fxq relay-node; then
  proot-distro install node:22-bookworm --name relay-node </dev/tty
fi
proot-distro login relay-node -- /usr/local/bin/npm install --global @anthropic-ai/claude-code </dev/tty
proot-distro login relay-node -- mkdir -p /workspace
cat > "$runtime/bin/guest-cli" <<'GUEST'
#!/data/data/com.termux/files/usr/bin/bash
set -eu
exec proot-distro login relay-node --bind "$PWD:/workspace" --work-dir /workspace -- "/usr/local/bin/${0##*/}" "$@"
GUEST
chmod 700 "$runtime/bin/guest-cli"
ln -sf guest-cli "$runtime/bin/claude"
(cd "$project" && codex --version && "$runtime/bin/claude" --version)
cat > "$runtime/session" <<'SESSION'
#!/data/data/com.termux/files/usr/bin/bash
export PREFIX=/data/data/com.termux/files/usr
export PATH="$HOME/.relay-phone/bin:$PREFIX/bin:/system/bin"
exec "$PREFIX/bin/bash" -c "${SSH_ORIGINAL_COMMAND:?Missing Relay command}"
SESSION
chmod 700 "$runtime/session"
if [ ! -f "$runtime/host" ]; then ssh-keygen -q -t ecdsa -b 256 -N '' -f "$runtime/host"; fi
printf '%s\n' '__RELAY_PUBLIC_KEY__' > "$runtime/authorized_keys"
chmod 600 "$runtime/authorized_keys"
cat > "$runtime/sshd_config" <<CONFIG
ListenAddress 127.0.0.1
Port 18022
HostKey $runtime/host
PidFile $runtime/sshd.pid
AuthorizedKeysFile $runtime/authorized_keys
AuthenticationMethods publickey
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitUserEnvironment no
DisableForwarding yes
ForceCommand $runtime/session
CONFIG
cat > "$runtime/start" <<'START'
#!/data/data/com.termux/files/usr/bin/bash
set -eu
dir="$HOME/.relay-phone"
if [ -s "$dir/sshd.pid" ] && kill -0 "$(cat "$dir/sshd.pid")" 2>/dev/null; then
  echo 'Relay listener is already running.'
else
  sshd -t -f "$dir/sshd_config"
  sshd -f "$dir/sshd_config" -E "$dir/sshd.log"
fi
START
chmod 700 "$runtime/start"
"$runtime/start"
echo "Relay username: $(whoami)"
ssh-keygen -lf "$runtime/host.pub"
echo 'Open Relay and enter this username. After restarting Android, run ~/.relay-phone/start in Termux.'
RELAY_PHONE_SETUP
