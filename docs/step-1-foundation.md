# Step 1 — Foundation

When this step is done you have:

- budget alerts on both accounts;
- a place for Terraform state in each cloud (Azure Blob container, S3 bucket);
- an app resource group on Azure, empty for now;
- four identities GitHub Actions can use **without any stored key**: a read-only *plan* identity and a *deploy* identity per cloud;
- a green `oidc-smoke-test` run proving all four work.

Nothing here costs money in practice: an empty resource group, two tiny state stores and some IAM objects.

---

## 0. Before anything (by hand, listed in the README)

0. **Use a classic AWS account** ("Sign up for AWS (advanced)", root e-mail and password). Accounts from AWS's new "Projects" sign-up (Google, GitHub or Apple sign-in) block IAM OpenID Connect providers and IAM console passwords with service control policies you cannot change, and only offer us-east-2, eu-north-1 and ap-southeast-2. GitHub OIDC and the Azure → AWS federation are impossible there.
1. **Budget alerts, first.** AWS budget recipients added after 30 September 2026 must click the verification e-mail before alerts arrive.
   - AWS: Billing and Cost Management → Budgets → Create budget → *Monthly cost budget*, USD 5, alerts at 80 % actual and 100 % forecasted, to your e-mail.
   - Azure: Cost Management → Budgets → Add, scope = your subscription, USD 5 monthly, alerts at 50 %, 80 %, 100 % actual and 100 % forecasted.
2. **Safe sign-in, no access keys (Week 6).**
   - AWS root user: MFA on, no access keys, used only for billing.
   - Daily work: an IAM user (for example `ozan-admin`) with console access, MFA, and the managed policies `AdministratorAccess` and `SignInLocalDevelopmentAccess`.
   - CLI: `aws login` (AWS CLI ≥ 2.32) turns the IAM user's console sign-in into short-lived, auto-rotated credentials. Do **not** enable IAM Identity Center or AWS Organizations on a Free plan account: that converts it to the Paid plan and the free credits expire.
3. **Tools.** Terraform ≥ 1.11, Azure CLI, AWS CLI ≥ 2.32, Git, the GitHub CLI (`gh`) and `jq`. Java 21, Node 22+, Angular CLI and Docker come in step 2.
4. **Repository.** Create a public GitHub repository (for example `cloudshop`), copy this skeleton into it and push to `main`.

## 1. Azure bootstrap

You need *Owner* on the subscription and *Global Administrator* in the directory. With your own Azure account you have both.

```bash
az login
az account show --query "{subscription:id, tenant:tenantId, user:user.name}" --output table

cd infra/bootstrap/azure
cp terraform.tfvars.example terraform.tfvars   # fill in subscription_id, owner, github_owner, github_repo, github_owner_id, github_repo_id
terraform init
terraform plan -out=bootstrap.tfplan           # read it: about 20 resources, nothing destroyed
terraform apply bootstrap.tfplan
terraform output -json github_actions_variables
```

The first run can take a few minutes while Azure registers the resource providers.

## 2. AWS bootstrap

Terraform may not read `aws login` sessions directly yet, so it uses a second profile that asks the CLI for fresh credentials whenever it needs them. Add this to `~/.aws/config` (Windows: `%USERPROFILE%\.aws\config`) once:

```ini
[profile cloudshop-tf]
credential_process = aws configure export-credentials --profile cloudshop --format process
region = eu-central-1
```

```bash
aws login --profile cloudshop          # browser sign-in as your IAM user; lasts up to 12 hours
export AWS_PROFILE=cloudshop-tf        # PowerShell: $env:AWS_PROFILE = "cloudshop-tf"
aws sts get-caller-identity            # must show your IAM user, not root

cd infra/bootstrap/aws
cp terraform.tfvars.example terraform.tfvars   # fill in owner, github_owner, github_repo, github_owner_id, github_repo_id
terraform init
terraform plan -out=bootstrap.tfplan
terraform apply bootstrap.tfplan
terraform output -json github_actions_variables
```

If apply fails with `EntityAlreadyExists` for the OpenID Connect provider, your account already has a GitHub provider (Lab 12). Set `create_github_oidc_provider = false` in `terraform.tfvars` and apply again.

## 3. GitHub settings (by hand, listed in the README)

1. **Repository variables** — Settings → Secrets and variables → Actions → *Variables* tab. Add every key from both `github_actions_variables` outputs. They are identifiers, not secrets. With the GitHub CLI, from each bootstrap folder:

   ```bash
   terraform output -json github_actions_variables \
     | jq -r 'to_entries[] | "\(.key)\t\(.value)"' \
     | while IFS=$'\t' read -r key value; do gh variable set "$key" --body "$value"; done
   ```

2. **Environment `prod`** — Settings → Environments → New environment → `prod`:
   - Required reviewers: yourself. Leave *Prevent self-review* unchecked, since you are the only reviewer.
   - Deployment branches and tags: *Selected branches* → `main`.
3. **Protect `main`** — Settings → Rules → Rulesets → New branch ruleset, target `main`: require a pull request before merging (0 approvals, you work alone), block force pushes. Required status checks are added in step 2 once `pr.yml` exists.

## 4. Smoke test

1. **Plan identities:**
   ```bash
   git switch -c test/oidc
   # change the comment on line 3 of .github/workflows/oidc-smoke-test.yml
   git commit -am "test: OIDC plan identities" && git push -u origin test/oidc
   ```
   Open a pull request. The `plan-identities` job must be green.
2. **Deploy identities:** Actions → *oidc-smoke-test* → *Run workflow* on `main` → approve the `prod` deployment. The `deploy-identities` job must be green.

Role assignments can take up to about 5 minutes to take effect. If the first run says `AuthorizationFailed` or `AuthorizationPermissionMismatch`, wait and re-run.

## 5. Keep the bootstrap state safe

`infra/bootstrap/*/terraform.tfstate` lives only on your laptop (gitignored), because these stacks create the remote state stores themselves. Keep a private copy (for example in OneDrive). If it is ever lost, nothing stops working; you would only need `terraform import` to manage those resources again.

Optional: once both stores exist, you can move the bootstrap state into them. Add a `backend` block (`azurerm` with key `bootstrap/azure.tfstate`, or `s3` with key `bootstrap/aws.tfstate` and `use_lockfile = true`), then run `terraform init -migrate-state`.

## Troubleshooting

| Message | Meaning | Fix |
|---|---|---|
| `AADSTS700213: No matching federated identity record found` | The GitHub token's subject does not match the identity | The log prints the subject GitHub sent. Repositories created after 15 July 2026 send `repo:OWNER@OWNER_ID/REPO@REPO_ID:...`: set `github_owner_id` and `github_repo_id` (`gh api repos/OWNER/REPO --jq '{owner_id: .owner.id, repo_id: .id}'`). Also check name spelling and case, the environment name, and that the job ran from a PR (plan) or the `prod` environment (deploy) |
| `Not authorized to perform sts:AssumeRoleWithWebIdentity` | Same, on AWS | Same checks; `aws iam get-role --role-name cloudshop-github-plan` shows the trust policy |
| `Insufficient privileges` on `azuread_app_role_assignment` | Your user is not a Global Administrator | Entra ID → Roles and administrators: check your role |
| `AuthorizationFailed` naming an action during a PR plan (later steps) | The plan role lacks a read action the provider needs | Add the action to `azurerm_role_definition.terraform_plan` and re-apply the bootstrap |

## What this step adds to the README

- Created by hand: the budget alerts, the bootstrap runs from the laptop (the pipeline cannot create the identities it signs in with), and the GitHub repository settings.
- Security: no cloud keys anywhere. GitHub signs in through OIDC. Pull requests get read-only identities, and only the approved `prod` environment can deploy. AWS app roles are capped by a permissions boundary.
