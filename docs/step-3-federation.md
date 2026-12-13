# Step 3: Federation (Azure API → AWS)

When this step is done, a merge to `main` deploys the following through the pipeline alone:

- an Entra app `cloudshop-aws-federation` that the API's managed identity gets tokens for;
- an AWS IAM OIDC provider that trusts those tokens, and a role `cloudshop-app-api` that only that identity can assume;
- a bucket `cloudshop-app-files-<account ID>`, where the API may write `orders/*` and read `receipts/*`, and nothing else;
- an S3 trigger: every `orders/*.json` starts the receipt Lambda (still a no-op);
- a smoke test, `POST /internal/probe/aws`, that proves the whole chain on every deploy.

No AWS key is stored anywhere. The API swaps an Entra token for 1-hour AWS credentials, and the SDK renews them by itself.

The work is done in four slices, one at a time. Tick each item as it is finished.

---

## Decisions

Fixed before planning:
- **Entra app** `cloudshop-aws-federation`: single tenant, v1 access tokens, identifier URI `api://<its client ID>`, a service principal. The owner is the deploy identity (GitHub variable `AZURE_GH_DEPLOY_PRINCIPAL`).
- **AWS OIDC provider** for `https://sts.windows.net/<tenant ID>/`. The trailing slash is included, because the URL must equal the token's `iss` exactly. Its only client ID is the identifier URI.
- **Role `cloudshop-app-api`** trusts the provider when `aud` = the identifier URI and `sub` = the object ID of `id-cloudshop-api`.
- **Bucket** `cloudshop-app-files-<account ID>`. The role may `s3:PutObject` on `orders/*` and `s3:GetObject` on `receipts/*`, nothing else.
- **S3 `ObjectCreated` on `orders/*.json`** triggers the receipt Lambda, which stays a no-op.
- **Backend** `POST /internal/probe/aws`, on only when `APP_PROBE_ENABLED=true`. The pipeline calls it as a smoke test.

Added during planning:
- **The identifier URI is its own resource** (`azuread_application_identifier_uri`), with `ignore_changes = [identifier_uris]` on the app. The URI contains the app's client ID, which only exists after the app is created (F2).
- **The probe has limits**: at most one call every 5 s (429 otherwise), and it always writes the same key, `orders/federation-probe.json`, overwriting it, so probe objects can't pile up. `APP_PROBE_ENABLED` is hard-coded to `"true"` in Step 3, and Step 4 removes the probe (F4).
- **The probe key matches the trigger** (`orders/` + `.json`), so every probe invokes the receipt Lambda. That is accepted: in Step 3 the Lambda is a no-op, and it means each deploy also exercises the S3 → Lambda trigger. **Step 4's Lambda must skip `orders/federation-probe.json`** until the probe is removed, or it would build a receipt for it. The trigger keeps `filter_suffix = ".json"`: only order files start the Lambda, never receipts.
- **Bucket lifecycle**: every object expires after 90 days, and incomplete multipart uploads are aborted after 1 day. No versioning (order and receipt keys are unique and written once). `force_destroy = true`, so Step 5's `terraform destroy` removes the bucket with its objects.
- **The probe also proves least privilege**: after the write, it reads the same object back, and that read **must** be denied.
- **The probe reports errors in its response**: a 502 carries the exception's class and message (and its root cause), so the deploy log shows why the chain broke. These hold identifiers (account ID, role ARN), never tokens or keys; the repo and its logs are public anyway, and Step 4 removes the probe.
- **The role ARN and bucket name cross between the stacks by naming convention**, not through state. A `check` block in the AWS stack warns if the two sides disagree.
- **No Netty in the API**: the Azure SDK uses the JDK HttpClient and the AWS SDK its default Apache client. One HTTP stack less in the image, and a shorter cold start.
- **The API's env vars start with `APP_AWS_`, never `AWS_`**: `AWS_ROLE_ARN` would switch on the SDK's own web-identity provider, which expects a token file. The identity's client ID is the exception: it uses `AZURE_CLIENT_ID`, the Azure SDK's standard name, bound to `app.azure.client-id`. It is not an `AWS_` name, so it can't switch on the AWS SDK's web-identity provider, and it isn't AWS config: Step 4's Cosmos client uses the same identity.

## Findings

| # | Finding | Effect | Handling |
|---|---|---|---|
| F1 | A v1 app-only token from a managed identity has `iss = https://sts.windows.net/<tenant>/`, `aud` = **the resource string that was requested**, and `sub` = `oid` = the identity's object ID (`principal_id`). | `aud` is `api://<client ID>` only if the API asks for scope `api://<client ID>/.default`. Asked with the bare GUID, `aud` is the GUID, and STS refuses the token. | The API takes the URI from `APP_AWS_TOKEN_AUDIENCE`, and a unit test checks the scope string. |
| F2 | The identifier URI contains the app's own client ID. | `identifier_uris` on `azuread_application` would refer to itself. | A separate `azuread_application_identifier_uri` resource (the documented pattern in azuread 3.10). |
| F3 | Before the first Step 3 deploy, the Azure state has no `aws_federation_audience` output. | The first PR plan and the laptop AWS plan can't know the real audience. | `terraform_remote_state` `defaults` uses the placeholder `api://00000000-0000-0000-0000-000000000000`, and the `check` block warns while it is in use. The deploy applies Azure first, so it always gets the real value. |
| F4 | The probe sits on the public ingress and is on in prod. | Anyone could call it to write objects. | Rate limit, a single overwritten key (see Decisions). Error bodies name the exception, never a token. Step 4 removes the probe. |
| F5 | Entra apps take no key/value tags: their `tags` are behaviour flags. | The five-tag rule can't be met literally there. | The five tags go into `notes` on the app and on the service principal. |
| F6 | A new service principal can take a few minutes before managed-identity tokens for it work (AADSTS500011), and a new IAM role a few seconds. | The first probe may fail. | The smoke test retries 12 × 10 s. |

## Bootstrap check: nothing blocks the PR plan or the deploy

Each new resource, checked against `infra/bootstrap/azure/identities.tf` and `infra/bootstrap/aws/iam.tf`:

| Resource | PR plan (read-only identities) | Deploy |
|---|---|---|
| `azuread_application`, `azuread_application_identifier_uri`, `azuread_service_principal` | Graph `Application.Read.All` on the plan identity reads apps, service principals and their owners. | Graph `Application.ReadWrite.OwnedBy` on the deploy identity creates apps and service principals and manages those it owns. azuread needs Terraform's principal to own **both** the app and the service principal, so both get `owners = [var.deploy_principal_id]`. |
| `ca-cloudshop-api` (new env vars) | `*/read` + `containerApps/listSecrets`, as before | Contributor |
| `aws_iam_openid_connect_provider` | `ReadOnlyAccess` (`iam:Get*/List*`) | `ManageEntraOidcProvider` (resource `oidc-provider/sts.windows.net/*`, including the tag actions) + `ListOidcProviders`. No thumbprint is passed: IAM works it out itself and checks the certificate against its own trusted CAs. |
| `aws_iam_role` `cloudshop-app-api` + inline policy | `ReadOnlyAccess` | `AppRolesOnlyWithBoundary` (`CreateRole`, `PutRolePolicy`, both only with the boundary) + `ManageAppRoles`. No `PassRole`: the role is assumed through web identity, never handed to a service. |
| Boundary vs. the role's policy | n/a | The boundary allows `s3:*` on `cloudshop-app-*` buckets and their objects, so the effective rights are exactly the inline policy. `AssumeRoleWithWebIdentity` is governed by the trust policy, not by the boundary. |
| Bucket and its sub-resources, notification | `ReadOnlyAccess` (`s3:Get*/List*`) | PowerUserAccess (`s3:*`). The name `cloudshop-app-files-<acct>` (32 characters) follows the `cloudshop-app-*` naming rule. |
| `aws_lambda_permission` | `lambda:GetPolicy` | PowerUserAccess (`lambda:*`) |
| AWS stack reads the Azure state | Storage Blob Data Contributor (unchanged) | same |
| GitHub variables | `AWS_ACCOUNT_ID` and `AZURE_GH_DEPLOY_PRINCIPAL` already exist | same |

Residual risk: Graph's exact behaviour is proven only by the first PR plan (reads) and the first deploy (creates). If either fails with `Authorization_RequestDenied`, stop: that is a bootstrap change.

## Versions (checked 2026-12-13)

| Thing | Version |
|---|---|
| azuread | `~> 3.0`, locked at 3.10.0 (newest 3.x, the same as the bootstrap lock) |
| azurerm / aws | unchanged: 4.81.0 / 6.75.0 (still the newest) |
| AWS SDK for Java 2.x | BOM `software.amazon.awssdk:bom` 2.60.4: `sts`, `s3` (exclude `netty-nio-client`; the default `apache5-client` stays) |
| Azure SDK for Java | BOM `com.azure:azure-sdk-bom` 1.3.10: `azure-identity` 1.19.0 (azure-core 1.61.0, msal4j 1.26.0), with `azure-core-http-netty` excluded and `azure-core-http-jdk-httpclient` 1.3.0 added. Newer standalone releases exist (identity 1.19.1, jdk-httpclient 1.4.0); the BOM's tested set wins. azure-core brings Jackson 2 (`com.fasterxml`), next to Spring Boot's Jackson 3 (`tools.jackson`): different packages, no clash |

Netty would have matched anyway (Azure wants 4.2.19, Spring Boot 4.2.0 manages 4.2.20). It is left out for the image size and the cold start, not because of a conflict.

Cost: S3 storage and requests, cents at most. The OIDC provider, the IAM role and the Entra app are free.

## Cloud resources

**Azure** (`infra/azure`). Entra objects are tenant-wide, not in `rg-cloudshop`.

| Resource | Name | Notes |
|---|---|---|
| Entra app | `cloudshop-aws-federation` | `AzureADMyOrg`, `requested_access_token_version = 1`, owner = the deploy identity, five tags in `notes`, `ignore_changes = [identifier_uris]` |
| Identifier URI | `api://<client ID>` | `azuread_application_identifier_uri` |
| Service principal | (same name) | same owner and notes. `app_role_assignment_required = false`: AWS checks `sub`, so no app role is needed |
| Container App | `ca-cloudshop-api` | 5 new env vars (below) |

**AWS** (`eu-central-1`):

| Resource | Name | Notes |
|---|---|---|
| IAM OIDC provider | `sts.windows.net/<tenant>/` | `client_id_list = [<identifier URI>]`, no thumbprint |
| IAM role | `cloudshop-app-api` | boundary. Trust: Federated = the provider, `sts:AssumeRoleWithWebIdentity`, `StringEquals` on `sts.windows.net/<tenant>/:aud` (= the URI) and `…:sub` (= the object ID of `id-cloudshop-api`). The key prefix is the part of the provider's ARN after `oidc-provider/`, so it always matches the provider IAM actually created, trailing slash included |
| Inline policy | `orders-write-receipts-read` | `s3:PutObject` on `<bucket>/orders/*`, `s3:GetObject` on `<bucket>/receipts/*` |
| S3 bucket | `cloudshop-app-files-<acct>` | ownership BucketOwnerEnforced, all four public-access blocks, SSE AES256, TLS-only bucket policy |
| Lifecycle | (on the bucket) | `expire-objects`: all objects, 90 days. `abort-incomplete-uploads`: 1 day |
| Lambda permission | `receipt_from_s3` | principal `s3.amazonaws.com`, `source_arn` = the bucket, `source_account` |
| Bucket notification | (on the bucket) | `s3:ObjectCreated:*`, prefix `orders/`, suffix `.json` → `cloudshop-receipt`; `depends_on` the permission. The suffix limits the trigger to order files. The probe's key `orders/federation-probe.json` matches too, so each probe invokes the Lambda |
| Check | `azure_wiring` | warns if the audience is still the placeholder, or if Azure's role ARN or bucket name differs from the ones built here |

**Container App env vars** (Spring: an `@ConfigurationProperties("app.azure")` record for the identity, one `@ConfigurationProperties("app.aws")` record, plus the probe flag):

| Env | Property | Value |
|---|---|---|
| `AZURE_CLIENT_ID` | `app.azure.client-id` (`application.yaml`: `${AZURE_CLIENT_ID:}`) | client ID of `id-cloudshop-api` |
| `APP_AWS_TOKEN_AUDIENCE` | `app.aws.token-audience` | `api://<federation app client ID>` |
| `APP_AWS_ROLE_ARN` | `app.aws.role-arn` | `arn:aws:iam::<acct>:role/cloudshop-app-api` |
| `APP_AWS_BUCKET` | `app.aws.bucket` | `cloudshop-app-files-<acct>` |
| `APP_PROBE_ENABLED` | `app.probe.enabled` | `"true"`, hard-coded (Step 3 only; Step 4 removes the probe) |

No region env var: `app.aws.region` is `eu-central-1` in `application.yaml`.

**New Terraform variables** (Azure stack only; the AWS stack needs none):

| Variable | Type / validation | From |
|---|---|---|
| `aws_account_id` | string, `^[0-9]{12}$` | GitHub `AWS_ACCOUNT_ID` |
| `deploy_principal_id` | string, a GUID (object ID of `id-cloudshop-gh-deploy`) | GitHub `AZURE_GH_DEPLOY_PRINCIPAL` |

**New outputs.** Azure: `aws_federation_audience`, `aws_api_role_arn`, `aws_files_bucket`. AWS: `api_role_arn`, `files_bucket`, `entra_oidc_provider_arn`.

## How values flow

| Value | From → to |
|---|---|
| Tenant ID | Azure state `tenant_id` (already there) → AWS: the provider URL and the condition key prefix |
| Identifier URI | Azure state `aws_federation_audience` (new) → AWS: `client_id_list` and the `aud` condition. Inside Azure: env `APP_AWS_TOKEN_AUDIENCE` |
| Identity object ID | Azure state `api_identity_principal_id` (already there) → AWS: the `sub` condition |
| Identity client ID | inside Azure only → env `AZURE_CLIENT_ID` → `app.azure.client-id` (Step 4's Cosmos client reuses it) |
| Role ARN, bucket name | **Naming convention, not state.** Azure builds them from `var.aws_account_id`; AWS builds the same names from `aws_caller_identity`. The `check` block compares the two. No dependency cycle. |
| Region | Fixed `eu-central-1`: hard-coded in the AWS provider, and `app.aws.region` in `application.yaml`. No Terraform variable, no env var. |
| App owner | GitHub `AZURE_GH_DEPLOY_PRINCIPAL` → `TF_VAR_deploy_principal_id` |
| AWS credentials for the API | Never stored. Managed-identity token (from the Container Apps identity endpoint) → STS `AssumeRoleWithWebIdentity` (an unsigned call) → a 1-hour session, renewed by the SDK |

`terraform_remote_state` `defaults` grows to: `api_url = ""`, `tenant_id` and `api_identity_principal_id` (zero GUID), `aws_federation_audience` (the placeholder URI), `aws_api_role_arn = ""`, `aws_files_bucket = ""`.

---

## Before you start (by hand)

- [x] Nothing in the bootstrap. Optional: check that `AWS_ACCOUNT_ID` and `AZURE_GH_DEPLOY_PRINCIPAL` are set in Settings → Secrets and variables → Actions → Variables.

## Slice 1: Azure stack (`infra/azure/`)

- [x] `versions.tf`: add `azuread ~> 3.0`, and an empty `provider "azuread" {}`. It signs in from the same `ARM_*` environment variables as azurerm: CI uses OIDC through `ARM_USE_OIDC`, the laptop the Azure CLI.
- [x] `aws-federation.tf` (new), opening with a comment: this app is only an audience, nothing signs in to it, and a token for it is useless anywhere but AWS STS.
  - `azuread_application.aws_federation`: display name `cloudshop-aws-federation`, `sign_in_audience = "AzureADMyOrg"`, `owners = [var.deploy_principal_id]`, the five tags in `notes` (F5), `lifecycle { ignore_changes = [identifier_uris] }`.
  - The app sets `api { requested_access_token_version = 1 }` **explicitly**. The provider's default is also 1, but written out, nothing can switch it to v2 unnoticed. A v2 token's issuer is `https://login.microsoftonline.com/<tenant>/v2.0`, which doesn't match the OIDC provider, so STS would refuse every token.
  - `azuread_service_principal.aws_federation`: same owners and notes, `app_role_assignment_required = false`.
  - `azuread_application_identifier_uri.aws_federation`: `api://<client ID>`, `depends_on` the service principal (a first apply can fail without it).
- [x] `variables.tf`: `deploy_principal_id` (object ID of `id-cloudshop-gh-deploy`, a GUID) and `aws_account_id` (12 digits).
- [x] `main.tf`: locals `aws_api_role_arn` (`arn:aws:iam::<acct>:role/cloudshop-app-api`) and `aws_files_bucket` (`cloudshop-app-files-<acct>`), with a comment that `infra/aws` creates both under exactly these names; and the tags note for Entra.
- [x] `api.tf`: the 5 env vars on `ca-cloudshop-api` (`AZURE_CLIENT_ID`, `APP_AWS_ROLE_ARN`, `APP_AWS_BUCKET`, `APP_AWS_TOKEN_AUDIENCE`, `APP_PROBE_ENABLED = "true"` with the comment "Step 3 only; Step 4 removes the probe"); the identity comment says it is used for the federation to AWS.
- [x] `outputs.tf`: `aws_federation_audience`, `aws_api_role_arn`, `aws_files_bucket`; update the `api_identity_*` descriptions.
- [x] `.terraform.lock.hcl`: add azuread 3.10.0 (`terraform init -backend=false`).
- [x] `docs/step-2-walking-skeleton.md`, "Run a plan from your laptop": the two new `TF_VAR_` values (`TF_VAR_aws_account_id`, `TF_VAR_deploy_principal_id`).
- [x] tflint clean; checkov with no new failures; `fmt -check`, `validate`. Done: tflint 0.66.0 clean; checkov 0 failed, 19 skipped (unchanged); azuread locked at 3.10.0.
- [x] By hand: run the Azure laptop plan ("Run a plan from your laptop" in `docs/step-2-walking-skeleton.md`, with the two `TF_VAR_` exports). Expected: `Plan: 3 to add, 1 to change, 0 to destroy`. The 3 are the app, the identifier URI and the service principal. The 1 is `ca-cloudshop-api`: the new env vars and the `dev` image tag.

## Slice 2: AWS stack (`infra/aws/`)

- [x] `federation.tf` (new): `aws_iam_openid_connect_provider.entra`, `aws_iam_role.api` (`cloudshop-app-api`, with the boundary), `aws_iam_role_policy.api_files`.
  - The provider sets no `thumbprint_list`: IAM works it out itself and checks the certificate against its own trusted CAs.
  - The trust policy's condition key prefix (`sts.windows.net/<tenant>/`) is taken from the provider's ARN (the part after `oidc-provider/`), not rebuilt from a string.
- [x] `storage.tf` (new): the bucket, ownership controls, public access block, SSE, lifecycle, TLS-only policy, `aws_lambda_permission.receipt_from_s3`, `aws_s3_bucket_notification.files`. A comment on `filter_suffix = ".json"` says why it stays, and that the probe's `.json` key also triggers. Lifecycle: `expire-objects` (90 days) and `abort-incomplete-uploads` (1 day); `force_destroy = true`.
- [x] `main.tf`: `data "aws_caller_identity"`; locals for the bucket, the role name and ARN, and the Entra issuer URL; `check "azure_wiring"`. The remote-state `defaults` grow to: `api_url = ""`, `tenant_id` and `api_identity_principal_id` (zero GUID), `aws_federation_audience` (the placeholder URI), `aws_api_role_arn = ""`, `aws_files_bucket = ""`.
- [x] `outputs.tf`: `api_role_arn`, `files_bucket`, `entra_oidc_provider_arn`.
- [x] `lambda.tf`: comment only. The trigger lives in `storage.tf`, and the Lambda role still needs no S3 rights.
- [x] checkov: inline skips on the bucket, each with its reason. Expected: CKV_AWS_18 (access logging, cost), CKV_AWS_144 (replication, cost), CKV_AWS_145 (KMS, cost), CKV_AWS_21 (versioning: order and receipt keys are unique and written once). Done: those 4, inline on `aws_s3_bucket.files`; repo-wide checkov 0 failed, 23 skipped (was 19). `.checkov.yaml` comment and CLAUDE.md updated.
- [x] tflint clean; `fmt -check`, `validate`. Done: tflint 0.66.0 (aws rule set 0.50.0) clean.
- [x] By hand: run the Step 2 AWS laptop plan ("Run a plan from your laptop (AWS)" in `docs/step-2-walking-skeleton.md`, unchanged). It should show **11 to add**, plus a `check` warning about the placeholder audience (the Azure stack isn't applied yet, F3).

## Slice 3: Backend (`backend/`)

Package `io.github.haleshin.cloudshop`.

- [x] `pom.xml`: both BOMs imported. `sts` and `s3` (each excluding `netty-nio-client`), `azure-identity` (excluding `azure-core-http-netty`) + `azure-core-http-jdk-httpclient`. `dependency:tree`: no Netty.
- [x] `application.yaml`: `app.aws.region: eu-central-1`, `app.azure.client-id: ${AZURE_CLIENT_ID:}`, `app.probe.enabled: false`. `role-arn`, `bucket` and `token-audience` come only from the `APP_AWS_*` env vars. `@ConfigurationPropertiesScan` on the application class.
- [x] `azure/AzureProperties.java`: record `(clientId)`, prefix `app.azure`. The API's managed identity, not AWS config: Step 4's Cosmos client uses it too.
- [x] `aws/AwsProperties.java`: record `(region, roleArn, bucket, tokenAudience)`, prefix `app.aws`.
- [x] `aws/ConditionalOnAwsRole.java`: beans exist only when `app.aws.role-arn` is set and not blank. No role ARN (laptop, tests): no AWS beans at all.
- [x] `aws/WebIdentityRequestSupplier.java`: on every refresh, a fresh Entra token for `<tokenAudience>/.default`, then the request with the role ARN, session `cloudshop-api` and 3600 s. Never logs the token. In SDK 2.60.4 the builder's `refreshRequest(Supplier<AssumeRoleWithWebIdentityRequest>)` takes it as is.
- [x] `aws/AwsConfig.java`: `ManagedIdentityCredential` (client ID from `AzureProperties`); `webIdentityStsClient` (anonymous credentials, because AssumeRoleWithWebIdentity is unsigned; `autowireCandidate = false`, so nothing else can inject it); `StsAssumeRoleWithWebIdentityCredentialsProvider`; `S3Client` and a federated `StsClient`. Fails at startup if the bucket, audience or client ID is blank. Credentials are lazy, so startup makes no cloud call.
- [x] `aws/CredentialsRefreshLogger.java`: an SDK interceptor on the swap's STS client. On each refresh it logs the assumed role and the expiry, nothing else.
- [x] `files/S3FileStore.java`: `putJson(key, bytes)`, `Content-Type: application/json`, returns the ETag. Step 4 adds presigning.
- [x] `probe/AwsProbeController.java`: only when `app.probe.enabled=true`. `POST /internal/probe/aws`:
  1. A second call within 5 s gets 429 before any cloud call.
  2. `sts:GetCallerIdentity` with the federated credentials gives `assumedRole`.
  3. `PutObject` `orders/federation-probe.json` (`{"probe":"federation","at":"<ISO instant>"}`), overwriting the previous probe. The key matches the trigger, so the (no-op) Lambda runs for it.
  4. `GetObject` on the same key **must be denied** (403): the role can write orders but can't read them.
  5. Answers: 200 `{"status":"ok","assumedRole","bucket","key","etag","readBackDenied":true}`. Any Azure or AWS error: 502 `{"status":"error","error":<class>,"message":…,"cause":"<root class>: <message>"}` (the cause only if there is one). A read that succeeds: 500 `{"status":"error","error":"LeastPrivilegeViolation",…}`. Too soon: 429 `{"status":"error","error":"TooManyRequests",…}`.
- [x] Tests (16, none calls Azure or AWS):
  - `WebIdentityRequestSupplierTest`: a fake `TokenCredential` is asked for `api://…/.default` (F1); the request carries its token, the role ARN, `cloudshop-api` and 3600; each refresh gets a new token;
  - `AwsConfigTest`: with dummy values the federated beans start (only the federated `StsClient` can be injected); a blank role ARN creates nothing; a missing bucket fails at startup;
  - `AwsProbeControllerTest` (`@WebMvcTest`, `@MockitoBean` `StsClient` and `S3Client`, a hand-moved clock): 200 (and the put's key, bucket, content type and body), 502 from STS with its cause, 502 from a denied put, 500, 429;
  - `AwsProbeDisabledTest`: 404 without the flag;
  - `CloudshopApplicationTests`: the full context starts without any `app.aws.*` and has no Azure or AWS bean.
- [x] No Dockerfile change. The image builds; with no env vars `/health` is UP and the probe is 404. With dummy `APP_AWS_*`/`AZURE_CLIENT_ID` and the flag on, `/health` is UP at once and the probe answers 502 `ClientAuthenticationException` (cause `ConnectException`: there is no managed-identity endpoint on a laptop; the SDK retries IMDS for about 85 s first).
- [x] checkov: 0 failed, 23 skipped (unchanged).
- [x] CLAUDE.md → Commands: the probe and the AWS env vars.

## Slice 4: Workflows (`.github/workflows/`)

- [x] `pr.yml` (job `plan`) and `deploy.yml` (job `deploy`) env: `TF_VAR_aws_account_id: ${{ vars.AWS_ACCOUNT_ID }}`, `TF_VAR_deploy_principal_id: ${{ vars.AZURE_GH_DEPLOY_PRINCIPAL }}`.
- [x] `deploy.yml`: a new step right after "Smoke test - API /health and CORS", named "Smoke test - Azure to AWS federation":
  - records the start time (ms, for CloudWatch);
  - `POST $API_URL/internal/probe/aws`, up to 12 tries 10 s apart (`--max-time 30` each). It prints each HTTP code and body; they hold no secrets;
  - passes when `.assumedRole` contains `:assumed-role/cloudshop-app-api/` and `.etag` is set. Only a 200 carries both, so this also means `status == "ok"` and a denied read-back. Fails after 12 tries; a 500 `LeastPrivilegeViolation` fails at once (retrying won't fix the role's policy);
  - then searches the receipt Lambda's log group (`/aws/lambda/<function name>`) with `aws logs filter-log-events` for `orders/federation-probe.json` since the start time, for up to 2 minutes. If no line shows up, or the call errors, it prints a `::warning::` and does not fail.
- [x] actionlint clean; checkov 0 failed. Done: actionlint 1.7.12 found nothing; checkov 0 failed, 23 skipped (unchanged); `terraform fmt` clean. The jq check was dry-run on sample 200, 429, 500 and 502 bodies, a wrong role and non-JSON input: only the 200 passes, and only the 500 triggers the fail-fast check.

## After slice 4 (by hand)

- [x] Open the PR. The plan comment should show Azure **3 to add, 1 to change** and AWS **11 to add**, with the placeholder warning (F3). Nothing to destroy. Done: PR #4, all 5 checks green; the plan comment shows exactly that, with the `azure_wiring` placeholder warning.
- [x] Merge and approve `prod`. All smoke tests pass, including the probe (the first tries may fail, F6). Done: deploy run 49048414213 green; applies 3 added, 1 changed (Azure) and 11 added (AWS), 0 destroyed; the probe passed on try 1.
- [x] Look at the chain (good for the video). Done: the object is there (ETag = the probe's, SSE AES256, expiry set by `expire-objects`); two `cloudshop-receipt` lines with `key=orders/federation-probe.json`, one per probe (01:06:32Z, 01:09:50Z); CloudTrail `AssumeRoleWithWebIdentity` at 01:06:28Z for `cloudshop-app-api`, session `cloudshop-api`, user = the `sub` in the trust policy.
  - the object `orders/federation-probe.json` in the bucket, **and** a `cloudshop-receipt` log line with `key=orders/federation-probe.json` (the probe also proves the S3 → Lambda trigger). The deploy log's federation step already prints that line, or a warning if it didn't show within 2 minutes;
  - a CloudTrail event `AssumeRoleWithWebIdentity` for `cloudshop-app-api`, session `cloudshop-api`.
- [x] Open a no-op PR. The plan comment should show Azure "1 to change" (the image tag only) and AWS "No changes", with no warning.

## Later slices / later steps

Add here anything noticed during Step 3 that belongs to a later slice or step.

- Step 4: the receipt Lambda needs `s3:GetObject` on `orders/*` and `s3:PutObject` on `receipts/*`.
- Step 4: the S3 trigger must keep `filter_suffix = ".json"`; real orders are written as `orders/<id>.json`. While the probe exists, the Lambda must skip `orders/federation-probe.json`. When the probe is removed, delete that object (or let it expire after 90 days).
- Step 4: every object expires after 90 days, receipts included. An old order's receipt is then gone (the API gets 403, see the `s3:ListBucket` note).
- Step 4: without `s3:ListBucket`, `GetObject` on a missing receipt returns 403, not 404 (it matters if the API ever polls for a receipt).
- Step 4: remove the probe (the endpoint, `APP_PROBE_ENABLED`, the smoke-test step).
- Dependabot (from Step 2): also cover the two Maven BOMs.
