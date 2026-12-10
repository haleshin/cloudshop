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

## Bootstrap findings

| # | Finding | Blocks | What to do |
|---|---|---|---|
| B1 | On every refresh, `azurerm_static_web_app` calls `Microsoft.Web/staticSites/listAppSettings/action`. The `terraform_plan` role only has `listSecrets`. | Every PR plan after the first deploy (`AuthorizationFailed`) | By hand: in `infra/bootstrap/azure/identities.tf`, add `"Microsoft.Web/staticSites/listAppSettings/action"` to `azurerm_role_definition.terraform_plan` and re-apply. Do it before the first merge. |
| B2 | When the Container Apps environment is linked to Log Analytics directly, its refresh lists workspaces at subscription scope. | Clean plans | Avoided by the Azure Monitor route (see Decisions). No bootstrap change. |
| B3 | The azurerm backend with `use_azuread_auth = true` uses only the blob data plane. The plan identity has no rights on `rg-cloudshop-mgmt`. | Nothing, if handled | Don't pass `resource_group_name` to the backend. |
| B4 | A first push to GHCR from a user account creates a **private** package, and Container Apps can't pull it without credentials. | The first deploy | One-time, by hand: after the first `image` job, set the `cloudshop-api` package to Public, then approve `prod`. |
| B5 | Required status checks can only be added once `pr.yml` exists. | Nothing | By hand, after slice 6: add `backend`, `lambda`, `frontend`, `iac`, `plan` to the `main` ruleset. |

Checked and fine:
- the plan role's `*/read`, `containerApps/listSecrets` and Log Analytics `sharedKeys`;
- AWS `ReadOnlyAccess` for the Lambda, log group and role;
- the `*.tflock` lock-file rule;
- the deploy role creating `cloudshop-app-receipt` with the boundary and passing it only to Lambda;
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
| GitHub Actions | pinned to full commit SHAs in slice 6 |

## Cloud resources

**Azure.** Everything goes in the existing `rg-cloudshop` (read with a data source), `germanywestcentral`. The one exception is Static Web Apps, in `eastus2`.

| Resource | Name | Notes |
|---|---|---|
| Log Analytics workspace | `log-cloudshop` | PerGB2018, 30-day retention, `daily_quota_gb = 0.1` |
| Container Apps environment | `cae-cloudshop` | Consumption, no VNet, `logs_destination = "azure-monitor"` |
| Diagnostic setting | `diag-cae-cloudshop` | environment → `log-cloudshop`: console and system logs |
| Container App | `ca-cloudshop-api` | `ghcr.io/haleshin/cloudshop-api:<sha>`, external ingress on 8080, 0.5 vCPU / 1 GiB, min 0 / max 1, probes on `/health`, env `APP_CORS_ALLOWED_ORIGINS` |
| Static Web App | `stapp-cloudshop` | Free tier, `eastus2` |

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
| Image tag | The `image` job pushes `ghcr.io/haleshin/cloudshop-api:${{ github.sha }}`, and the `deploy` job passes it as `-var api_image=...`. PR plans use the PR head SHA; that image is planned only, never pushed. |
| Lambda jar | The `lambda` job builds `functions/receipt/target/receipt.jar` (reproducible: fixed `project.build.outputTimestamp`) and uploads it as the `receipt-jar` artifact. The plan and deploy jobs download it and pass `-var receipt_jar_path=...`. Terraform uses `filename` + `source_code_hash`. |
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

- [ ] `ng new` (Angular 22.3): project `frontend`, plain CSS, no SSR, standalone, Vitest. Lock file committed.
- [ ] `src/app/app-config.ts`: `provideAppInitializer` loads `/config.json` (`{ "apiBaseUrl": "..." }`) before the app starts.
- [ ] `src/app/app.ts` / `app.html` / `app.css`: a "Cloudshop" heading and "API: UP / unreachable" from `GET {apiBaseUrl}/health`.
- [ ] `public/config.json`: `http://localhost:8080` for local dev. The pipeline overwrites it in `dist`.
- [ ] `public/staticwebapp.config.json`: navigation fallback to `index.html`; `Cache-Control: no-store` on `/config.json`.
- [ ] Test `src/app/app.spec.ts` (HttpTestingController): the heading renders, and a mocked `/health` shows "UP".
- [ ] CLAUDE.md → Commands: `npm ci`, `npx ng test --watch=false`, `npx ng build` → `dist/frontend/browser`.

## Slice 4: Azure stack (`infra/azure/`)

- [ ] `versions.tf`:
  - Terraform `>= 1.11`, azurerm `~> 4.0`;
  - `backend "azurerm" { key = "app/azure.tfstate", use_azuread_auth = true, use_oidc = true }`;
  - provider `resource_provider_registrations = "none"`.
- [ ] `main.tf`: `data "azurerm_resource_group" "app"`, `local.tags`.
- [ ] `api.tf`: `log-cloudshop`, `cae-cloudshop` (azure-monitor), `diag-cae-cloudshop`, `ca-cloudshop-api`.
- [ ] `web.tf`: `stapp-cloudshop` (Free, `eastus2`).
- [ ] `variables.tf`: `resource_group_name`, `api_image`, `static_web_app_location` (default `eastus2`).
- [ ] `outputs.tf`: `api_url`, `web_url`, `static_web_app_name`.
- [ ] `.terraform.lock.hcl` (azurerm 4.81.0).
- [ ] `.tflint.hcl` (azurerm rule set 0.33.0).
- [ ] Every checkov skip is inline with a one-line reason.
- [ ] `terraform fmt -check`, `init -backend=false`, `validate` pass.

## Slice 5: AWS stack (`infra/aws/`)

- [ ] `versions.tf`: aws `~> 6.0`; `backend "s3" { key = "app/aws.tfstate", region = "eu-central-1", use_lockfile = true }`; provider `default_tags`.
- [ ] `main.tf`: `data "terraform_remote_state" "azure"` (azurerm, `app/azure.tfstate`, `use_azuread_auth`, `use_oidc`, `defaults = { api_url = "" }`).
- [ ] `lambda.tf`: role `cloudshop-app-receipt` with the boundary, an inline log policy scoped to the log group, the log group (7 days), function `cloudshop-receipt`.
- [ ] `variables.tf`: `app_boundary_arn`, `receipt_jar_path`, `azure_tfstate_account`, `azure_tfstate_container`.
- [ ] `outputs.tf`: `receipt_function_name`, `receipt_function_arn`.
- [ ] `.terraform.lock.hcl` (aws 6.75.0).
- [ ] `.tflint.hcl` (aws rule set 0.50.0).
- [ ] Inline checkov skips with reasons (no VPC, DLQ, X-Ray, KMS, code signing or reserved concurrency, by the cost rule or because the function is a no-op).
- [ ] `terraform fmt -check`, `init -backend=false`, `validate` pass.

## Slice 6: Workflows (`.github/workflows/`)

Rules for every workflow:
- every action pinned to a full SHA with the version in a comment;
- top-level `permissions: contents: read`;
- `TF_IN_AUTOMATION=1`, `TF_INPUT=0`;
- Docker through the plain CLI.

- [ ] `pr.yml` (on `pull_request` to `main`):
  - `backend`: `./mvnw verify`, `docker build` (no push).
  - `lambda`: `./mvnw verify`, upload `receipt-jar`.
  - `frontend`: `npm ci`, test, build.
  - `iac`: `terraform fmt -check -recursive infra`, `init -backend=false` + `validate` for both stacks, tflint, checkov (terraform, Dockerfile, workflows).
  - `plan` (needs `lambda` and `iac`; `id-token: write` and `pull-requests: write`; concurrency per PR):
    1. sign in with the plan identities;
    2. plan Azure (`-lock-timeout=5m`), then AWS;
    3. post both plans' `-no-color` text as one PR comment, found by a hidden marker and updated on each push.
  - No plan file is ever written or uploaded.
- [ ] `deploy.yml` (on push to `main`; `concurrency: deploy-prod`, no cancel):
  - `image` (`packages: write`): verify, `docker login ghcr.io` with `GITHUB_TOKEN`, build and push `:${{ github.sha }}`, output `image`.
  - `lambda`: verify and upload `receipt-jar`.
  - `frontend`: build and upload `web-dist`.
  - `deploy` (needs all three, `environment: prod`, `id-token: write`):
    1. download the artifacts;
    2. Azure: `plan -out=azure.tfplan`, then `apply azure.tfplan`, then read the outputs;
    3. AWS: `plan -out=aws.tfplan`, then `apply aws.tfplan`;
    4. write `config.json`;
    5. `azure/login`, fetch and mask the SWA token, deploy the prebuilt SPA with `Azure/static-web-apps-deploy`;
    6. smoke tests: `curl --retry` on `$API_URL/health` (expects `UP`), `curl` on the SWA URL, `aws lambda invoke cloudshop-receipt` (expects `ok`).
- [ ] `oidc-smoke-test.yml`: pin its actions to SHAs too.
- [ ] CLAUDE.md → Commands: the tflint and checkov commands used in CI.

## After slice 6 (by hand)

- [ ] Open the PR: all checks green; the plan comment shows about 10 resources to add and nothing to destroy.
- [ ] Merge. When the `image` job finishes, make the `cloudshop-api` package public (B4), then approve `prod`.
- [ ] Open the SWA URL: the page shows "API: UP".
- [ ] Add the required status checks to the `main` ruleset (B5).
- [ ] Open a no-op PR: the plan comment shows **no changes**. That proves the plan identities (including B1) and the reproducible jar.

## Later slices / later steps

Add here anything noticed during Step 2 that belongs to a later slice or step.
