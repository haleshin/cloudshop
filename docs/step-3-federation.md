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
- **The probe has limits**: at most one call every 5 s (429 otherwise); probe objects live under `orders/probe/` and expire after 1 day; Terraform variable `api_probe_enabled` (default `true`) can turn the probe off (F4).
- **Probe files end in `.probe`, not `.json`** (`orders/probe/<id>.probe`). They stay inside the role's `orders/*` right, and the trigger's `filter_suffix = ".json"` never matches them, so a probe never starts the Lambda. **The trigger must keep that suffix filter**: without it, Step 4 would build receipts for probes. The price: the pipeline no longer tests the S3 → Lambda trigger, so it is checked once by hand (After slice 4).
- **The probe also proves least privilege**: after the write, it reads the same object back, and that read **must** be denied.
- **The role ARN and bucket name cross between the stacks by naming convention**, not through state. A `check` block in the AWS stack warns if the two sides disagree.
- **No Netty in the API**: the Azure SDK uses the JDK HttpClient and the AWS SDK its default Apache client. One HTTP stack less in the image, and a shorter cold start.
- **The API's env vars start with `APP_AWS_`, never `AWS_`**: `AWS_ROLE_ARN` would switch on the SDK's own web-identity provider, which expects a token file.

## Findings

| # | Finding | Effect | Handling |
|---|---|---|---|
| F1 | A v1 app-only token from a managed identity has `iss = https://sts.windows.net/<tenant>/`, `aud` = **the resource string that was requested**, and `sub` = `oid` = the identity's object ID (`principal_id`). | `aud` is `api://<client ID>` only if the API asks for scope `api://<client ID>/.default`. Asked with the bare GUID, `aud` is the GUID, and STS refuses the token. | The API takes the URI from `APP_AWS_AUDIENCE`, and a unit test checks the scope string. |
| F2 | The identifier URI contains the app's own client ID. | `identifier_uris` on `azuread_application` would refer to itself. | A separate `azuread_application_identifier_uri` resource (the documented pattern in azuread 3.10). |
| F3 | Before the first Step 3 deploy, the Azure state has no `aws_federation_audience` output. | The first PR plan and the laptop AWS plan can't know the real audience. | `terraform_remote_state` `defaults` uses the placeholder `api://00000000-0000-0000-0000-000000000000`, and the `check` block warns while it is in use. The deploy applies Azure first, so it always gets the real value. |
| F4 | The probe sits on the public ingress and is on in prod. | Anyone could call it to write objects. | Rate limit, 1-day expiry, and `api_probe_enabled` (see Decisions). |
| F5 | Entra apps take no key/value tags: their `tags` are behaviour flags. | The five-tag rule can't be met literally there. | The five tags go into `notes` on the app and on the service principal. |
| F6 | A new service principal can take a few minutes before managed-identity tokens for it work (AADSTS500011), and a new IAM role a few seconds. | The first probe may fail. | The smoke test retries 18 × 10 s. |

## Bootstrap check: nothing blocks the PR plan or the deploy

Each new resource, checked against `infra/bootstrap/azure/identities.tf` and `infra/bootstrap/aws/iam.tf`:

| Resource | PR plan (read-only identities) | Deploy |
|---|---|---|
| `azuread_application`, `azuread_application_identifier_uri`, `azuread_service_principal` | Graph `Application.Read.All` on the plan identity reads apps, service principals and their owners. | Graph `Application.ReadWrite.OwnedBy` on the deploy identity creates apps and service principals and manages those it owns. azuread needs Terraform's principal to own **both** the app and the service principal, so both get `owners = [var.entra_app_owner_object_id]`. |
| `ca-cloudshop-api` (new env vars) | `*/read` + `containerApps/listSecrets`, as before | Contributor |
| `aws_iam_openid_connect_provider` | `ReadOnlyAccess` (`iam:Get*/List*`) | `ManageEntraOidcProvider` (resource `oidc-provider/sts.windows.net/*`, including the tag actions) + `ListOidcProviders`. No thumbprint is passed: IAM works it out itself and checks the certificate against its own trusted CAs. |
| `aws_iam_role` `cloudshop-app-api` + inline policy | `ReadOnlyAccess` | `AppRolesOnlyWithBoundary` (`CreateRole`, `PutRolePolicy`, both only with the boundary) + `ManageAppRoles`. No `PassRole`: the role is assumed through web identity, never handed to a service. |
| Boundary vs. the role's policy | n/a | The boundary allows `s3:*` on `cloudshop-app-*` buckets and their objects, so the effective rights are exactly the inline policy. `AssumeRoleWithWebIdentity` is governed by the trust policy, not by the boundary. |
| Bucket and its sub-resources, notification | `ReadOnlyAccess` (`s3:Get*/List*`) | PowerUserAccess (`s3:*`). The name `cloudshop-app-files-<acct>` (32 characters) follows the `cloudshop-app-*` naming rule. |
| `aws_lambda_permission` | `lambda:GetPolicy` | PowerUserAccess (`lambda:*`) |
| AWS stack reads the Azure state | Storage Blob Data Contributor (unchanged) | same |
| GitHub variables | `AWS_ACCOUNT_ID`, `AWS_REGION` and `AZURE_GH_DEPLOY_PRINCIPAL` already exist | same |

Residual risk: Graph's exact behaviour is proven only by the first PR plan (reads) and the first deploy (creates). If either fails with `Authorization_RequestDenied`, stop: that is a bootstrap change.

## Versions (checked 2026-12-13)

| Thing | Version |
|---|---|
| azuread | `~> 3.0`, locked at 3.10.0 (newest 3.x, the same as the bootstrap lock) |
| azurerm / aws | unchanged: 4.81.0 / 6.75.0 (still the newest) |
| AWS SDK for Java 2.x | BOM `software.amazon.awssdk:bom` 2.60.4: `sts`, `s3` (exclude `netty-nio-client`; the default `apache5-client` stays) |
| Azure SDK for Java | BOM `com.azure:azure-sdk-bom` 1.3.10: `azure-identity` 1.19.0 (azure-core 1.61.0, msal4j 1.26.0), with `azure-core-http-netty` excluded and `azure-core-http-jdk-httpclient` 1.3.0 added |

Netty would have matched anyway (Azure wants 4.2.19, Spring Boot 4.2.0 manages 4.2.20). It is left out for the image size and the cold start, not because of a conflict.

Cost: S3 storage and requests, cents at most. The OIDC provider, the IAM role and the Entra app are free.

## Cloud resources

**Azure** (`infra/azure`). Entra objects are tenant-wide, not in `rg-cloudshop`.

| Resource | Name | Notes |
|---|---|---|
| Entra app | `cloudshop-aws-federation` | `AzureADMyOrg`, `requested_access_token_version = 1`, owner = the deploy identity, five tags in `notes`, `ignore_changes = [identifier_uris]` |
| Identifier URI | `api://<client ID>` | `azuread_application_identifier_uri` |
| Service principal | (same name) | same owner and notes. `app_role_assignment_required = false`: AWS checks `sub`, so no app role is needed |
| Container App | `ca-cloudshop-api` | 6 new env vars (below) |

**AWS** (`eu-central-1`):

| Resource | Name | Notes |
|---|---|---|
| IAM OIDC provider | `sts.windows.net/<tenant>/` | `client_id_list = [<identifier URI>]`, no thumbprint |
| IAM role | `cloudshop-app-api` | boundary. Trust: Federated = the provider, `sts:AssumeRoleWithWebIdentity`, `StringEquals` on `sts.windows.net/<tenant>/:aud` (= the URI) and `…:sub` (= the object ID of `id-cloudshop-api`). The key prefix comes from the same local as the provider URL, so the trailing slash can't drift |
| Inline policy | `orders-write-receipts-read` | `s3:PutObject` on `<bucket>/orders/*`, `s3:GetObject` on `<bucket>/receipts/*` |
| S3 bucket | `cloudshop-app-files-<acct>` | ownership BucketOwnerEnforced, all four public-access blocks, SSE AES256, TLS-only bucket policy |
| Lifecycle | (on the bucket) | `expire-probes`: `orders/probe/`, 1 day. `abort-multipart`: all objects, 1 day |
| Lambda permission | `receipt_from_s3` | principal `s3.amazonaws.com`, `source_arn` = the bucket, `source_account` |
| Bucket notification | (on the bucket) | `s3:ObjectCreated:*`, prefix `orders/`, suffix `.json` → `cloudshop-receipt`; `depends_on` the permission. The suffix is required: it is what keeps `orders/probe/*.probe` away from the Lambda |
| Check | `azure_wiring` | warns if the audience is still the placeholder, or if Azure's role ARN or bucket name differs from the ones built here |

**Container App env vars** (Spring: one `@ConfigurationProperties("app.aws")` record, plus the probe flag):

| Env | Property | Value |
|---|---|---|
| `APP_AWS_IDENTITY_CLIENT_ID` | `app.aws.identity-client-id` | client ID of `id-cloudshop-api` |
| `APP_AWS_AUDIENCE` | `app.aws.audience` | `api://<federation app client ID>` |
| `APP_AWS_ROLE_ARN` | `app.aws.role-arn` | `arn:aws:iam::<acct>:role/cloudshop-app-api` |
| `APP_AWS_REGION` | `app.aws.region` | `eu-central-1` |
| `APP_AWS_BUCKET` | `app.aws.bucket` | `cloudshop-app-files-<acct>` |
| `APP_PROBE_ENABLED` | `app.probe.enabled` | `"true"` (from `var.api_probe_enabled`) |

**New Terraform variables** (Azure stack only; the AWS stack needs none):

| Variable | Type / validation | From |
|---|---|---|
| `aws_account_id` | string, `^[0-9]{12}$` | GitHub `AWS_ACCOUNT_ID` |
| `aws_region` | string, default `eu-central-1` | GitHub `AWS_REGION` |
| `entra_app_owner_object_id` | string, a GUID | GitHub `AZURE_GH_DEPLOY_PRINCIPAL` |
| `api_probe_enabled` | bool, default `true` | the default |

**New outputs.** Azure: `aws_federation_audience`, `aws_api_role_arn`, `aws_files_bucket`. AWS: `api_role_arn`, `files_bucket_name`, `entra_oidc_provider_arn`.

## How values flow

| Value | From → to |
|---|---|
| Tenant ID | Azure state `tenant_id` (already there) → AWS: the provider URL and the condition key prefix |
| Identifier URI | Azure state `aws_federation_audience` (new) → AWS: `client_id_list` and the `aud` condition. Inside Azure: env `APP_AWS_AUDIENCE` |
| Identity object ID | Azure state `api_identity_principal_id` (already there) → AWS: the `sub` condition |
| Identity client ID | inside Azure only → env `APP_AWS_IDENTITY_CLIENT_ID` |
| Role ARN, bucket name | **Naming convention, not state.** Azure builds them from `var.aws_account_id`; AWS builds the same names from `aws_caller_identity`. The `check` block compares the two. No dependency cycle. |
| Region | GitHub `AWS_REGION` → `TF_VAR_aws_region` → env `APP_AWS_REGION`. The AWS provider stays hard-coded to `eu-central-1`. |
| App owner | GitHub `AZURE_GH_DEPLOY_PRINCIPAL` → `TF_VAR_entra_app_owner_object_id` |
| AWS credentials for the API | Never stored. Managed-identity token (from the Container Apps identity endpoint) → STS `AssumeRoleWithWebIdentity` (an unsigned call) → a 1-hour session, renewed by the SDK |

`terraform_remote_state` `defaults` grows to: `api_url = ""`, `tenant_id` and `api_identity_principal_id` (zero GUID), `aws_federation_audience` (the placeholder URI), `aws_api_role_arn = ""`, `aws_files_bucket = ""`.

---

## Before you start (by hand)

- [ ] Nothing in the bootstrap. Optional: check that `AWS_ACCOUNT_ID` and `AZURE_GH_DEPLOY_PRINCIPAL` are set in Settings → Secrets and variables → Actions → Variables.

## Slice 1: Azure stack (`infra/azure/`)

- [ ] `versions.tf`: add `azuread ~> 3.0`, and `provider "azuread" {}`. The tenant comes from `ARM_TENANT_ID`. Sign-in: CI uses OIDC through `ARM_USE_OIDC`, the laptop the Azure CLI.
- [ ] `federation.tf` (new): `azuread_application.aws_federation`, `azuread_application_identifier_uri.aws_federation`, `azuread_service_principal.aws_federation`.
  - The app sets `api { requested_access_token_version = 1 }` **explicitly**. The provider's default is also 1, but written out, nothing can switch it to v2 unnoticed. A v2 token's issuer is `https://login.microsoftonline.com/<tenant>/v2.0`, which doesn't match the OIDC provider, so STS would refuse every token.
- [ ] `api.tf`: the 6 env vars on `ca-cloudshop-api`; the identity comment says it is used from Step 3.
- [ ] `main.tf`: locals `aws_api_role_arn`, `aws_files_bucket`, and the tags note for Entra.
- [ ] `variables.tf`: `aws_account_id`, `aws_region`, `entra_app_owner_object_id`, `api_probe_enabled`.
- [ ] `outputs.tf`: `aws_federation_audience`, `aws_api_role_arn`, `aws_files_bucket`; update the `api_identity_*` descriptions.
- [ ] `.terraform.lock.hcl`: add azuread 3.10.0 (`terraform init -backend=false`).
- [ ] tflint clean; checkov with no new failures; `fmt -check`, `validate`.
- [ ] By hand: run a plan from your laptop (below). It should show **3 to add, 1 to change**.
- [ ] CLAUDE.md → Commands: point to the Step 3 laptop plan.

### Run a plan from your laptop (Azure, Step 3)

Same as in Step 2, with three more variables. It runs with **your** rights and only reads.

```bash
az account show || az login
export ARM_SUBSCRIPTION_ID=$(az account show --query id -o tsv)

cd infra/azure
terraform init -reconfigure \
  -backend-config="storage_account_name=$(terraform -chdir=../bootstrap/azure output -raw tfstate_storage_account)" \
  -backend-config="container_name=$(terraform -chdir=../bootstrap/azure output -raw tfstate_container)"

terraform plan \
  -var "api_image=ghcr.io/haleshin/cloudshop-api:dev" \
  -var "aws_account_id=$(terraform -chdir=../bootstrap/aws output -raw account_id)" \
  -var "entra_app_owner_object_id=$(terraform -chdir=../bootstrap/azure output -raw gh_deploy_principal_id)"
```

Expected: `Plan: 3 to add, 1 to change, 0 to destroy`. The 3 are the app, the identifier URI and the service principal. The 1 is `ca-cloudshop-api`: the new env vars and the `dev` image tag. Don't save the plan with `-out`.

## Slice 2: AWS stack (`infra/aws/`)

- [ ] `federation.tf` (new): `aws_iam_openid_connect_provider.entra`, `aws_iam_role.api` (`cloudshop-app-api`, with the boundary), `aws_iam_role_policy.api_files`.
- [ ] `files.tf` (new): the bucket, ownership controls, public access block, SSE, lifecycle, TLS-only policy, `aws_lambda_permission.receipt_from_s3`, `aws_s3_bucket_notification.files`. A comment on `filter_suffix = ".json"` says why it must stay (the probe files).
- [ ] `main.tf`: `data "aws_caller_identity"`; locals for the bucket, the role name and ARN, and the Entra issuer host path; the larger `defaults`; `check "azure_wiring"`.
- [ ] `outputs.tf`: `api_role_arn`, `files_bucket_name`, `entra_oidc_provider_arn`.
- [ ] `lambda.tf`: comment only. The trigger lives in `files.tf`, and the Lambda role still needs no S3 rights.
- [ ] checkov: inline skips on the bucket, each with its reason. Expected: CKV_AWS_18 (access logging, cost), CKV_AWS_144 (replication, cost), CKV_AWS_145 (KMS, cost), CKV_AWS_21 (versioning: order and receipt keys are unique and written once). Record the real count, then update the `.checkov.yaml` comment and CLAUDE.md's "Expected: 0 failed, N skipped".
- [ ] tflint clean; `fmt -check`, `validate`.
- [ ] By hand: run the Step 2 AWS laptop plan ("Run a plan from your laptop (AWS)" in `docs/step-2-walking-skeleton.md`, unchanged). It should show **11 to add**, plus a `check` warning about the placeholder audience (the Azure stack isn't applied yet, F3).

## Slice 3: Backend (`backend/`)

- [ ] `pom.xml`: import both BOMs. Add `sts` and `s3` (exclude `netty-nio-client`), and `azure-identity` (exclude `azure-core-http-netty`) + `azure-core-http-jdk-httpclient`.
- [ ] `.../aws/AwsProperties.java`: record `(identityClientId, audience, roleArn, region, bucket)`, prefix `app.aws`.
- [ ] `.../aws/WebIdentityRequestSupplier.java`: `Supplier<AssumeRoleWithWebIdentityRequest>`. It gets a token for `audience + "/.default"` from a `TokenCredential` and builds the request (role ARN, session name `cloudshop-api`).
- [ ] `.../aws/AwsConfig.java`: only when `app.aws.role-arn` is set. Beans: `ManagedIdentityCredential` (client ID), `StsClient` (region, anonymous credentials), `StsAssumeRoleWithWebIdentityCredentialsProvider` (`refreshRequest` = the supplier), `S3Client`. Without the property (laptop, tests) the app starts with no AWS beans.
- [ ] `.../probe/AwsProbeController.java`: only when `app.probe.enabled=true`. `POST /internal/probe/aws`:
  1. `PutObject` `orders/probe/<UTC time>-<8 hex>.probe` (`{"probe":true,"createdAt":"…"}`, `application/json`). The `.probe` suffix keeps the trigger (and so the Lambda) out of it.
  2. `GetObject` on the same key **must be denied** (403): the role can write orders but can't read them.
  3. Answers: 200 `{"status":"ok","bucket":…,"key":…,"readBackDenied":true}`. A failed STS or S3 call: 502 `{"status":"error","step":…,"code":…}`, with the details in the log only. A read that succeeds: 500 `{"status":"error","step":"least-privilege"}`. A second call within 5 s: 429.
- [ ] `application.yaml`: `app.probe.enabled: false`, `app.aws.region: eu-central-1`.
- [ ] Tests:
  - `WebIdentityRequestSupplierTest`: a fake `TokenCredential` is asked for `api://…/.default`, and the request carries its token, the role ARN and the session name;
  - `AwsProbeControllerTest` (`@WebMvcTest`, `@MockitoBean S3Client`): ok, 502, 500, 429;
  - `AwsProbeDisabledTest`: 404 without the flag;
  - `CloudshopApplicationTests`: the context starts without any `app.aws.*`.
- [ ] No Dockerfile change. Check that the image still starts and answers `/health` (`docker run`).
- [ ] CLAUDE.md → Commands: `curl -X POST localhost:8080/internal/probe/aws` (404 on the laptop unless the flag is set).

## Slice 4: Workflows (`.github/workflows/`)

- [ ] `pr.yml` (job `plan`) and `deploy.yml` (job `deploy`) env: `TF_VAR_aws_account_id: ${{ vars.AWS_ACCOUNT_ID }}`, `TF_VAR_aws_region: ${{ vars.AWS_REGION }}`, `TF_VAR_entra_app_owner_object_id: ${{ vars.AZURE_GH_DEPLOY_PRINCIPAL }}`.
- [ ] `deploy.yml`: also read the AWS output `files_bucket_name`. New step after the Lambda invoke, "Smoke test - API writes to S3 through federation":
  - `POST $API_URL/internal/probe/aws`, up to 18 tries 10 s apart; 429 and 5xx count as "try again";
  - passes on `status == "ok"`, `readBackDenied == true`, `bucket ==` that output, and a `key` starting with `orders/probe/` and ending in `.probe`;
  - prints each response (it holds no secrets).
- [ ] actionlint clean; checkov 0 failed.

## After slice 4 (by hand)

- [ ] Open the PR. The plan comment should show Azure **3 to add, 1 to change** and AWS **11 to add**, with the placeholder warning (F3). Nothing to destroy.
- [ ] Merge and approve `prod`. All smoke tests pass, including the probe (the first tries may fail, F6).
- [ ] Look at the chain (good for the video):
  - an `orders/probe/….probe` object in the bucket, and **no** `cloudshop-receipt` invocation for it;
  - a CloudTrail event `AssumeRoleWithWebIdentity` for `cloudshop-app-api`, session `cloudshop-api`.
- [ ] Check the trigger once, since the pipeline doesn't. Upload a small `orders/manual-test.json` to the bucket by hand (console or CLI, with your admin login). The `cloudshop-receipt` log should show `key=orders/manual-test.json`. Then delete the object, so Step 4 never sees it.
- [ ] Open a no-op PR. The plan comment should show Azure "1 to change" (the image tag only) and AWS "No changes", with no warning.

## Later slices / later steps

Add here anything noticed during Step 3 that belongs to a later slice or step.

- Step 4: the receipt Lambda needs `s3:GetObject` on `orders/*` and `s3:PutObject` on `receipts/*`.
- Step 4: the S3 trigger must keep `filter_suffix = ".json"`. Probe files live under `orders/probe/` with a `.probe` suffix, and only the suffix keeps them away from the Lambda. Real orders must therefore be written as `orders/<id>.json`.
- Step 4: without `s3:ListBucket`, `GetObject` on a missing receipt returns 403, not 404 (it matters if the API ever polls for a receipt).
- Step 5: decide whether `api_probe_enabled` stays on in the final state.
- Dependabot (from Step 2): also cover the two Maven BOMs.
