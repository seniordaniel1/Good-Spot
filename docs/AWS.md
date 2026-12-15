# AWS resources

Every AWS resource GoodSpot uses gets an entry here: what it is, its settings,
why it exists, what it costs per month, and how to delete it. In v1 the
resources are created by hand in the console; in v2 this file is the input
for Terraform.

**Cost figures are estimates.** Each one names its source and the date it was
read. Prices change; re-check the linked page before creating anything. The
truth is in Billing → Bills after the fact.

## Inventory

| # | Resource | Session | Status | Est. monthly cost |
|---|---|---|---|---|
| 1 | Root user MFA | 11 | Not yet done (Daniel) | $0 |
| 2 | IAM group `admins` + IAM user `daniel-admin` with MFA | 11 | Not yet done (Daniel) | $0 |
| 3 | AWS Budget `goodspot-monthly` | 11 | Not yet done (Daniel) | $0 |
| 4 | SNS topic `billing-alerts` + email subscription | 11 | Not yet done (Daniel) | ~$0 (see entry) |
| 5 | CloudWatch alarm `billing-over-1-usd` (us-east-1) | 11 | Not yet done (Daniel) | $0 within free tier |
| 6 | Security groups `goodspot-api`, `goodspot-db` | 12 | Not yet done (Daniel) | $0 |
| 7 | Parameter Store: `/goodspot/db/master-password`, `/goodspot/db/password` | 12 | Not yet done (Daniel) | $0 |
| 8 | RDS instance `goodspot-db` (PostgreSQL 16, db.t4g.micro, 20 GB) | 12 | Not yet done (Daniel) | **~$14 list price**, paid by credits or the legacy free tier (see entry) |
| 9 | CloudShell VPC environment `goodspot-vpc` (temporary) | 12 | Not yet done (Daniel) | $0 |

Update **Status** to "Created YYYY-MM-DD" as each one is made, and to
"Deleted YYYY-MM-DD" in the teardown (session 19).

## Region

**us-east-1 (N. Virginia)** for everything.

- Billing metrics only exist in us-east-1, so the billing alarm must live
  there whatever else we choose.
- CloudFront's TLS certificates (session 14) must be requested in us-east-1.
- It's usually among the cheapest regions and is close to New Jersey.
- One region means one place to look when tearing down. Resources left in a
  forgotten region are the classic surprise bill.

Set it as the console's region (top-right menu) and as the CLI default.

---

## Session 11: account baseline

CLAUDE.md: *"Never use the AWS root account for daily work. An IAM user with
MFA, and a billing alarm, exist before any other resource."* Nothing in this
session runs a server or stores data. All of it is free or close to free (see
each entry).

### Before you start: check the account's plan and credits

AWS accounts created on or after 15 July 2025 start on a **Free plan** (no
charges until you upgrade; ends after 6 months or when credits run out) or a
**Paid plan**, with $100 in credits plus up to $100 more for trying five
things, one of which is **creating a budget ($20)**. Older accounts are on the
legacy 12-month Free Tier instead.
([AWS News Blog, read 2026-12-14](https://aws.amazon.com/blogs/aws/aws-free-tier-update-new-customers-can-get-started-and-explore-aws-with-up-to-200-in-credits))

I can't see your account. **Check:** Billing and Cost Management → home page
(plan, credits remaining, and when the Free plan ends) and the "Explore AWS"
widget on the console home. Write what you find in the "Account" line below.
It decides whether the RDS and EC2 sessions cost you real money.

- **Account:** <!-- Daniel: plan (Free/Paid/legacy), credits left, end date -->

### Cost rule for this project: $0 out of pocket

Daniel's call (2026-12-14): he doesn't want to spend money on AWS. So:

- **If you're creating the account now, pick the Free plan.** AWS says Free
  plan accounts aren't charged until you choose to upgrade; it ends after 6
  months or when the credits run out, which is longer than v1. That's the
  only *hard* guarantee AWS offers; budgets and alarms only send emails.
  AWS also says some services aren't available on the Free plan, so each
  later session checks its services against it before you create anything.
- **On a Paid or legacy plan,** usage is charged once credits or free-tier
  limits run out. The budget below emails on the first real cent.
- **Every later session (12–16) must fit inside the free tier or the
  credits.** Before each billable resource, AWS.md gives its free-tier
  limit and what would push it over. Anything that can't be free is flagged
  as a decision for Daniel before anything is created.
- **Tear down when not using it.** Resources bill by the hour. Session 19's
  teardown is the end state; between sessions, stopping RDS/EC2 is fine.

### Step 1: Lock down the root user (as root, once)

The root user (the email address you signed up with) can do anything,
including closing the account, and can't be restricted by IAM policies.
After this step you use it only for the few tasks that need it.

1. Sign in as root at https://console.aws.amazon.com/.
2. Top-right account menu → **Security credentials**.
3. **Multi-factor authentication (MFA)** → **Assign MFA device** → name it
   `root-phone` → **Authenticator app** (or a passkey / security key) →
   follow the prompts.
4. Same page, **Access keys**: there should be none. If any exist, delete
   them. Root access keys are full account access that never expires.

Delete / undo: same page → select the MFA device → **Remove**. (Don't. AWS has been
rolling out mandatory root MFA anyway.)

### Step 2: Let IAM users see billing (as root, once)

By default only root can open Billing, even for an IAM user with
`AdministratorAccess`. Without this, your IAM user can't create the budget
in step 4.

1. Account menu → **Account**.
2. **IAM user and role access to Billing information** → **Edit** → tick
   **Activate IAM Access** → **Update**.

Undo: same setting, untick. Free.

### Step 3: Create the IAM group and user (as root, last time)

1. IAM console → **User groups** → **Create group** → name `admins` → attach
   the AWS managed policy **AdministratorAccess** → **Create**.
2. **Users** → **Create user** → name `daniel-admin` → tick **Provide user
   access to the AWS Management Console** → **I want to create an IAM user**
   → custom password → untick "must create a new password" (you're the only
   user) → **Next** → add to group `admins` → **Create user**.
3. Copy the **Console sign-in URL** (`https://<account-id>.signin.aws.amazon.com/console`).
   Optional: IAM dashboard → **Account alias** → `goodspot-daniel` gives a
   readable URL.
4. Sign out of root. Sign in at that URL as `daniel-admin`.
5. As `daniel-admin`: account menu → **Security credentials** → **Assign MFA
   device** → name it `daniel-phone`.
6. **Do not create access keys.** The CLI uses `aws login` (step 6), which
   gives short-lived credentials.

Why a group, with one user? Permissions attach to the group, not the person.
Adding or removing access later is "add to group", not "copy policies".

Delete (session 19): IAM → Users → `daniel-admin` → **Delete** (removes its
MFA device and console password); then User groups → `admins` → **Delete**.
Do this last, signed in as root.

### Step 4: Budget (as daniel-admin)

1. Billing and Cost Management → **Budgets** → **Create budget**.
2. **Customize (advanced)** → **Cost budget** → **Next**.
3. Name `goodspot-monthly`. Period **Monthly**, **Recurring**, **Fixed**,
   amount **$1.00**. Scope: **All AWS services**.
4. Under the scope's advanced options, look at which charge types are
   included and make sure **Credits** *is* included (check, don't trust the
   default). Then the budget measures what you'd actually pay after credits,
   which is the number that matters for "don't spend my money".
5. Alerts (each emails your address; no SNS needed):
   - Actual cost > **1%** ($0.01): the first cent you'd actually owe
   - Actual cost > **100%** ($1)
   - **Forecasted** cost > **100%**: warns early in the month if the trend
     will cross $1
6. No **actions** (automatic responses like attaching a deny policy). A budget
   with actions is "action-enabled". The first two of those are free too, but
   we don't need one yet.

**Goal: $0 out of pocket** (Daniel, 2026-12-14). So the budget is a
tripwire, not an allowance: any real charge emails you. Because credits are
netted out, it stays quiet while credits cover usage, so also glance at
**credits remaining** on the Billing home page once a week. (AWS also has a
"Zero spend budget" template under *Use a template (simplified)*; AWS's docs
describe it only as notifying "after your spending exceeds AWS Free Tier
limits", so the custom one above is used because its threshold is exact.)

### Step 5: Billing alarm (as daniel-admin)

The budget is the main guardrail. This is the backstop: a different AWS
service, so one misconfigured setting doesn't silence both.

1. Billing and Cost Management → **Billing preferences** → **Alert
   preferences** → **Edit** → tick **Receive CloudWatch Billing Alerts** →
   **Save**. Wait about 15 minutes for the metric to appear. (This can't be
   turned off later. It only publishes a metric; the alarm is what you delete.)
2. Switch the console region to **US East (N. Virginia)**.
3. CloudWatch → **Alarms** → **All alarms** → **Create alarm** → **Select
   metric** → **Billing** → **Total Estimated Charge** → tick
   **EstimatedCharges** (Currency USD) → **Select metric**.
4. Statistic **Maximum**, period **6 hours**. Threshold **Static**,
   **Greater than** `1`.
5. **Additional configuration**: datapoints **1 out of 1**; missing data
   **Treat missing data as missing**.
6. **Next** → Notification: **In alarm** → **Create new topic** → name
   `billing-alerts` → your email → **Create topic**.
7. **Next** → name `billing-over-1-usd` → **Next** → **Create alarm**.
8. **Open your email and click "Confirm subscription"** in the "AWS
   Notification - Subscription Confirmation" message. Until you do, the alarm
   fires and nobody hears it. The checker script tests exactly this.

`EstimatedCharges` is month-to-date charges, not a forecast, so it fires
once actual spend passes $1. AWS's page doesn't say whether credits are
subtracted from it, so treat the budget as the primary alert.

### Step 6: CLI access and the baseline check

1. Install AWS CLI v2, **version 2.32.0 or newer** (needed for `aws login`):
   https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html
   Check with `aws --version`.
2. `aws login --profile goodspot` opens the browser. Sign in as `daniel-admin`
   (with MFA). Choose region `us-east-1` if asked. The CLI gets temporary
   credentials, refreshed every 15 minutes, for up to 12 hours. Then run
   `aws login` again. No access keys are stored on disk.
3. `aws sts get-caller-identity --profile goodspot` should print an ARN
   ending in `:user/daniel-admin`, not `:root`.
4. Run the checker (read-only, free):

   ```
   AWS_PROFILE=goodspot scripts/aws/check-account-baseline.sh
   ```

   It checks: not root; root has MFA and no access keys; your IAM user has
   MFA; a budget exists; a billing alarm in us-east-1 points at an SNS topic
   with a **confirmed** subscription. Exit 0 means the session is done.

`aws login` needs the `SignInLocalDevelopmentAccess` permission.
`AdministratorAccess` already covers it; if you ever narrow the user's
permissions, attach that managed policy.
([AWS CLI docs, read 2026-12-14](https://docs.aws.amazon.com/cli/latest/userguide/cli-configure-sign-in.html))

---

## Session 12: Postgres on RDS

**RDS** (Relational Database Service) runs Postgres for you: AWS handles the
server, patching, backups and disk. The API can't tell the difference from
the Compose database; only its three `SPRING_DATASOURCE_*` values change.

### Before you start

1. **Session 11 must be finished.** `scripts/aws/check-account-baseline.sh`
   exits 0. This is the first resource that costs real money.
2. **Create it on the day you do session 13, not before.** Nothing can use
   the database until the API runs on EC2, and it bills by the hour. Doing
   both sessions in one sitting wastes no credits.
3. **Know what pays for it.** List price is about **$14/month** (entry 8).

   | Your plan | What pays |
   |---|---|
   | Free plan | Your credits. $100 covers about 7 months of RDS alone, less once EC2 runs too. You aren't charged. |
   | Paid plan with credits | Your credits, then **your card**. |
   | Legacy free tier (account from before 15 July 2025, under 12 months old) | 750 instance-hours, 20 GB of gp2 storage and 20 GB of backups a month are free. One instance running all month is at most 744 hours. |
   | None of these | **Your card. Stop here**; it breaks the $0 rule. |

### Where to run the commands

Use **AWS CloudShell**: the `>_` icon at the top of the console, with the
region set to N. Virginia. It's a free Linux terminal in the browser, already
signed in as you. Get the repo there once:

```
git clone --branch agent/v1 https://github.com/seniordaniel1/good-spot.git
cd good-spot
```

(Git Bash on your PC works too, but run `export MSYS_NO_PATHCONV=1` first.
Otherwise it rewrites `/goodspot/db/password` into a Windows path.)

Run steps 1–4 in one CloudShell tab, because later steps use variables set by
earlier ones.

### Step 1: Security groups

A **security group** is a firewall around a resource: nothing gets in unless
a rule allows it. `goodspot-api` goes on the API's server in session 13.
`goodspot-db` goes on the database, and its only rule says "port 5432, from
anything wearing `goodspot-api`". No IP address appears anywhere.

```bash
export AWS_DEFAULT_REGION=us-east-1
VPC_ID=$(aws ec2 describe-vpcs --filters Name=is-default,Values=true \
  --query 'Vpcs[0].VpcId' --output text)

API_SG=$(aws ec2 create-security-group --group-name goodspot-api \
  --description "GoodSpot API server" --vpc-id "$VPC_ID" \
  --query GroupId --output text)
DB_SG=$(aws ec2 create-security-group --group-name goodspot-db \
  --description "GoodSpot Postgres, reachable only from goodspot-api" --vpc-id "$VPC_ID" \
  --query GroupId --output text)

aws ec2 authorize-security-group-ingress --group-id "$DB_SG" \
  --protocol tcp --port 5432 --source-group "$API_SG"
echo "vpc=$VPC_ID api=$API_SG db=$DB_SG"
```

If `VPC_ID` prints `None`, the region has no default VPC. Run
`aws ec2 create-default-vpc` (free) and start the step again.

### Step 2: Passwords into Parameter Store

Two random passwords, generated and stored without appearing on screen. Hex
only, so they never need escaping in a URL or a shell.

```bash
for name in master-password password; do
  aws ssm put-parameter --name "/goodspot/db/$name" --type SecureString \
    --value "$(openssl rand -hex 24)"
done
```

### Step 3: Create the database (billing starts here)

About **$0.02 an hour** at list price. Delete steps are in entry 8.

```bash
PG_VERSION=$(aws rds describe-db-engine-versions --engine postgres \
  --engine-version 16 --default-only \
  --query 'DBEngineVersions[0].EngineVersion' --output text)
echo "Postgres $PG_VERSION"

aws rds create-db-instance --db-instance-identifier goodspot-db \
  --engine postgres --engine-version "$PG_VERSION" \
  --engine-lifecycle-support open-source-rds-extended-support-disabled \
  --db-instance-class db.t4g.micro --no-multi-az \
  --allocated-storage 20 --storage-type gp2 --storage-encrypted \
  --no-publicly-accessible --vpc-security-group-ids "$DB_SG" \
  --backup-retention-period 1 --deletion-protection \
  --monitoring-interval 0 --no-enable-performance-insights \
  --tags Key=project,Value=goodspot \
  --master-username goodspot_admin \
  --master-user-password "$(aws ssm get-parameter --with-decryption \
      --name /goodspot/db/master-password --query Parameter.Value --output text)" \
  --query 'DBInstance.DBInstanceStatus' --output text

aws rds wait db-instance-available --db-instance-identifier goodspot-db
```

The `wait` line sits silently for several minutes, then returns.

### Step 4: Check it, and collect what step 5 needs

```bash
scripts/aws/check-rds.sh
aws rds describe-db-instances --db-instance-identifier goodspot-db \
  --query 'DBInstances[0].Endpoint.Address' --output text
```

All checks should say `ok`. Then print the two passwords (they will be on
your screen; you'll paste each once in step 5):

```bash
for name in master-password password; do
  aws ssm get-parameter --with-decryption --name "/goodspot/db/$name" \
    --query Parameter.Value --output text
done
```

### Step 5: Create the app's role and database

The database has no public address, so your PC can't reach it. A **CloudShell
VPC environment** is a CloudShell placed inside your VPC. Giving it the
`goodspot-api` security group means it connects exactly as the API server
will, so this also proves the firewall rule works.

1. CloudShell → **+** → **Create VPC environment**. Name `goodspot-vpc`, the
   default VPC, any subnet, security group **goodspot-api** → **Create**.
2. This tab has no internet access and no file upload, so paste. Use the
   endpoint from step 4, and the **first** password (master) when asked:

   ```
   psql "host=<endpoint> user=goodspot_admin dbname=postgres sslmode=require"
   ```

3. Paste the contents of
   [`scripts/aws/rds-bootstrap.sql`](../scripts/aws/rds-bootstrap.sql).
   Expect `CREATE ROLE`, `GRANT ROLE`, `CREATE DATABASE`, `REVOKE`.
4. Type `\password goodspot` and paste the **second** password, twice. psql
   hashes it before sending, so the plain text never reaches the server's log.
5. `\q`, then prove the app's login works (second password again):

   ```
   psql "host=<endpoint> user=goodspot dbname=goodspot sslmode=require" \
     -c "SELECT current_user, version()"
   ```

6. Delete the environment: its tab → **Actions** → **Delete**.

`sslmode=require` encrypts but doesn't check the server's identity. That's
acceptable for one manual session inside your own VPC. The API will use
`verify-full` (session 13), which does check.

**Done when** `check-rds.sh` exits 0 and the last `psql` prints `goodspot`.
There are no tables yet: Flyway creates them when the API first starts.

### Pausing it

```
aws rds stop-db-instance  --db-instance-identifier goodspot-db
aws rds start-db-instance --db-instance-identifier goodspot-db
```

Stopped means no instance-hours, but storage and backups still bill (about
$2.30/month at list price). **AWS starts it again by itself after 7 days.**
For a longer break, delete it: all its data can be rebuilt (Flyway reseeds
the courts, weather is a cache).
([Stopping an instance, read 2026-12-15](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_StopInstance.html))

---

## Resource entries

### 1. Root user MFA

- **What:** a second factor on the account's root user.
- **Settings:** authenticator app (or passkey), device name `root-phone`. No
  root access keys.
- **Why:** root can't be limited by IAM. A leaked root password alone
  shouldn't be enough to take over or close the account.
- **Cost:** $0. IAM and MFA have no charge.
- **Delete:** root → Security credentials → MFA device → Remove. In practice
  it lives as long as the account.

### 2. IAM group `admins`, IAM user `daniel-admin`

- **What:** the identity used for all daily console and CLI work.
- **Settings:** group `admins` with AWS managed policy `AdministratorAccess`;
  user `daniel-admin` in that group; console password; MFA device
  `daniel-phone`; **no access keys**; CLI via `aws login`.
- **Why:** CLAUDE.md non-negotiable. Root stays locked away. Everything this
  user does shows up in CloudTrail (the account's audit log of API calls)
  under its own name.
- **Tradeoff to speak to:** the daily user has full admin. That's normal for
  a one-person account, and MFA plus short-lived CLI credentials limit the
  risk. *Machines* get narrow permissions: the EC2 instance role (session 13)
  and the GitHub Actions deploy role (session 16) will each allow only what
  they need.
- **Cost:** $0.
- **Delete:** IAM → Users → `daniel-admin` → Delete; User groups → `admins`
  → Delete (as root, at the very end of teardown).

### 3. AWS Budget `goodspot-monthly`

- **What:** a monthly cost budget used as a tripwire: it emails on the
  first cent of real (after-credit) spend.
- **Settings:** $1/month, recurring, fixed, all services, credits
  included (so it tracks out-of-pocket cost), email alerts at 1% actual
  ($0.01), 100% actual and 100% forecast, no actions.
- **Why:** the main cost guardrail. Forecast alerts warn before the money is
  spent; CloudWatch alarms only see what has already been charged.
- **Cost:** $0. "Budget monitoring and notifications for cost and usage
  budgets" are free; the first two action-enabled budgets a month are free,
  $0.10/day each after that; emailed budget *reports* are $0.01 each (we
  don't create any).
  ([AWS Budgets pricing, read 2026-12-14](https://aws.amazon.com/aws-cost-management/aws-budgets/pricing))
- **Delete:** Billing and Cost Management → Budgets → select
  `goodspot-monthly` → **Actions** → **Delete**.

CLI equivalent (for Terraform later; replace the account ID and email):

```
aws budgets create-budget --account-id 111122223333 \
  --budget '{"BudgetName":"goodspot-monthly","BudgetLimit":{"Amount":"1","Unit":"USD"},
             "TimeUnit":"MONTHLY","BudgetType":"COST"}' \
  --notifications-with-subscribers '[
    {"Notification":{"NotificationType":"ACTUAL","ComparisonOperator":"GREATER_THAN","Threshold":1,"ThresholdType":"PERCENTAGE"},
     "Subscribers":[{"SubscriptionType":"EMAIL","Address":"you@example.com"}]},
    {"Notification":{"NotificationType":"ACTUAL","ComparisonOperator":"GREATER_THAN","Threshold":100,"ThresholdType":"PERCENTAGE"},
     "Subscribers":[{"SubscriptionType":"EMAIL","Address":"you@example.com"}]},
    {"Notification":{"NotificationType":"FORECASTED","ComparisonOperator":"GREATER_THAN","Threshold":100,"ThresholdType":"PERCENTAGE"},
     "Subscribers":[{"SubscriptionType":"EMAIL","Address":"you@example.com"}]}]'
# delete:
aws budgets delete-budget --account-id 111122223333 --budget-name goodspot-monthly
```

### 4. SNS topic `billing-alerts` + email subscription (us-east-1)

- **What:** SNS (Simple Notification Service) is AWS's publish/subscribe
  messaging. The alarm publishes to the topic; the topic emails every
  confirmed subscriber.
- **Settings:** standard topic, region us-east-1, one email subscription,
  confirmed.
- **Why:** CloudWatch alarms can't email directly; they notify a topic.
- **Cost:** not confirmed. The SNS pricing page I read didn't list email
  delivery prices or a free allowance. A billing alarm sends a handful of
  emails a month at most, so I expect $0 or a few cents, but that's an
  expectation, not a figure. Check https://aws.amazon.com/sns/pricing/ and
  the first bill.
- **Delete:** SNS console (us-east-1) → Topics → `billing-alerts` → Delete
  (also removes its subscriptions). Delete the alarm first, or it keeps
  pointing at a missing topic.

### 5. CloudWatch alarm `billing-over-1-usd` (us-east-1)

- **What:** an alarm on the `AWS/Billing` `EstimatedCharges` metric
  (month-to-date charges for the whole account, all regions).
- **Settings:** Maximum over 6 hours, > 1 USD, 1 of 1 datapoints, missing
  data treated as missing, action: notify `billing-alerts`. Requires
  "Receive CloudWatch Billing Alerts" in Billing preferences (permanent once
  on).
- **Why:** a backstop for the budget, from a different service, so one
  misconfiguration doesn't silence both.
- **Cost:** $0 within the CloudWatch free tier of 10 standard-resolution
  alarm metrics a month; otherwise about $0.10/month (AWS's US East example
  price).
  ([CloudWatch pricing, read 2026-12-14](https://aws.amazon.com/cloudwatch/pricing/))
  Sessions 13 and 15 may add more alarms; recount against the 10 then.
- **Delete:** CloudWatch (us-east-1) → Alarms → All alarms → select →
  **Actions** → **Delete**.

CLI equivalent:

```
aws sns create-topic --name billing-alerts --region us-east-1
aws sns subscribe --region us-east-1 --protocol email \
  --topic-arn arn:aws:sns:us-east-1:111122223333:billing-alerts \
  --notification-endpoint you@example.com     # then click the email link
aws cloudwatch put-metric-alarm --region us-east-1 \
  --alarm-name billing-over-1-usd \
  --namespace AWS/Billing --metric-name EstimatedCharges \
  --dimensions Name=Currency,Value=USD \
  --statistic Maximum --period 21600 --evaluation-periods 1 \
  --threshold 1 --comparison-operator GreaterThanThreshold \
  --treat-missing-data missing \
  --alarm-actions arn:aws:sns:us-east-1:111122223333:billing-alerts
# delete (alarm first, then topic):
aws cloudwatch delete-alarms --region us-east-1 --alarm-names billing-over-1-usd
aws sns delete-topic --region us-east-1 \
  --topic-arn arn:aws:sns:us-east-1:111122223333:billing-alerts
```

### 6. Security groups `goodspot-api` and `goodspot-db`

- **What:** two firewalls in the default VPC (your private network in AWS).
- **Settings:** `goodspot-db`: inbound TCP 5432 from security group
  `goodspot-api`, nothing else. `goodspot-api`: no inbound rules yet; session
  13 adds them. Both keep the default "all outbound".
- **Why:** naming a group instead of an IP means the rule still holds when the
  API's server is replaced and gets a new address.
- **Tradeoff to speak to:** this uses the default VPC, whose subnets are
  public. The database is kept off the internet by "no public address" and the
  security group, not by a private subnet. A company would add private subnets
  as another layer.
- **Cost:** $0. Security groups have no charge.
- **Delete:** after the database and the EC2 instance are gone, `goodspot-db`
  first (it refers to the other one):

```
aws ec2 delete-security-group --region us-east-1 --group-name goodspot-db
aws ec2 delete-security-group --region us-east-1 --group-name goodspot-api
```

### 7. Parameter Store: the two database passwords

- **What:** Systems Manager Parameter Store, AWS's key-value store for
  configuration. `SecureString` means encrypted with a KMS key (KMS is AWS's
  key service).
- **Settings:** `/goodspot/db/master-password` (you, for admin work) and
  `/goodspot/db/password` (the API). Standard tier, default `aws/ssm` key.
- **Why:** CLAUDE.md: deployed secrets live in Secrets Manager or Parameter
  Store. The EC2 role in session 13 will be allowed to read only the second.
- **Cost:** $0. Standard parameters and standard-throughput API calls are
  free. ([Systems Manager pricing, read 2026-12-15](https://aws.amazon.com/systems-manager/pricing/))
  Secrets Manager would be $0.40 per secret per month.
  ([Secrets Manager pricing, read 2026-12-15](https://aws.amazon.com/secrets-manager/pricing/))
- **Delete:**

```
aws ssm delete-parameters --region us-east-1 \
  --names /goodspot/db/master-password /goodspot/db/password
```

### 8. RDS instance `goodspot-db`

- **What:** one managed PostgreSQL 16 server.
- **Settings and why:**

  | Setting | Value | Why |
  |---|---|---|
  | Version | 16, latest default minor | Same major version as Compose and the Testcontainers tests |
  | Class | db.t4g.micro | One of the two classes AWS lists for the Free plan (the other is db.t3.micro) |
  | Multi-AZ | off | A standby in a second data center doubles the cost |
  | Storage | 20 GB gp2, autoscaling off | gp2 is the type the legacy free tier names. The disk can't grow and cost more by itself |
  | Encryption | on | Free, and can't be switched on later |
  | Public access | off | No address on the internet. Also avoids the public IPv4 charge |
  | Backups | 1 day | Free-plan accounts are refused longer retention, going by several public bug reports ([example](https://github.com/yc-software/qm/issues/352)); I didn't find AWS stating the number |
  | Deletion protection | on | One wrong command can't delete it |
  | Extended Support | off | Avoids a per-vCPU fee if Postgres 16 ever passes end of support |
  | Performance Insights, enhanced monitoring | off | Not needed in v1, and either can add cost |
  | Minor version upgrades | automatic (default) | Security patches, in a weekly window |

- **Cost (estimate, us-east-1, list price):**

  | Part | Calculation | Per month |
  |---|---|---|
  | Instance | $0.016/hour × 730 | $11.68 |
  | Storage | 20 GB × $0.115 | $2.30 |
  | Backups | within the free allowance | $0 |
  | **Total** | | **$13.98** |

  Rates are from two third-party pages quoting the AWS Price List
  ([slashcloudbill, 2026-11-07](https://slashcloudbill.com/blog/aws-rds-pricing/),
  [CloudRoute, 2026-11-14](https://www.cloudroutehq.com/aws/rds-pricing)),
  because AWS's own page loads its tables by script and I couldn't read them.
  **Check the [AWS page](https://aws.amazon.com/rds/postgresql/pricing/)
  before step 3.**
  Free-plan and free-tier terms:
  [RDS Free Tier](https://aws.amazon.com/rds/free/), read 2026-12-15.
- **What would push it over:** sustained high CPU. T4g instances save up CPU
  credits while idle, and running past them costs $0.075 per vCPU-hour. Four
  courts and one user won't get near it; a load test could.
- **Tradeoff to speak to:** one instance in one data center. If that zone
  fails, or during patching, the app is down until it returns. Multi-AZ is the
  production answer. Here the data can be rebuilt, so it isn't worth double.
- **Delete** (no final snapshot, because snapshots bill for storage):

```
aws rds modify-db-instance --region us-east-1 --db-instance-identifier goodspot-db \
  --no-deletion-protection --apply-immediately
aws rds delete-db-instance --region us-east-1 --db-instance-identifier goodspot-db \
  --skip-final-snapshot --delete-automated-backups
aws rds wait db-instance-deleted --region us-east-1 --db-instance-identifier goodspot-db
# should print nothing:
aws rds describe-db-snapshots --region us-east-1 --snapshot-type manual \
  --query 'DBSnapshots[].DBSnapshotIdentifier' --output text
```

### 9. CloudShell VPC environment `goodspot-vpc` (temporary)

- **What:** a browser terminal inside the VPC, used once to run the bootstrap
  SQL.
- **Settings:** default VPC, any subnet, security group `goodspot-api`.
- **Why:** the database has no public address. The alternatives were opening
  it to your home IP for a while, or paying for a small jump server.
- **Cost:** $0. CloudShell has no additional charge.
  ([AWS tutorial, read 2026-12-15](https://docs.aws.amazon.com/hands-on/latest/connect-to-private-amazon-rds-for-postgresql-from-aws-cloudshell/connect-to-private-amazon-rds-postgresql-database-using-aws-cloudshell.html))
- **Delete:** its tab → **Actions** → **Delete**. Do it right after step 5;
  while it exists it holds on to the `goodspot-api` group.
