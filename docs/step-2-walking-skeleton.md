# Step 2: Walking skeleton

When this step is done, a merge to `main` deploys everything below through the pipeline alone:

- a hello-world Angular page on Static Web Apps that shows whether the API is up;
- a Spring Boot `GET /health` API on Container Apps (scales to zero);
- a no-op Java 21 Lambda.

The work is done in six slices, one at a time. Tick each item as it is finished.

---

## Decisions

- **API logs** go through Azure Monitor (`logs_destination = "azure-monitor"`), and a diagnostic setting forwards them to a Log Analytics workspace. The direct link is not used: in azurerm 4.81, its refresh lists every workspace in the subscription, our identities can see only `rg-cloudshop`, so every plan would show the same change again.
- **tflint** runs with both provider rule sets (azurerm and aws), pinned in `infra/*/.tflint.hcl`.
- **No Actuator**: `/health` is a small controller.
- **The Lambda jar** is passed between jobs as a workflow artifact and uploaded straight to Lambda (`filename`). There is no S3 bucket for code. Plan files are never uploaded.
- **PR plans take no state lock** (`-lock=false`). They only read. A new push cancels the PR run that is still going, and a plan cancelled while holding the lock would leave it behind and block the next deploy. Deploys lock as usual (`-lock-timeout=5m`).
- **PR plans use the PR's head SHA as the image tag.** Every merge ships a new image, so every PR plan shows that one change on `ca-cloudshop-api`. The tag is planned only, never pushed.
- **checkov skips are inline, one per resource**, each with its reason. `.checkov.yaml` holds the settings and no repo-wide skips, so resources added later are still checked. The bootstrap is scanned too (B6).

## Bootstrap findings

| # | Finding | Blocks | What to do |
|---|---|---|---|
| B1 | On every refresh, `azurerm_static_web_app` calls `Microsoft.Web/staticSites/listAppSettings/action`. The `terraform_plan` role only has `listSecrets`. | Every PR plan after the first deploy (`AuthorizationFailed`) | By hand: in `infra/bootstrap/azure/identities.tf`, add `"Microsoft.Web/staticSites/listAppSettings/action"` to `azurerm_role_definition.terraform_plan` and re-apply. Do it before the first merge. |
| B2 | When the Container Apps environment is linked to Log Analytics directly, its refresh lists workspaces at subscription scope. | Clean plans | Avoided by the Azure Monitor route (see Decisions). No bootstrap change. |
| B3 | The azurerm backend with `use_azuread_auth = true` uses only the blob data plane. The plan identity has no rights on `rg-cloudshop-mgmt`. | Nothing, if handled | Don't pass `resource_group_name` to the backend. |
| B4 | A first push to GHCR from a user account creates a **private** package, and Container Apps can't pull it without credentials. | The first deploy | One-time, by hand: after the first `build` job, set the `cloudshop-api` package to Public, then approve `prod`. |
| B5 | Required status checks can only be added once `pr.yml` exists. | Nothing | By hand, after slice 6: add `backend`, `lambda`, `frontend`, `iac`, `plan` to the `main` ruleset. |
| B6 | checkov scans the bootstrap too and found 15 failures there (table below). | The `iac` check | By hand: fixes A1–A4 and 10 inline skips (already pasted into the working tree, 0 failed), then `terraform fmt` and a re-apply of both bootstraps before the PR. See "After slice 6". |

### B6: checkov findings in the bootstrap

**a** = real and cheap to fix, **b** = accepted for cost or design, **c** = doesn't apply. Each b/c finding is skipped inline with its reason.

| # | Check | Resource | What it means | Verdict |
|---|---|---|---|---|
| 1 | CKV_AWS_356 | `gh_deploy_iam` | The deploy role could read every IAM policy (`"*"`). | **a** A1: only AWS-managed and `cloudshop-*` policies; `ListOpenIDConnectProviders` keeps `"*"` (no resource type) |
| 2 | CKV_AWS_356 | `app_boundary` | App roles could create and write to any log group. | **a** A2: logs only on `/aws/lambda/cloudshop-*`; metrics and X-Ray keep `"*"` (no resource type) |
| 3 | CKV_AWS_111 | `app_boundary` | Same statement: write access without a resource limit. | **a** A2 |
| 4 | CKV_AZURE_206 | state storage account | LRS: all copies in one datacenter. | **b** versioning and 14-day soft delete cover lost state |
| 5 | CKV_AZURE_59 | state storage account | Reachable from the internet (still needs Entra auth). | **b** GitHub runners have no fixed IPs; no VNets (cost rule) |
| 6 | CKV_AZURE_33 | state storage account | No Queue service logging. | **c** no queues |
| 7 | CKV2_AZURE_1 | state storage account | Microsoft-managed key, not customer-managed. | **b** a CMK needs Key Vault (cost) |
| 8 | CKV2_AZURE_41 | state storage account | No SAS expiry policy. | **a** A3: `sas_policy`, 1 hour |
| 9 | CKV2_AZURE_40 | state storage account | Shared-key auth: the account key bypasses Entra ID and RBAC. The state holds the SWA deploy token. | **a** A4: `shared_access_key_enabled = false` + provider `storage_use_azuread = true` |
| 10 | CKV2_AZURE_33 | state storage account | No private endpoint. | **b** needs a VNet; runners couldn't reach it |
| 11 | CKV2_AZURE_21 | state container | Blob reads not logged. | **b** needs a workspace in the bootstrap (cost) |
| 12 | CKV_AWS_144 | state bucket | No cross-region replication. | **b** a second bucket (cost); versioning covers lost state |
| 13 | CKV2_AWS_62 | state bucket | No event notifications. | **c** nothing reacts to state events |
| 14 | CKV_AWS_18 | state bucket | No access logging. | **b** needs a log bucket; only two roles and the admin can reach it |
| 15 | CKV_AWS_145 | state bucket | SSE-S3, not KMS. | **b** already encrypted at rest; KMS adds cost and key permissions |

Checked on a copy: with A1–A4 and the skips, checkov over the whole repo gives 0 failed and 19 skipped (10 bootstrap, 8 Lambda, 1 Dockerfile). Nothing in the repo uses the storage account key: both backends and `terraform_remote_state` use Entra ID, and the smoke test uses `--auth-mode login`.

Checked and fine:
- the plan role against every refresh call of the slice 4 resources (checked in the azurerm 4.81.0 source). The resource group, managed identity and diagnostic setting only GET (`*/read`). Log Analytics adds `sharedKeys`, the Container App adds `containerApps/listSecrets`, and the Static Web App adds `listSecrets`, `listAppSettings` (B1) and a GET on `basicAuth`. The Container Apps environment only GETs, because with `azure-monitor` there is no workspace lookup (B2). `azurerm_client_config` makes no call;
- AWS `ReadOnlyAccess` for the Lambda, log group and role (`lambda:Get*/List*`, `logs:Describe*/List*`, `iam:Get*/List*`);
- the `*.tflock` lock-file rule (`app/aws.tfstate.tflock`);
- every IAM call of the slice 5 code, against `infra/bootstrap/aws/iam.tf`. **No gap.** The deploy role:
  - creates `cloudshop-app-receipt` (`CreateRole`, `PutRolePolicy`, `DeleteRolePolicy`) only because the role carries the boundary (`AppRolesOnlyWithBoundary`);
  - refreshes, tags and deletes it (`GetRole`, `ListRolePolicies`, `GetRolePolicy`, `ListAttachedRolePolicies`, `ListRoleTags`, `TagRole`, `UntagRole`, `UpdateAssumeRolePolicy`, `ListInstanceProfilesForRole`, `DeleteRole`) through `ManageAppRoles`;
  - passes it only to Lambda (`PassAppRolesToLambdaOnly`);
  - manages Lambda, the log group and the state bucket through PowerUserAccess;
- the boundary allows `logs:CreateLogStream`/`PutLogEvents`, so the Lambda role's effective rights are exactly its inline policy;
- the AWS jobs reading the Azure state (`terraform_remote_state`): both GitHub identities have Storage Blob Data Contributor on the state account;
- the jar (1.1 MB) is far under Lambda's 50 MB direct-upload limit;
- Azure Contributor for every resource here and for `az staticwebapp secrets list`;
- resource providers already registered;
- no globally unique names in this step.

## Versions (checked 2026-12-10)

| Thing | Version |
|---|---|
| Spring Boot | 4.2.0. Starters `spring-boot-starter-webmvc`, `spring-boot-starter-webmvc-test` |
| Java | 21 (Temurin) |
| Maven wrapper | 3.3.4, `only-script` (no jar in Git), running Maven 3.10.2 |
| Lambda libraries | `aws-lambda-java-core` 1.4.1, `aws-lambda-java-events` 3.16.1 (brings `joda-time` 2.10.8), `maven-shade-plugin` 3.6.2, JUnit Jupiter 6.1.3. No Spring parent, so the standard plugins are pinned: clean 3.5.0, resources 3.5.0, compiler 3.16.0, surefire 3.6.1, jar 3.5.1, install 3.2.0 |
| Angular | 22.3.x (standalone, zoneless, Vitest). Node 24 LTS |
| Terraform CLI | `>= 1.11` in code. CI pins 1.17.3 |
| azurerm / aws | `~> 4.0` locked at 4.81.0 / `~> 6.0` locked at 6.75.0 |
| tflint | 0.66.0; rule sets azurerm 0.33.0, aws 0.50.0 |
| checkov | 3.4.14 |
| actionlint | 1.7.12 (includes shellcheck 0.11.0) |
| GitHub Actions | pinned to full commit SHAs (looked up with `git ls-remote`, annotated tags peeled): `actions/checkout` v7.0.1, `actions/setup-java` v6.3.0, `actions/setup-node` v7.2.0, `actions/upload-artifact` v7.0.2, `actions/download-artifact` v8.0.2, `hashicorp/setup-terraform` v4.0.1, `azure/login` v3.1.0, `aws-actions/configure-aws-credentials` v6.3.2, `Azure/static-web-apps-deploy` v1 |
| CI tool images | tflint, checkov and actionlint run as Docker images pinned by digest (in `pr.yml`) |

## Cloud resources

**Azure.** Everything goes in the existing `rg-cloudshop` (read with a data source), `germanywestcentral`. The one exception is Static Web Apps, in `eastus2`.

| Resource | Name | Notes |
|---|---|---|
| Log Analytics workspace | `log-cloudshop` | PerGB2018, 30-day retention, `daily_quota_gb = 0.1` |
| Container Apps environment | `cae-cloudshop` | Consumption, no VNet, `logs_destination = "azure-monitor"` |
| Diagnostic setting | `diag-cae-cloudshop` | environment → `log-cloudshop`: console and system logs, resource-specific tables `ContainerAppConsoleLogs` / `ContainerAppSystemLogs` |
| User-assigned identity | `id-cloudshop-api` | attached to the Container App; unused until Step 3 |
| Container App | `ca-cloudshop-api` | `ghcr.io/haleshin/cloudshop-api:<sha>`, external ingress on 8080, 0.25 vCPU / 0.5 GiB, min 0 / max 1, probes on `/health` (startup allows 2 min), env `APP_CORS_ALLOWED_ORIGINS` |
| Static Web App | `swa-cloudshop` | Free tier, `eastus2` |

**AWS** (`eu-central-1`):

| Resource | Name | Notes |
|---|---|---|
| IAM role | `cloudshop-app-receipt` | trusted by `lambda.amazonaws.com`, permissions boundary, inline policy: write logs to its own log group only |
| Log group | `/aws/lambda/cloudshop-receipt` | 7-day retention |
| Lambda function | `cloudshop-receipt` | `java21`, `arm64`, 512 MB, 15 s, handler `io.github.haleshin.cloudshop.receipt.ReceiptHandler::handleRequest`, env `API_BASE_URL`, not in a VPC |

**Tags** on everything: `project=cloudshop`, `environment=prod`, `owner=ozan`, `course=cse415`, `managed-by=terraform`.

## How values flow

| Value | From → to |
|---|---|
| Image tag | The `build` job pushes `ghcr.io/haleshin/cloudshop-api:${{ github.sha }}`, and the `deploy` job passes it as `TF_VAR_api_image`. PR plans use the PR head SHA; that image is planned only, never pushed. |
| Lambda jar | `functions/receipt/target/receipt.jar` (reproducible: fixed `project.build.outputTimestamp`) is built by the `lambda` job (PR) or the `build` job (deploy) and uploaded as the `receipt-jar` artifact. The plan and deploy jobs download it to the same folder and pass `TF_VAR_lambda_jar_path=../../functions/receipt/target/receipt.jar`: the same string as on the laptop, so `filename` never shows a change. Terraform uses `filename` + `source_code_hash`. |
| API URL | The Azure output `api_url` goes (a) to the AWS stack through `terraform_remote_state` (`defaults = { api_url = "" }`), as the Lambda env `API_BASE_URL`; (b) to the deploy job, which writes it into `config.json` in the built SPA before upload. |
| CORS origin | Inside the Azure stack: the SWA default host name becomes the Container App env `APP_CORS_ALLOWED_ORIGINS`. |
| SWA token | Fetched at run time with `az staticwebapp secrets list`, masked, and used only by the SWA deploy step. Never stored and never a Terraform output. |
| Credentials | Terraform: `ARM_USE_OIDC=true` + `ARM_CLIENT_ID/TENANT_ID/SUBSCRIPTION_ID` (fresh tokens for long jobs). AWS: `configure-aws-credentials`. AWS jobs also set ARM_* for the remote state. |
| Backend config | Azure: `-backend-config` for the storage account and container. AWS: `-backend-config` for the bucket. Keys and flags are fixed in the `backend` blocks. Other values come from repository variables as `TF_VAR_*`. |

---

## Before you start (by hand)

- [x] Install JDK 21 (Temurin), Node 24 LTS and Docker. tflint and checkov are optional locally, since CI runs them. On Arch, npm is a separate package (`pacman -S npm`). Docker without sudo needs the `docker` group and a new login session.
- [x] B1: add `Microsoft.Web/staticSites/listAppSettings/action` to the bootstrap plan role and re-apply `infra/bootstrap/azure`.

## Slice 1: Backend (`backend/`)

- [x] `pom.xml`: parent `spring-boot-starter-parent` 4.2.0, Java 21, `spring-boot-starter-webmvc`; test `spring-boot-starter-webmvc-test`. Group `io.github.haleshin`, artifact `cloudshop-api`.
- [x] Maven wrapper 3.3.4, only-script: `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties` (Maven 3.10.2).
- [x] `src/main/java/io/github/haleshin/cloudshop/CloudshopApplication.java`
- [x] `.../health/HealthController.java`: `GET /health` returns `{"status":"UP"}`.
- [x] `.../config/CorsConfig.java`: allowed origins from `app.cors.allowed-origins` (env `APP_CORS_ALLOWED_ORIGINS`), default `http://localhost:4200`, GET only.
- [x] `src/main/resources/application.yaml`: port 8080, graceful shutdown, the CORS default.
- [x] Test `.../health/HealthControllerTest.java` (`@WebMvcTest` + MockMvc): 200 with the body; the CORS header is present for an allowed origin and absent for any other.
- [x] `Dockerfile`: multi-stage. `eclipse-temurin:21-jdk-noble` builds with `./mvnw package -DskipTests`; `eclipse-temurin:21-jre-noble` runs it as a non-root user with `-XX:MaxRAMPercentage=75`, `EXPOSE 8080`. Base images pinned by digest; the build stage installs `unzip` so `mvnw` fetches the checksummed `.zip`. OCI label `org.opencontainers.image.source`.
- [x] `.dockerignore`
- [x] CLAUDE.md → Commands: `cd backend && ./mvnw verify`, `docker build -t cloudshop-api:dev backend`.

## Slice 2: Lambda (`functions/receipt/`)

- [x] `pom.xml`: Java 21, `aws-lambda-java-core` 1.4.1 and `aws-lambda-java-events` 3.16.1 (no AWS SDK), JUnit Jupiter 6.1.3 (test), shade 3.6.2, `<finalName>receipt</finalName>`, fixed `project.build.outputTimestamp`.
- [x] Maven wrapper (same as the backend).
- [x] `src/main/java/io/github/haleshin/cloudshop/receipt/ReceiptHandler.java`: `RequestHandler<S3Event, Map<String, String>>`. Logs the bucket and the URL-decoded key of each record. A null event or missing `Records` (e.g. `aws lambda invoke` with `{}`) counts as zero records. Returns `{"status":"ok"}`.
- [x] Test `ReceiptHandlerTest.java`: a sample S3 event with two records (checks the log lines, including a decoded `+` in a key) and empty events (empty list, no `Records`, `null`). A small recording `Context` stands in for the runtime; no extra test library.
- [x] CLAUDE.md → Commands: `cd functions/receipt && ./mvnw verify` → `target/receipt.jar`. Checked: two builds give the same SHA-256.

## Slice 3: Frontend (`frontend/`)

- [x] `ng new` (Angular 22.3.1): project `frontend`, plain CSS, no SSR, no routing, standalone, zoneless, Vitest (jsdom). Lock file committed.
- [x] `src/app/app-config.ts`: `provideAppInitializer` loads `/config.json` (`{ "apiBaseUrl": "..." }`) into `ConfigService` before the app starts; the app does not start without it.
- [x] `src/app/app.ts` / `app.html` / `app.css`: a "Cloudshop" heading and "API status: ok" / "API unreachable" from `GET {apiBaseUrl}/health` (ok only for `{"status":"UP"}`).
- [x] `public/config.json`: `http://localhost:8080` for local dev. The pipeline overwrites it in `dist`.
- [x] `public/staticwebapp.config.json`: navigation fallback to `index.html`; `Cache-Control: no-store` on `/config.json`.
- [x] Test `src/app/app.spec.ts` (HttpTestingController): the heading renders, a mocked `/health` UP shows "API status: ok", a network error shows "API unreachable".
- [x] CLAUDE.md → Commands: `npm ci`, `npx ng test --watch=false`, `npx ng build` → `dist/frontend/browser`, `npx ng serve`.

## Slice 4: Azure stack (`infra/azure/`)

- [x] `versions.tf`:
  - Terraform `>= 1.11`, azurerm `~> 4.0`;
  - `backend "azurerm" { key = "app/azure.tfstate", use_azuread_auth = true }`. No `use_oidc` in the block: CI sets `ARM_USE_OIDC=true`, and the laptop uses the Azure CLI login;
  - provider `resource_provider_registrations = "none"`, subscription from `ARM_SUBSCRIPTION_ID`.
- [x] `main.tf`: `data "azurerm_resource_group" "app"`, `data "azurerm_client_config"`, `local.tags`.
- [x] `api.tf`: `log-cloudshop` (30 days, 0.1 GB/day cap), `cae-cloudshop` (azure-monitor, no workspace link), `diag-cae-cloudshop`, `id-cloudshop-api`, `ca-cloudshop-api`.
- [x] `web.tf`: `swa-cloudshop` (Free, `var.static_web_app_location`).
- [x] `variables.tf`: `resource_group_name` (default `rg-cloudshop`), `api_image` (must start with `ghcr.io/`), `static_web_app_location` (default `eastus2`).
- [x] `outputs.tf`: `api_url`, `static_web_app_name`, `static_web_app_url`, `tenant_id`, `api_identity_client_id`, `api_identity_principal_id`. Never the SWA `api_key`.
- [x] `.terraform.lock.hcl` (azurerm 4.81.0).
- [x] `.tflint.hcl` (`terraform` recommended preset + azurerm rule set 0.33.0). Clean with tflint 0.66.0.
- [x] checkov 3.4.14: no findings, so no skips. It has no checks for these resource types yet; if CI ever reports one, skip it inline with a one-line reason.
- [x] Plan-role check: no missing action for a read-only refresh (see "Checked and fine").
- [x] `terraform fmt -check`, `init -backend=false`, `validate` pass.
- [x] By hand: run a plan from your laptop (below). It should show 6 to add.

### Run a plan from your laptop

This checks the code against the real subscription before any workflow exists. It runs with **your** admin rights, so it proves the code, not the plan identity's rights (the first PR plan proves those). It only reads. It takes the state lock (a blob lease) for a moment and does not write any resources.

```bash
az login                                   # if `az account show` fails
export ARM_SUBSCRIPTION_ID=$(az account show --query id -o tsv)

cd infra/azure
terraform init -reconfigure \
  -backend-config="storage_account_name=$(terraform -chdir=../bootstrap/azure output -raw tfstate_storage_account)" \
  -backend-config="container_name=$(terraform -chdir=../bootstrap/azure output -raw tfstate_container)"

# From Step 3 on: two more values (CI sets them from GitHub variables).
export TF_VAR_aws_account_id=$(terraform -chdir=../bootstrap/aws output -raw account_id)
export TF_VAR_deploy_principal_id=$(terraform -chdir=../bootstrap/azure output -raw gh_deploy_principal_id)

# From Step 4 on: two more (CI: AZURE_GH_PLAN_PRINCIPAL, AZURE_OWNER_PRINCIPAL).
export TF_VAR_plan_principal_id=$(terraform -chdir=../bootstrap/azure output -raw gh_plan_principal_id)
export TF_VAR_owner_principal_id=$(az ad signed-in-user show --query id -o tsv)

# Any tag works: a plan never pulls the image.
terraform plan -var "api_image=ghcr.io/haleshin/cloudshop-api:dev"
```

From Step 4 on, the expected result is `Plan: 22 to add, 1 to change, 0 to destroy`: the Entra apps, Cosmos DB, Key Vault and their roles, the `random_*` values and the `time_sleep` (see `docs/step-4-features.md`, Slice 1). The 1 is `ca-cloudshop-api`. The Step 3 result was:

From Step 3 on, the expected result is `Plan: 3 to add, 1 to change, 0 to destroy`. The 3 are the Entra app, its identifier URI and its service principal. The 1 is `ca-cloudshop-api`: the new env vars and the `dev` image tag. See `docs/step-3-federation.md`, Slice 1. The Step 2 result was:

Expected: `Plan: 6 to add, 0 to change, 0 to destroy`. The six are the workspace, the environment, the diagnostic setting, the identity, the Container App and the Static Web App. `api_url` and `static_web_app_url` show as `(known after apply)`. Don't save the plan with `-out`. Afterwards, `terraform init -backend=false` puts the folder back the way CI uses it for `validate` (optional).

## Slice 5: AWS stack (`infra/aws/`)

- [x] `versions.tf`: Terraform `>= 1.11`, aws `~> 6.0`; `backend "s3" { key = "app/aws.tfstate", region = "eu-central-1", use_lockfile = true }` (bucket from `-backend-config`); provider `default_tags` with the five tags.
- [x] `main.tf`: `data "terraform_remote_state" "azure"` (azurerm, `app/azure.tfstate`, `use_azuread_auth`, `defaults = { api_url = "" }`). No `use_oidc` in the block, same as `infra/azure`: CI sets `ARM_USE_OIDC=true`, and the laptop uses the Azure CLI login.
- [x] `lambda.tf`: role `cloudshop-app-receipt` (trusted by `lambda.amazonaws.com`, with the boundary), inline policy `write-own-logs` (`CreateLogStream`/`PutLogEvents` on its own log group only), the log group (7 days), function `cloudshop-receipt` (`logging_config` points at the log group; `depends_on` the log policy).
- [x] `variables.tf`: `app_permissions_boundary_arn` (validated: the `cloudshop-app-boundary` ARN), `lambda_jar_path` (must end in `.jar`), `azure_tfstate_account`, `azure_tfstate_container`.
- [x] `outputs.tf`: `receipt_function_name`, `receipt_function_arn`.
- [x] `.terraform.lock.hcl` (aws 6.75.0).
- [x] `.tflint.hcl` (`terraform` recommended preset + aws rule set 0.50.0). Clean with tflint 0.66.0.
- [x] checkov 3.4.14: 34 passed, 0 failed, 8 skipped inline with reasons. Without the skips exactly those 8 fail: Lambda VPC, DLQ, X-Ray, env-var KMS, code signing, reserved concurrency; log group KMS and 1-year retention.
- [x] IAM check against the bootstrap: no gap (see "Checked and fine").
- [x] `terraform fmt -check`, `init -backend=false`, `validate` pass.
- [x] By hand: run a plan from your laptop (below). It should show 4 to add.

### Run a plan from your laptop (AWS)

Same idea as the Azure one: it runs with **your** rights, only reads, and takes the S3 lock file for a moment. It needs both logins, because the stack reads the Azure state.

```bash
az account show || az login                # the Azure remote state
aws sts get-caller-identity                # export AWS_PROFILE=... first if you use a named profile
(cd functions/receipt && ./mvnw verify)    # builds target/receipt.jar
export ARM_SUBSCRIPTION_ID=$(az account show --query id -o tsv)

cd infra/aws
terraform init -reconfigure \
  -backend-config="bucket=$(terraform -chdir=../bootstrap/aws output -raw tfstate_bucket)"

terraform plan \
  -var "app_permissions_boundary_arn=$(terraform -chdir=../bootstrap/aws output -raw app_permissions_boundary_arn)" \
  -var "lambda_jar_path=../../functions/receipt/target/receipt.jar" \
  -var "azure_tfstate_account=$(terraform -chdir=../bootstrap/azure output -raw tfstate_storage_account)" \
  -var "azure_tfstate_container=$(terraform -chdir=../bootstrap/azure output -raw tfstate_container)"
```

Expected: `Plan: 4 to add, 0 to change, 0 to destroy`: the role, its inline policy, the log group and the function. While the Azure stack is not applied, `API_BASE_URL` shows as `""` (the `defaults`). Don't save the plan with `-out`. Afterwards, `terraform init -backend=false` puts the folder back the way CI uses it (optional).

## Slice 6: Workflows (`.github/workflows/`)

Rules for every workflow:
- every action pinned to a full commit SHA with the version in a comment; the tool images (tflint, checkov, actionlint) pinned by digest;
- top-level `permissions: contents: read`; more only per job;
- `actions/checkout` with `persist-credentials: false`; `${{ github.event.* }}` values reach scripts only through `env:`;
- `shell: bash` by default (`-eo pipefail`), `timeout-minutes` on every job;
- `TF_IN_AUTOMATION=1`, `TF_INPUT=0`;
- every job that runs Terraform against Azure (including AWS, for the remote state) sets `ARM_USE_OIDC=true` + `ARM_CLIENT_ID/TENANT_ID/SUBSCRIPTION_ID`;
- Docker through the plain CLI.

- [x] `.checkov.yaml`: the whole repo (Terraform including the bootstrap, Dockerfile, workflows), skips `node_modules` and `.terraform`, no repo-wide skips; a comment lists where each inline skip lives.
- [x] `pr.yml` (on `pull_request` to `main`; a newer push cancels the running one):
  - `backend`: `./mvnw verify`, `docker build` (no push).
  - `lambda`: `./mvnw verify`, upload `receipt-jar`.
  - `frontend`: `npm ci`, test, build.
  - `iac`: `terraform fmt -check -recursive infra`, `init -backend=false` + `validate` for both stacks, tflint for both stacks, checkov (`.checkov.yaml`), actionlint. actionlint is this slice's test: it keeps the workflows (and, through shellcheck, their scripts) clean.
  - `plan` (needs `lambda` and `iac`; skipped for PRs from forks, which get no OIDC token; `id-token: write`, `pull-requests: write`):
    1. Azure plan with the plan identity, then the AWS login (plan role) and the AWS plan. Both use `-no-color -lock=false`, and a failure doesn't stop the comment.
    2. One PR comment, found by the hidden marker `<!-- cloudshop-plan -->` and updated on each push. It has a summary table and each plan in a `<details>`, without the refresh lines and capped at 28,000 characters per stack.
    3. The job fails if either plan failed.
  - No plan file is ever written.
- [x] `deploy.yml` (push to `main` + manual run; `concurrency: deploy-prod`, never cancelled midway):
  - `build` (`packages: write`): all three test suites, `docker login ghcr.io` with `GITHUB_TOKEN`, build and push `:${{ github.sha }}`, upload `receipt-jar` and `web-dist` (7 days, in case the approval waits).
  - `deploy` (needs `build`, `main` only, `environment: prod`, `id-token: write`):
    1. download the artifacts;
    2. Azure: `plan -out=azure.tfplan`, `apply azure.tfplan`, read `api_url`, `static_web_app_url`, `static_web_app_name`;
    3. AWS login (deploy role), then `plan -out=aws.tfplan`, `apply aws.tfplan`;
    4. write `config.json` with `jq`;
    5. `azure/login`, fetch the SWA token with `az staticwebapp secrets list`, `::add-mask::` it, and deploy the prebuilt SPA with `Azure/static-web-apps-deploy` (`skip_app_build`);
    6. smoke tests:
       - `/health` with `Origin: <SWA URL>`, up to 18 tries 10 s apart; expects `UP` and the matching `Access-Control-Allow-Origin`;
       - `<SWA URL>/config.json` points at the API;
       - `aws lambda invoke` returns `ok` with no `FunctionError`.
- [x] `oidc-smoke-test.yml`: actions pinned to SHAs.
- [x] actionlint 1.7.12: clean. checkov over the repo: 0 failed (needs B6 pasted, which it is).
- [x] CLAUDE.md → Commands: checkov with `.checkov.yaml`, actionlint.

## After slice 6 (by hand)

- [x] B6, bootstrap: the fixes and skips are already in your working tree. Run `terraform fmt -recursive infra/bootstrap`: the pasted blocks are mis-indented, and CI's `fmt -check` would fail. Then plan and apply `infra/bootstrap/aws` (expect 2 in-place updates: the deploy role's inline policy and the boundary policy) and `infra/bootstrap/azure` (expect 1 in-place update: the storage account). Stop if a plan shows anything else. If the Azure plan errors with "key based authentication is not permitted", `storage_use_azuread = true` is missing.
- [x] After the Azure re-apply, check that the state is still reachable without keys: rerun one of the laptop plans above (it uses Entra ID).
- [x] In Settings → Environments → `prod`: a required reviewer, and deployment branches limited to `main`.
- [x] Open the PR: all checks green, and one plan comment shows about 10 resources to add and nothing to destroy.
- [x] Merge. When the `build` job finishes, make the `cloudshop-api` package public (B4), then approve `prod`.
- [x] The deploy's smoke tests pass, and the SWA URL shows "API status: ok".
- [x] Add the required status checks to the `main` ruleset (B5).
- [x] Open a no-op PR (for example a docs change). The plan comment should show Azure "1 to change" (only the image tag on `ca-cloudshop-api`, see Decisions) and AWS "No changes". That proves the plan identities (including B1) and the reproducible jar. Done: PR #3, plan for 386218c showed exactly that.

## Later slices / later steps

Add here anything noticed during Step 2 that belongs to a later slice or step.

- Dependabot (or Renovate) for the pinned action SHAs and the tool image digests, so the pins get update PRs instead of going stale.
- `Azure/static-web-apps-deploy` runs a Docker image tagged `stable` that cannot be pinned. Revisit if Microsoft publishes a pinnable alternative.
