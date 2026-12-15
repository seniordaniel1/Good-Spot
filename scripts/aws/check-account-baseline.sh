#!/usr/bin/env bash
# Read-only check of the AWS account baseline (session 11).
#
# CLAUDE.md: "An IAM user with MFA, and a billing alarm, exist before any
# other resource." This script answers "is that actually true?" in one
# command, instead of clicking through four consoles. Run it after following
# the session-11 steps in docs/AWS.md, and again before session 12 creates
# the first billable resource.
#
# It only reads. Every call is a describe/list/get; nothing is created,
# changed or deleted, and it costs nothing.
#
# Usage (signed in as your IAM user, e.g. after `aws login`):
#   scripts/aws/check-account-baseline.sh
#   AWS_PROFILE=goodspot scripts/aws/check-account-baseline.sh
#
# Exit codes: 0 all checks pass, 1 at least one check failed,
#             2 couldn't check (no AWS CLI, or not signed in).
#
# Tests: scripts/aws/check-account-baseline.test.sh (uses a fake aws CLI).
set -uo pipefail

failures=0
pass() { printf '  ok    %s\n' "$1"; }
fail() { printf '  FAIL  %s\n' "$1"; [[ -n "${2:-}" ]] && printf '        -> %s\n' "$2"; failures=$((failures + 1)); }

# Text output + --query (JMESPath, a JSON query language built into the CLI)
# means each call prints exactly one value, so no jq is needed.
# tr: on Windows the CLI can end lines with \r\n, and Git Bash keeps the \r.
q() { aws "$@" --output text 2>/dev/null | tr -d '\r'; }

if ! command -v aws >/dev/null 2>&1; then
  echo "The AWS CLI is not installed. See docs/AWS.md, 'Install the AWS CLI'." >&2
  exit 2
fi

arn="$(q sts get-caller-identity --query Arn)" || arn=""
if [[ -z "$arn" ]]; then
  echo "Not signed in to AWS. Run: aws login   (docs/AWS.md, 'CLI access')" >&2
  exit 2
fi
account="$(q sts get-caller-identity --query Account)"

echo "Checking AWS account baseline as: $arn"

# 1. Not root. An IAM user ARN looks like arn:aws:iam::<acct>:user/<name>.
#    Root is arn:aws:iam::<acct>:root; a role session is arn:aws:sts::...
user=""
if [[ "$arn" =~ ^arn:aws:iam::[0-9]+:user/(.+)$ ]]; then
  user="${BASH_REMATCH[1]##*/}"   # drop any IAM path prefix
  pass "signed in as an IAM user, not root ($user)"
else
  fail "signed in as an IAM user, not root" \
       "the CLI is using $arn; sign in as your IAM user for daily work"
fi

# 2-3. Root user hardening. GetAccountSummary reports these account-wide.
if [[ "$(q iam get-account-summary --query SummaryMap.AccountMFAEnabled)" == 1 ]]; then
  pass "root user has MFA"
else
  fail "root user has MFA" "sign in as root once and add an MFA device (docs/AWS.md step 1)"
fi
if [[ "$(q iam get-account-summary --query SummaryMap.AccountAccessKeysPresent)" == 0 ]]; then
  pass "root user has no access keys"
else
  fail "root user has no access keys" "delete them: root > Security credentials > Access keys"
fi

# 4. The IAM user we are signed in as has MFA.
if [[ -n "$user" ]]; then
  if (( $(q iam list-mfa-devices --user-name "$user" --query 'length(MFADevices)' || echo 0) >= 1 )); then
    pass "IAM user $user has an MFA device"
  else
    fail "IAM user $user has an MFA device" "IAM > Users > $user > Security credentials > Assign MFA device"
  fi
fi

# 5. A budget exists. `|| \`[]\`` turns "no Budgets key" into an empty list.
if (( $(q budgets describe-budgets --account-id "$account" --query 'length(Budgets || `[]`)' || echo 0) >= 1 )); then
  pass "at least one AWS Budget exists"
else
  fail "at least one AWS Budget exists" "docs/AWS.md step 4"
fi

# 6. A billing alarm with somewhere to send it. Billing metrics only exist in
#    us-east-1 whatever region you work in, so the region is pinned.
topics="$(q cloudwatch describe-alarms --region us-east-1 \
  --query "MetricAlarms[?Namespace=='AWS/Billing'].AlarmActions[]")" || topics=""
topic="$(awk '{print $1}' <<<"$topics")"
if [[ "$topic" == arn:aws:sns:* ]]; then
  pass "a billing alarm in us-east-1 notifies an SNS topic"

  # 7. Someone actually receives it. An email subscription stays
  #    "PendingConfirmation" until the link in AWS's email is clicked, and
  #    until then the alarm fires into the void.
  confirmed="$(q sns list-subscriptions-by-topic --topic-arn "$topic" --region us-east-1 \
    --query "length(Subscriptions[?SubscriptionArn!='PendingConfirmation'])" || echo 0)"
  if (( ${confirmed:-0} >= 1 )); then
    pass "the alarm's topic has a confirmed subscription"
  else
    fail "the alarm's topic has a confirmed subscription" \
         "open the 'AWS Notification - Subscription Confirmation' email and click confirm"
  fi
else
  fail "a billing alarm in us-east-1 notifies an SNS topic" "docs/AWS.md step 5"
fi

echo
if (( failures > 0 )); then
  echo "$failures check(s) failed. Don't create billable resources until this passes."
  exit 1
fi
echo "Baseline OK. Safe to start session 12."
