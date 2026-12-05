#!/usr/bin/env bash
# Run every static check that is possible without the Android SDK / a device.
set -uo pipefail
cd "$(dirname "$0")/.."
fail=0

run() {
  echo "── $* "
  if "$@"; then :; else fail=1; fi
  echo
}

run python3 tools/verify.py
run python3 tools/typecheck.py
run python3 tools/semcheck.py
run python3 tools/template_check.py --selftest
run python3 tools/node_spec_check.py
run python3 tools/simulate.py --selftest

if command -v node >/dev/null 2>&1; then
  run node --check cn/app/src/main/assets/web/agent.js
fi

if [ $fail -eq 0 ]; then
  echo "ALL CHECKS PASSED"
else
  echo "SOME CHECKS FAILED"
fi
exit $fail
