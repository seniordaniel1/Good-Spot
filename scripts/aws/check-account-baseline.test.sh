#!/usr/bin/env bash
# Tests for check-account-baseline.sh (session 11).
#
# The real script talks to AWS. These tests never do: they put a fake `aws`
# program first on PATH. The fake answers each command from environment
# variables (FAKE_*), so each test can describe one account state -- "root
# has no MFA", "the alarm's email was never confirmed" -- and assert on what
# the checker prints and its exit code.
#
# What this does NOT test: that the --query expressions are right against
# real AWS output. The fake returns what the query *should* produce. Running
# the checker once against the real account (docs/AWS.md) covers that.
#
# Usage: scripts/aws/check-account-baseline.test.sh   (no AWS account needed)
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
checker="$here/check-account-baseline.sh"

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# ---- the fake aws CLI -------------------------------------------------------
mkdir -p "$tmp/bin"
cat > "$tmp/bin/aws" <<'FAKE'
#!/usr/bin/env bash
# Fake AWS CLI. Logs every call, answers from FAKE_* variables.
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
  "--version "*|"--version") echo "aws-cli/2.32.0 fake" ;;
  "sts get-caller-identity")
    if [[ "$*" == *"Account"* ]]; then echo "${FAKE_ACCOUNT:-111122223333}"
    else echo "${FAKE_ARN:-arn:aws:iam::111122223333:user/daniel-admin}"; fi ;;
  "iam get-account-summary")
    if [[ "$*" == *"AccountMFAEnabled"* ]]; then echo "${FAKE_ROOT_MFA:-1}"
    else echo "${FAKE_ROOT_KEYS:-0}"; fi ;;
  "iam list-mfa-devices") echo "${FAKE_USER_MFA:-1}" ;;
  "budgets describe-budgets") echo "${FAKE_BUDGETS:-1}" ;;
  "cloudwatch describe-alarms")
    if [[ "$*" == *"--region us-east-1"* ]]; then
      echo "${FAKE_ALARM_TOPICS:-arn:aws:sns:us-east-1:111122223333:billing-alerts}"
    else
      echo "None"   # billing metrics only exist in us-east-1
    fi ;;
  "sns list-subscriptions-by-topic") echo "${FAKE_CONFIRMED_SUBS:-1}" ;;
  *) echo "fake aws: unexpected command: $*" >&2; exit 254 ;;
esac
FAKE
chmod +x "$tmp/bin/aws"

# ---- tiny test harness ------------------------------------------------------
tests=0
failed=0
out=""
code=0

# run_checker VAR=value ... -> runs the checker with those FAKE_* settings,
# capturing stdout+stderr in $out and the exit code in $code.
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
    printf '  FAIL  %s\n' "$desc"
    printf '        exit code: %s\n        output:\n%s\n' "$code" "$(sed 's/^/          /' <<<"$out")"
    failed=$((failed + 1))
  fi
}
has()     { grep -qF -- "$1" <<<"$out"; }
lacks()   { ! grep -qF -- "$1" <<<"$out"; }
exit_is() { [[ "$code" == "$1" ]]; }
logged()  { grep -qF -- "$1" "$tmp/log"; }
not_logged() { ! grep -qF -- "$1" "$tmp/log"; }

# ---- tests ------------------------------------------------------------------
echo "check-account-baseline.sh"

run_checker
check "a fully set-up account passes with exit 0"            exit_is 0
check "  and reports every check as ok"                      lacks "FAIL"
check "  and names the IAM user it checked"                  has "daniel-admin"
check "  and checks MFA for that user, not some other"       logged "iam list-mfa-devices --user-name daniel-admin"
check "  and looks for billing alarms in us-east-1"          logged "cloudwatch describe-alarms --region us-east-1"
check "  and checks the alarm's SNS topic subscriptions"     logged "sns list-subscriptions-by-topic --topic-arn arn:aws:sns:us-east-1:111122223333:billing-alerts"
check "  and asks for budgets on the caller's account"       logged "budgets describe-budgets --account-id 111122223333"

run_checker FAKE_ARN="arn:aws:iam::111122223333:root"
check "signed in as root: fails"                             exit_is 1
check "  and says to stop using root"                        has "FAIL  signed in as an IAM user, not root"

run_checker FAKE_ROOT_MFA=0
check "root has no MFA: fails"                               exit_is 1
check "  with a root-MFA message"                            has "FAIL  root user has MFA"

run_checker FAKE_ROOT_KEYS=1
check "root has access keys: fails"                          exit_is 1
check "  with a root-keys message"                           has "FAIL  root user has no access keys"

run_checker FAKE_USER_MFA=0
check "IAM user without MFA: fails"                          exit_is 1
check "  with that user's name in the message"               has "FAIL  IAM user daniel-admin has an MFA device"

run_checker FAKE_BUDGETS=0
check "no budget: fails"                                     exit_is 1
check "  with a budget message"                              has "FAIL  at least one AWS Budget exists"

run_checker FAKE_ALARM_TOPICS=None
check "no billing alarm with an action: fails"               exit_is 1
check "  with a billing-alarm message"                       has "FAIL  a billing alarm in us-east-1 notifies an SNS topic"
check "  and skips the subscription check (nothing to check)" not_logged "sns list-subscriptions-by-topic"

run_checker FAKE_CONFIRMED_SUBS=0
check "alarm email never confirmed: fails"                   exit_is 1
check "  and says to click the confirmation link"            has "confirm"

run_checker FAKE_ARN="arn:aws:sts::111122223333:assumed-role/Admin/session"
check "signed in through a role, not an IAM user: fails"     exit_is 1
check "  explains it expected an IAM user"                   has "FAIL  signed in as an IAM user, not root"

# The AWS CLI on Windows can end lines with \r\n. In Git Bash the \r would stay
# in the value, and "1\r" is not equal to "1".
run_checker FAKE_CRLF=1
check "Windows line endings from the AWS CLI: still passes"  exit_is 0
check "  and reports every check as ok"                      lacks "FAIL"

run_checker FAKE_AUTH_FAILS=1
check "no credentials: exits 2 (could not check), not 1"     exit_is 2
check "  and says how to sign in"                            has "aws login"

echo
if (( failed > 0 )); then
  echo "$failed of $tests checks failed."
  exit 1
fi
echo "All $tests checks passed."
