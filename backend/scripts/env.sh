#!/bin/bash
# source this before running backend commands with  . backend/scripts/env.sh
#
# it changes nothing permanently and only adds node 22 and java 21 or newer to the path of
# the current shell when suitable versions are missing. node 22 is the newest runtime cloud
# functions supports and on this laptop it is the checksum verified nodejs.org build under
# $HOME/.local/node, which SOSWITCH_NODE_HOME overrides. the firestore emulator needs java,
# and android studio's bundled jdk is used when the system one is older, which JAVA_HOME
# overrides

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
