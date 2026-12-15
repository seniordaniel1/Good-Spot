#!/usr/bin/env bash
# Tests for check-rds.sh (session 12). Same approach as
# check-account-baseline.test.sh: a fake `aws` program first on PATH answers
# from FAKE_* variables, so each test describes one state of the account.
#
# What this does NOT test: that the --query expressions fit real AWS output.
# Running the checker once against the real account covers that.
#
# Usage: scripts/aws/check-rds.test.sh   (no AWS account needed)
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
checker="$here/check-rds.sh"

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# ---- the fake aws CLI -------------------------------------------------------
mkdir -p "$tmp/bin"
cat > "$tmp/bin/aws" <<'FAKE'
#!/usr/bin/env bash
echo "$*" >> "$FAKE_LOG"
if [[ "${FAKE_CRLF:-0}" == 1 ]]; then
  FAKE_CRLF=0 "$0" "$@" | sed 's/$/\r/'
  exit "${PIPESTATUS[0]}"
fi
if [[ "${FAKE_AUTH_FAILS:-0}" == 1 ]]; then
  echo "Unable to locate credentials." >&2
  exit 255
fi
case "$1 $2" in
  "sts get-caller-identity") echo "arn:aws:iam::111122223333:user/daniel-admin" ;;
  "rds describe-db-instances")
    if [[ "${FAKE_NO_DB:-0}" == 1 ]]; then
      echo "An error occurred (DBInstanceNotFound)" >&2; exit 254
    fi
    # Same order as the checker's --query list.
    printf '%s\t' "${FAKE_STATUS:-available}" postgres "${FAKE_VERSION:-16.9}" \
      "${FAKE_CLASS:-db.t4g.micro}" "${FAKE_STORAGE:-20}" "${FAKE_MAX_STORAGE:-None}" \
      "${FAKE_MULTI_AZ:-False}" "${FAKE_PUBLIC:-False}" "${FAKE_ENCRYPTED:-True}" \
      "${FAKE_BACKUP_DAYS:-1}" "${FAKE_DELETION_PROTECTION:-True}"
    printf '%s\t' "${FAKE_ENDPOINT:-goodspot-db.abc123.us-east-1.rds.amazonaws.com}"
    echo "sg-onthedb,sg-second" ;;
  "ec2 describe-security-groups")
    # Count of address-range rules, then count of security-group rules.
    printf '%s\t%s\n' "${FAKE_CIDR_RULES:-0}" "${FAKE_SG_RULES:-1}" ;;
  "ssm describe-parameters")
    case "$*" in
      *Values=/goodspot/db/master-password*) echo "${FAKE_MASTER_PARAM:-SecureString}" ;;
      *Values=/goodspot/db/password*)        echo "${FAKE_APP_PARAM:-SecureString}" ;;
      *) echo "None" ;;
    esac ;;
  *) echo "fake aws: unexpected command: $*" >&2; exit 254 ;;
esac
FAKE
chmod +x "$tmp/bin/aws"

# ---- tiny test harness ------------------------------------------------------
tests=0
failed=0
out=""
code=0
run_checker() {
  : > "$tmp/log"
  set +e
  out="$(env PATH="$tmp/bin:$PATH" FAKE_LOG="$tmp/log" "$@" bash "$checker" 2>&1)"
  code=$?
  set -e
}
check() { # check DESCRIPTION CONDITION...
  local desc="$1"; shift
  tests=$((tests + 1))
  if "$@"; then
    printf '  ok    %s\n' "$desc"
  else
    printf '  FAIL  %s\n        exit code: %s\n        output:\n%s\n' "$desc" "$code" "$(sed 's/^/          /' <<<"$out")"
    failed=$((failed + 1))
  fi
}
has()        { grep -qF -- "$1" <<<"$out"; }
lacks()      { ! grep -qF -- "$1" <<<"$out"; }
exit_is()    { [[ "$code" == "$1" ]]; }
logged()     { grep -qF -- "$1" "$tmp/log"; }
not_logged() { ! grep -qF -- "$1" "$tmp/log"; }

# fails_with MESSAGE VAR=value... : this one setting alone fails the check.
fails_with() {
  local message="$1"; shift
  run_checker "$@"
  check "$*: fails"             exit_is 1
  check "  with: $message"      has "FAIL  $message"
  check "  and nothing else"    has "1 check(s) failed"
}

# ---- tests ------------------------------------------------------------------
echo "check-rds.sh"

run_checker
check "an instance set up per docs/AWS.md passes with exit 0" exit_is 0
check "  and reports every check as ok"                       lacks "FAIL"
check "  and prints the JDBC URL the API will need"           has \
  "jdbc:postgresql://goodspot-db.abc123.us-east-1.rds.amazonaws.com:5432/goodspot"
check "  with the server certificate verified"                has "sslmode=verify-full"
check "  and inspects the security groups the instance wears"   logged "Name=group-id,Values=sg-onthedb,sg-second"
check "  and never asks AWS to decrypt a password"            not_logged "with-decryption"
check "  and never reads a parameter's value"                 not_logged "get-parameter"

# Cost
fails_with "instance class is free-tier eligible"      FAKE_CLASS=db.t4g.small
fails_with "storage is 20 GB or less"                  FAKE_STORAGE=100
fails_with "storage can't grow on its own"             FAKE_MAX_STORAGE=1000
fails_with "single-AZ"                                 FAKE_MULTI_AZ=True

# Security
fails_with "no public address"                         FAKE_PUBLIC=True
fails_with "storage is encrypted"                      FAKE_ENCRYPTED=False
fails_with "no rule opens the database to an IP range" FAKE_CIDR_RULES=1
fails_with "a security group is allowed in"            FAKE_SG_RULES=0
fails_with "/goodspot/db/password is a SecureString"   FAKE_APP_PARAM=String
fails_with "/goodspot/db/master-password is a SecureString" FAKE_MASTER_PARAM=None

# Safety
fails_with "automated backups are on"                  FAKE_BACKUP_DAYS=0
fails_with "deletion protection is on"                 FAKE_DELETION_PROTECTION=False
fails_with "PostgreSQL 16, same as local and CI"       FAKE_VERSION=17.2
fails_with "instance is available"                     FAKE_STATUS=stopped

run_checker FAKE_STATUS=creating FAKE_ENDPOINT=None
check "still being created, no endpoint yet: fails"           exit_is 1
check "  and doesn't print a URL with no host"                lacks "jdbc:postgresql"

run_checker FAKE_NO_DB=1
check "no such instance: fails"                               exit_is 1
check "  and says which one it looked for"                    has "goodspot-db"

run_checker FAKE_CRLF=1
check "Windows line endings from the AWS CLI: still passes"   exit_is 0

run_checker FAKE_AUTH_FAILS=1
check "no credentials: exits 2 (could not check), not 1"      exit_is 2
check "  and says how to sign in"                             has "aws login"

echo
if (( failed > 0 )); then
  echo "$failed of $tests checks failed."
  exit 1
fi
echo "All $tests checks passed."
