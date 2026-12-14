# Session 11: AWS account setup (IAM user with MFA, billing alarm, budget)

**Status: Waiting on Daniel.** Prepared on `agent/v1`, 2026-12-14. I have no
AWS access and don't create AWS resources, so everything that *can* live in
the repo is here, and the account steps are yours (about 30 minutes, all
free or close to free).

| What | Result |
|---|---|
| `scripts/aws/check-account-baseline.test.sh` (fake `aws` CLI), in this environment | 26 checks run, 26 passed |
| Mutation check: removed `--region us-east-1` from the alarm lookup | tests failed, as they should |
| Checker against your real account | **not run**: no AWS access here. You run it at the end of step 6 |
| API and web code | unchanged this session |

## What you need to do

Follow [`docs/AWS.md`](../AWS.md), "Session 11: account baseline":

1. Root: add MFA, confirm there are no root access keys.
2. Root: activate IAM access to billing.
3. Root, for the last time: create group `admins` and user `daniel-admin`,
   then sign in as that user and add its MFA.
4. Budget `goodspot-monthly`: $1/month tripwire, emails on the first cent
   you'd actually owe (after credits).
5. Billing alarm `billing-over-1-usd` in us-east-1 → SNS topic → your email.
   **Click the confirmation email.**
6. Install AWS CLI ≥ 2.32, `aws login --profile goodspot`, then
   `AWS_PROFILE=goodspot scripts/aws/check-account-baseline.sh`. When it
   exits 0, session 11 is done. Mark the rows in the Inventory table
   "Created <date>" and fill in the "Account" line (plan, credits, end date).

Sessions 12–16 all need this account, so the build pauses here until the
checker passes. (Session 17, OpenAPI docs, doesn't need AWS, but the plan says
to work in order. Tell me if you'd rather I do it while waiting.)

## What was built

| File | What it does |
|---|---|
| `docs/AWS.md` | New. Region choice, step-by-step console instructions, and one entry per resource: what, settings, why, monthly cost with source and date, how to delete. CLI equivalents for the budget and alarm (future Terraform input). |
| `scripts/aws/check-account-baseline.sh` | Read-only check that the baseline really exists: not root, root MFA, no root keys, user MFA, a budget, a billing alarm in us-east-1 with a **confirmed** email subscriber. Exit 0 / 1 (failed) / 2 (couldn't check). |
| `scripts/aws/check-account-baseline.test.sh` | 26 checks against a fake `aws` program on `PATH`, one account state per test. |
| `.github/workflows/ci.yml` | New `scripts` job runs those tests. No AWS credentials involved. |
| `README.md` | AWS setup pointer; CI now has four jobs. |
| `docs/DECISIONS.md` | ADR-016 (access) and ADR-017 (cost guardrails), drafts. |

## Decisions (interview framing)

**1. IAM user with MFA, and no access keys at all (ADR-016).**
CLAUDE.md fixes "IAM user with MFA". The interesting part is CLI access. The
old default is an access key pair in `~/.aws/credentials`: a password that
never expires, sits in a file, and skips MFA. Since late 2025, `aws login`
signs in through the browser (password + MFA) and gives the CLI temporary
credentials for up to 12 hours. So there is no long-lived secret on the
laptop to leak. AWS recommends IAM Identity Center for people. That's the
right answer for a team or several accounts, but it needs AWS Organizations,
which is more setup than one person needs. Be ready to say that.

**2. The daily user is an admin, the machines won't be.**
`AdministratorAccess` on yourself is normal in a one-person account. Writing
a least-privilege policy for a human who does everything isn't worth it.
Least privilege matters for *machines*, which run unattended and whose
credentials sit on servers: the EC2 role (session 13) will only read its
secrets and pull its image; the GitHub deploy role (session 16) only pushes
to ECR and triggers the deploy.

**3. Two cost alerts from two services (ADR-017).**
The **budget** is primary: it can alert on a *forecast* (before the money is
spent), emails without SNS, and lets you choose whether credits count. We
count them, so it fires on money you'd actually owe. The **CloudWatch billing alarm** is the backstop: different service,
different settings, so one mistake doesn't silence both. Both are
**notifications, not limits**. Outside the Free plan, AWS has no hard
spending cap. Only deleting
resources stops charges, which is why every entry has delete steps.

**4. One region: us-east-1.**
Billing metrics and CloudFront certificates both have to be in us-east-1
anyway, and a single region means teardown can't miss a forgotten resource
in another one.

**5. A checker script instead of a checklist.**
"Did I really confirm the SNS email?" is the classic silent failure: the
alarm fires and nobody hears it. The script turns the CLAUDE.md rule into a
command with an exit code. It only uses describe/list/get calls, so it's safe
to run any time. It's tested with a **fake `aws` on `PATH`**, the same idea
as faking NWS in the Java tests. The fake can't prove the `--query`
expressions match real AWS output, so running it once on your account is
the real check.

## Costs in one place

| Resource | Est. monthly | Source |
|---|---|---|
| Root MFA, IAM user/group/MFA | $0 | IAM has no charge |
| Budget (no actions, no reports) | $0 | AWS Budgets pricing page, read 2026-12-14 |
| Billing alarm (1 standard alarm metric) | $0 within the 10-alarm free tier; else ~$0.10 | CloudWatch pricing page, read 2026-12-14 |
| SNS topic + email | **not confirmed**; expected $0 to a few cents | SNS pricing page didn't list email prices. Check it, and the first bill |

New accounts (after 15 July 2025) earn **$20 in credits for creating a
budget**. Check your plan and credits first (AWS.md, "Before you start").

## For Daniel

- **Do:** steps 1–6 above, then reply "session 11 done" (or just let the
  next run find a passing checker in your note).
- **Decided (2026-12-14): $0 out of pocket.** The budget is now a $1
  tripwire that emails on the first real cent, and the alarm is at $1. If
  you're creating the account now, choose the **Free plan**: it can't charge
  you until you upgrade. Later sessions must fit the free tier or credits,
  and anything that can't is raised with you first. See AWS.md, "Cost rule".
  Write your reasoning in ADR-017.
- **Still open from session 10:** should `docker compose up` also serve the
  web app (one nginx container, local only)? Yes/no.

## Jargon

- **Root user:** the account's sign-up email identity. Unrestricted, can't be limited by IAM.
- **IAM (Identity and Access Management):** AWS's system of users, groups, roles and permission policies.
- **IAM user vs IAM role:** a user is a long-lived identity for one person or program; a role has no password or keys and is *assumed* for temporary credentials (EC2 instances and CI use roles).
- **IAM group:** a set of users that share attached policies.
- **Managed policy:** a permission document maintained by AWS (e.g. `AdministratorAccess`) that you attach rather than write.
- **MFA (multi-factor authentication):** a second proof (phone app code, passkey) on top of the password.
- **Access key:** a long-lived key ID + secret for API/CLI calls. The thing that leaks into GitHub.
- **`aws login`:** CLI command (v2.32+) that signs in through the browser and caches short-lived credentials.
- **AWS Budgets:** cost/usage thresholds that email (or act) when crossed, including on forecasts.
- **CloudWatch alarm:** watches one metric and changes state (OK/ALARM) when it crosses a threshold, triggering actions.
- **`EstimatedCharges`:** the billing metric: month-to-date charges for the account, published to us-east-1.
- **SNS (Simple Notification Service):** publish/subscribe messaging; a *topic* fans out to *subscriptions* (email, SMS, HTTP…).
- **ARN (Amazon Resource Name):** the unique ID of any AWS thing, e.g. `arn:aws:iam::123456789012:user/daniel-admin`.
- **Region:** an independent set of AWS data centers (us-east-1 = N. Virginia). Most resources live in exactly one.
- **CloudTrail:** the account's log of who called which AWS API, when.
- **JMESPath / `--query`:** a JSON query language built into the AWS CLI, used to pick one value out of a response.

## Quiz

<details>
<summary>1. Your laptop is stolen, unlocked. What can the thief do to your AWS account with this setup, versus with an access key in <code>~/.aws/credentials</code>?</summary>

With `aws login`: at most use the cached session until it expires (≤ 12 h),
then they need your password *and* your MFA device. With an access key: full
admin from anywhere, indefinitely, until you notice and delete the key. MFA
is never asked for. That's why there are no access keys.
</details>

<details>
<summary>2. The billing alarm is set to $1 and you leave an RDS instance running for a month. Exactly when do you hear about it, and what stops the charges?</summary>

The budget's 1% alert fires on the first real cent owed (after credits),
and its *forecast* alert once AWS projects the month past $1. The alarm fires
once month-to-date charges pass $1. Billing data
lags by hours, so neither is instant. Nothing *stops* the charges: alerts
only notify. You have to stop or delete the instance (or set up a budget
action, which we chose not to). That's why every AWS.md entry has its delete
steps next to its cost.
</details>

<details>
<summary>3. The checker says "the alarm's topic has a confirmed subscription: FAIL" but the alarm exists and is OK. Why does that matter, and why test it with a fake <code>aws</code> instead of the real account?</summary>

An unconfirmed email subscription receives nothing, so the alarm would go
to ALARM silently: the most common way this setup fails in practice. The
fake makes the tests run in CI with no AWS account and no credentials (CI
never touches AWS before session 16), and lets each test set up one account
state on purpose. The tradeoff: the fake trusts that the `--query`
expressions are right, so one run against the real account is still needed.
</details>
