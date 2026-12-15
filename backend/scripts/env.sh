#!/bin/bash
# Source this before running backend commands:  . backend/scripts/env.sh
#
# It changes nothing permanently. It puts a Node 22 runtime and a Java 21+ runtime on
# PATH for the current shell only, and only when suitable ones are not already there.
#
#   Node 22  -- the newest Cloud Functions runtime Firebase supports (checked against
#               firebase.google.com/docs/functions/manage-functions, 15 December 2026).
#               On the development laptop it is the official nodejs.org binary,
#               SHA-256-verified, unpacked under $HOME/.local/node. Override with
#               SOSWITCH_NODE_HOME.
#   Java 21+ -- needed by the Firestore emulator. The JDK bundled with Android Studio is
#               used when the system java is older. Override with JAVA_HOME.

_node_ok() { command -v node >/dev/null 2>&1 && node -e 'process.exit(+process.versions.node.split(".")[0]===22?0:1)'; }
if ! _node_ok; then
  _nh="${SOSWITCH_NODE_HOME:-$(ls -d "$HOME"/.local/node/node-v22.*-darwin-arm64 2>/dev/null | sort -V | tail -1)}"
  if [ -n "$_nh" ] && [ -x "$_nh/bin/node" ]; then
    export PATH="$_nh/bin:$PATH"
  else
    echo "env.sh: no Node 22 found. Install Node 22 or set SOSWITCH_NODE_HOME." >&2
  fi
fi

_java_ok() { command -v java >/dev/null 2>&1 && java -version 2>&1 | grep -Eq 'version "(2[1-9]|[3-9][0-9])'; }
if ! _java_ok; then
  _jbr="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  if [ -z "$JAVA_HOME" ] && [ -x "$_jbr/bin/java" ]; then export JAVA_HOME="$_jbr"; fi
  [ -n "$JAVA_HOME" ] && export PATH="$JAVA_HOME/bin:$PATH"
fi
unset -f _node_ok _java_ok
