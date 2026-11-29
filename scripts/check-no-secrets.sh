#!/bin/sh
# T105, Constitution X: fails if a Sentry DSN or another credential is committed.
set -eu
cd "$(dirname "$0")/.."
fail=0
# Sentry DSNs: <32 hex>@<host>/<project>, with or without a scheme (xcconfig writes https:/$()/).
# Docs are scanned too; examples must use a placeholder.
if git grep -nE '[0-9a-f]{32}@[A-Za-z0-9.-]+/[0-9]+' >/dev/null; then
  git grep -nE '[0-9a-f]{32}@[A-Za-z0-9.-]+/[0-9]+' | sed 's/[0-9a-f]\{32\}@/<redacted>@/'
  echo "a Sentry DSN is committed"; fail=1
fi
for pattern in 'sntrys_[A-Za-z0-9_]{20,}' 'sntryu_[A-Za-z0-9]{20,}' 'phc_[A-Za-z0-9]{30,}' \
               'AKIA[0-9A-Z]{16}' '-----BEGIN [A-Z ]*PRIVATE KEY-----'; do
  if git grep -nE -e "$pattern" >/dev/null; then
    echo "something that looks like a secret matches $pattern"; fail=1
  fi
done
if git ls-files | grep -E '(^|/)Secrets\.xcconfig$|\.p12$|\.jks$|\.keystore$' ; then
  echo "a secrets or signing file is committed"; fail=1
fi
exit $fail
