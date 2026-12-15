#!/usr/bin/env bash
# Read-only check of the RDS instance (session 12).
#
# The RDS console has dozens of settings, and the expensive or unsafe ones
# (Multi-AZ, public access, storage autoscaling) are one click away. This
# compares what exists with what docs/AWS.md says should exist.
#
# It only reads. Every call is a describe/get; nothing is changed, it costs
# nothing, and it never reads a password (only each parameter's type).
#
# Usage:
#   scripts/aws/check-rds.sh
#   AWS_PROFILE=goodspot scripts/aws/check-rds.sh
#
# Exit codes: 0 all checks pass, 1 at least one check failed,
#             2 couldn't check (no AWS CLI, or not signed in).
#
# Tests: scripts/aws/check-rds.test.sh (uses a fake aws CLI).
set -uo pipefail

region=us-east-1
instance=goodspot-db

# Git Bash on Windows rewrites arguments that look like Unix paths, turning
# /goodspot/db/password into C:/Program Files/Git/goodspot/... This stops it.
export MSYS_NO_PATHCONV=1

failures=0
# check DESCRIPTION HINT CONDITION... : runs CONDITION, prints ok or FAIL.
check() {
  local desc="$1" hint="$2"; shift 2
  if "$@"; then
    printf '  ok    %s\n' "$desc"
  else
    printf '  FAIL  %s\n        -> %s\n' "$desc" "$hint"
    failures=$((failures + 1))
  fi
}
is()       { [[ "$1" == "$2" ]]; }
matches()  { [[ "$1" =~ $2 ]]; }
at_most()  { [[ "$1" =~ ^[0-9]+$ ]] && (( $1 <= $2 )); }
at_least() { [[ "$1" =~ ^[0-9]+$ ]] && (( $1 >= $2 )); }

# tr: on Windows the CLI can end lines with \r\n, and Git Bash keeps the \r.
q() { aws "$@" --region "$region" --output text 2>/dev/null | tr -d '\r'; }

if ! command -v aws >/dev/null 2>&1; then
  echo "The AWS CLI is not installed. See docs/AWS.md, session 11 step 6." >&2
  exit 2
fi
if ! q sts get-caller-identity --query Arn >/dev/null; then
  echo "Not signed in to AWS. Run: aws login   (docs/AWS.md, session 11 step 6)" >&2
  exit 2
fi

echo "Checking RDS instance $instance in $region"

# One call, one tab-separated row. A field AWS doesn't return prints as None.
row="$(q rds describe-db-instances --db-instance-identifier "$instance" --query \
  'DBInstances[0].[DBInstanceStatus,Engine,EngineVersion,DBInstanceClass,AllocatedStorage,MaxAllocatedStorage,MultiAZ,PubliclyAccessible,StorageEncrypted,BackupRetentionPeriod,DeletionProtection,Endpoint.Address,join(`,`,VpcSecurityGroups[].VpcSecurityGroupId)]')" || row=""
if [[ -z "$row" ]]; then
  echo "  FAIL  no RDS instance named $instance in $region (docs/AWS.md, session 12)"
  exit 1
fi
IFS=$'\t' read -r status engine version class storage max_storage multi_az \
  public encrypted backup_days deletion_protection endpoint groups <<<"$row"

check "instance is available" "status is '$status'; wait, or start it: aws rds start-db-instance" \
  is "$status" available
check "PostgreSQL 16, same as local and CI" "found $engine $version" \
  matches "$engine $version" '^postgres 16(\.|$)'

# --- Cost ---
check "instance class is free-tier eligible" "found $class; use db.t4g.micro" \
  matches "$class" '^db\.(t4g|t3)\.micro$'
check "storage is 20 GB or less" "found $storage GB; storage can't be shrunk, recreate it" \
  at_most "$storage" 20
check "storage can't grow on its own" "autoscaling allows up to $max_storage GB; turn it off" \
  is "$max_storage" None
check "single-AZ" "Multi-AZ doubles the instance cost" \
  is "$multi_az" False

# --- Security ---
check "no public address" "set Public access to No" \
  is "$public" False
check "storage is encrypted" "can't be turned on later; recreate the instance" \
  is "$encrypted" True

# Counted in one call: rules that name an address range, then rules that name
# another security group. The second kind is the only kind we want. Looked up
# by the ids on the instance, so wearing the wrong group is caught too.
rules="$(q ec2 describe-security-groups --filters "Name=group-id,Values=$groups" --query \
  '[length(SecurityGroups[].IpPermissions[].[IpRanges,Ipv6Ranges,PrefixListIds][][]),length(SecurityGroups[].IpPermissions[].UserIdGroupPairs[])]')" || rules=""
IFS=$'\t' read -r range_rules group_rules <<<"$rules"
check "no rule opens the database to an IP range" "its security groups ($groups) have ${range_rules:-?} such rule(s); remove them" \
  is "$range_rules" 0
check "a security group is allowed in" "goodspot-db needs an inbound 5432 rule whose source is goodspot-api" \
  at_least "$group_rules" 1

# describe-parameters returns names and types, never values.
for name in /goodspot/db/master-password /goodspot/db/password; do
  type="$(q ssm describe-parameters --parameter-filters "Key=Name,Values=$name" --query 'Parameters[0].Type')" || type=""
  check "$name is a SecureString" "found '${type:-nothing}' in Parameter Store" \
    is "$type" SecureString
done

# --- Safety ---
check "automated backups are on" "set backup retention to 1 day" \
  at_least "$backup_days" 1
check "deletion protection is on" "turn it on; teardown turns it off on purpose" \
  is "$deletion_protection" True

echo
if [[ "$endpoint" == *.* ]]; then
  echo "JDBC URL for the API (session 13):"
  echo "  jdbc:postgresql://$endpoint:5432/goodspot?sslmode=verify-full&sslrootcert=<path to the RDS CA bundle>"
  echo
fi
if (( failures > 0 )); then
  echo "$failures check(s) failed. Compare with docs/AWS.md, session 12."
  exit 1
fi
echo "RDS matches docs/AWS.md."
