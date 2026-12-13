# Cloudshop

CSE415 (Fundamentals of Cloud Computing) term project, solo, by Ozan. A deliberately small shop on two clouds. The grade is about the cloud architecture, not the app: keep features minimal and every piece explainable in a 10-minute video.

## Where we are

- Done: Step 0 (accounts, budgets), Step 1 (bootstrap stacks in `infra/bootstrap/`, GitHub OIDC smoke test), Step 2 (walking skeleton: Angular page on Static Web Apps, Spring Boot `GET /health` on Container Apps, no-op Java 21 Lambda, all deployed by the pipeline; runbook `docs/step-2-walking-skeleton.md`).
- Now: **Step 3, federation**. Done when a merge to `main` deploys, through the pipeline only: an Entra app `cloudshop-aws-federation`, an AWS OIDC provider for Entra and the role `cloudshop-app-api`, the bucket `cloudshop-app-files-<account ID>` whose `orders/*.json` uploads trigger the (still no-op) receipt Lambda, and an API that writes to that bucket with credentials from the federation (no stored keys), proven by the deploy's `POST /internal/probe/aws` smoke test. Four slices: 1 `infra/azure`, 2 `infra/aws`, 3 `backend`, 4 workflows.
- The working plan and checklist for this step: `docs/step-3-federation.md`. Tick items there as slices finish.
- Later steps (do NOT build yet): 4) products from DummyJSON, Entra sign-in, cart in Cosmos DB, checkout -> order JSON in S3 -> Lambda builds a PDF receipt -> callback to the API, GA4 events; 5) README, video, `terraform destroy`.

## Ground rules

- Never run `terraform apply`, `destroy`, `import`, `state` or `plan`. Only the pipeline changes the cloud. You may run `terraform fmt` and `terraform init -backend=false` + `terraform validate`.
- Never run `az` or `aws` commands. The laptop is signed in with admin rights; I run anything cloud-side myself.
- Don't edit `infra/bootstrap/`. It is applied by hand from my laptop. If Step 2 needs a change there (for example a missing permission for the plan identity), stop and tell me what and why.
- No secrets anywhere: not in code, config, Terraform variables, workflows, Dockerfiles, or commit messages. Don't read `*.tfvars`, `*.tfstate` or `.env` files.
- Don't commit or push unless I ask. I review and commit each slice myself.
- Ask before adding a dependency, a cloud service, or anything that could cost money.
- Work one slice at a time and stay inside it. If you notice something for a later slice, add it to the checklist instead of doing it.
- I'm learning this. After each slice, explain what you built in a few plain bullets I could say in the video.

## Layout

```
frontend/                Angular app
backend/                 Spring Boot API + Dockerfile
functions/receipt/       Java 21 Lambda
infra/bootstrap/azure/   applied by hand; state, rg-cloudshop, GitHub OIDC identities (read-only for you)
infra/bootstrap/aws/     applied by hand; state bucket, GitHub OIDC roles, app permissions boundary (read-only for you)
infra/azure/             Azure stack, state in Azure Blob
infra/aws/               AWS stack, state in S3
.github/workflows/       pr.yml, deploy.yml (+ the Step 1 oidc-smoke-test.yml)
docs/                    one runbook per step
```

## Stack and conventions

- Backend: Spring Boot (latest stable), Java 21, Maven wrapper, package `io.github.haleshin.cloudshop`. Listens on 8080.
- Lambda: Java 21, Maven wrapper, its own project in `functions/receipt/`, built as one jar with a fixed name.
- Frontend: Angular (latest stable), standalone components, plain CSS. The API base URL comes from a runtime `config.json`, so one build works everywhere.
- Container image: `ghcr.io/haleshin/cloudshop-api:<commit SHA>`, public GHCR package. No Azure Container Registry (it costs money).
- Tests: every slice adds at least one test that runs in CI.
- Keep this file current: when you add a build or test command, add it under "Commands".

## Cloud rules (enforced by the bootstrap)

- Regions: Azure `germanywestcentral`; Static Web Apps in `eastus2` (no Germany region for it); AWS `eu-central-1`.
- Azure: everything goes in the existing resource group `rg-cloudshop` (read it with a data source; never create it). The deploy identity has no rights anywhere else.
- `azurerm` provider: `resource_provider_registrations = "none"`. Pins: Terraform `>= 1.11`, `azurerm ~> 4.0`, `azuread ~> 3.0`, `aws ~> 6.0`. Not AzureRM 5.
- AWS IAM roles must be named `cloudshop-app-*` and set `permissions_boundary` to the boundary ARN (GitHub variable `AWS_APP_BOUNDARY_ARN`). Buckets `cloudshop-app-*`, secrets `cloudshop-*`. Anything else is outside the boundary or the deploy role.
- Tags on everything: `project = "cloudshop"`, `environment = "prod"`, `owner = "ozan"`, `course = "cse415"`, `managed-by = "terraform"`.
- Cost: scale to zero (Container Apps min replicas 0), short log retention, no NAT/VPN gateways, no VNets/VPCs, no Lambda in a VPC.
- The S3 trigger on `cloudshop-app-files-*` must keep `filter_prefix = "orders/"` and `filter_suffix = ".json"`. Real orders are `orders/<id>.json`. The Step 3 smoke-test probe writes the fixed key `orders/federation-probe.json` (overwritten each call), which also starts the receipt Lambda, so the Lambda must skip that key until Step 4 removes the probe.

## Terraform wiring

- `infra/azure`: `backend "azurerm"` with `use_azuread_auth = true`, values passed with `-backend-config`, key `app/azure.tfstate`.
- `infra/aws`: `backend "s3"` with `use_lockfile = true`, key `app/aws.tfstate`.
- Order: Azure applies first. The AWS stack reads Azure outputs with `terraform_remote_state` (so AWS jobs also sign in to Azure). Values the Azure stack needs from AWS (role ARN, bucket name) are fixed by naming convention and passed as plain variables. No dependency cycle.
- Pull-request plans run with read-only identities. A plan must work without write rights; if the Azure plan hits `AuthorizationFailed`, that is a bootstrap change (see Ground rules).

## GitHub Actions

- Cloud access only through OIDC. GitHub accepts exactly two subjects: `pull_request` (plan identities) and `environment:prod` (deploy identities). A job that signs in to a cloud must run in a pull request or in the `prod` environment.
- Repository variables (identifiers, not secrets): `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID`, `AZURE_CLIENT_ID_PLAN`, `AZURE_CLIENT_ID_DEPLOY`, `AZURE_APP_RESOURCE_GROUP`, `AZURE_TFSTATE_RG`, `AZURE_TFSTATE_ACCOUNT`, `AZURE_TFSTATE_CONTAINER`, `AZURE_GH_PLAN_PRINCIPAL`, `AZURE_GH_DEPLOY_PRINCIPAL`, `AWS_REGION`, `AWS_ACCOUNT_ID`, `AWS_ROLE_ARN_PLAN`, `AWS_ROLE_ARN_DEPLOY`, `AWS_TFSTATE_BUCKET`, `AWS_APP_BOUNDARY_ARN`.
- Hardening: every action pinned to a full commit SHA with the version in a comment; `permissions: contents: read` at the top, extra permissions per job only.
- `pr.yml`: tests, `terraform fmt`/`validate`/`tflint`/`checkov`, plan both stacks, post the plan text as one PR comment (updated on each push). Never upload plan files as artifacts: this repo is public and plan files contain secrets.
- `deploy.yml`: on push to `main`: build and push the image, then one job in `environment: prod` (required reviewer) runs `plan -out` and applies that exact file (Azure, then AWS), then deploys the SPA. The Static Web Apps deploy token is fetched at run time with `az staticwebapp secrets list` and masked, never stored.

## Commands

Backend (`backend/`):
- `cd backend && ./mvnw verify`: compile, run the tests, build `target/cloudshop-api-*.jar`. The wrapper downloads Maven 3.10.2 on first use (checksum-verified).
- `docker build -t cloudshop-api:dev backend`: build the image (run from the repo root).
- `docker run --rm -p 8080:8080 cloudshop-api:dev`, then `curl localhost:8080/health` → `{"status":"UP"}`. Set CORS origins with `-e APP_CORS_ALLOWED_ORIGINS=https://a.example,https://b.example`.
- AWS: without `APP_AWS_ROLE_ARN` the app has no Azure or AWS beans (laptop, tests). In the cloud it also needs `APP_AWS_BUCKET`, `APP_AWS_TOKEN_AUDIENCE` and `AZURE_CLIENT_ID`, or it fails at startup. Never name these `AWS_*` (see `docs/step-3-federation.md`).
- `curl -X POST localhost:8080/internal/probe/aws`: the Step 3 federation probe. 404 unless `APP_PROBE_ENABLED=true`. On the laptop, even with dummy `APP_AWS_*` values, it can only answer 502 (no managed identity there).

Lambda (`functions/receipt/`):
- `cd functions/receipt && ./mvnw verify`: compile, run the tests, build the shaded jar `target/receipt.jar` (handler `io.github.haleshin.cloudshop.receipt.ReceiptHandler::handleRequest`). The jar is reproducible: the same sources give the same SHA-256.

Frontend (`frontend/`, Node 24, Angular 22.3):
- `cd frontend && npm ci`: install exactly what `package-lock.json` says.
- `npx ng test --watch=false`: unit tests, headless (Vitest + jsdom, no browser needed).
- `npx ng build`: production build into `dist/frontend/browser` (includes `config.json` and `staticwebapp.config.json`).
- `npx ng serve`, then open http://localhost:4200. Start the backend container first; `public/config.json` points the page at `http://localhost:8080`.

Azure stack (`infra/azure/`):
- `terraform fmt -check -recursive infra`, then in `infra/azure`: `terraform init -backend=false && terraform validate`.
- tflint without installing it (plugins cached outside the repo): `docker run --rm -v "$PWD":/data -w /data -v ~/.cache/tflint:/plugins -e TFLINT_PLUGIN_DIR=/plugins ghcr.io/terraform-linters/tflint:v0.66.0 --init`, then the same command without `--init`.
- checkov: see "Repo-wide checks" (3.4.14 has no checks for most of these resource types, so few results here is normal).
- A real plan is run by Ozan only: "Run a plan from your laptop" in `docs/step-2-walking-skeleton.md`.

AWS stack (`infra/aws/`):
- In `infra/aws`: `terraform init -backend=false && terraform validate`.
- tflint: the same Docker command as for the Azure stack, run in `infra/aws` (aws rule set 0.50.0). checkov: see "Repo-wide checks" (12 inline skips here, each with a reason: 8 in `lambda.tf`, 4 in `storage.tf`).
- A real plan is run by Ozan only: "Run a plan from your laptop (AWS)" in `docs/step-2-walking-skeleton.md`.
- `terraform fmt -check -recursive infra` also flags the gitignored `infra/bootstrap/aws/terraform.tfvars` on the laptop; CI never sees that file.

Repo-wide checks (run from the repo root; `pr.yml` job `iac` runs the same, with the images pinned by digest):
- checkov: `docker run --rm -v "$PWD":/tf:ro -w /tf bridgecrew/checkov:3.4.14 --config-file .checkov.yaml`. Scans Terraform (both stacks and the bootstrap), the Dockerfile and the workflows. Expected: 0 failed, 23 skipped, all inline with a reason. Never add repo-wide skips to `.checkov.yaml`.
- actionlint (with shellcheck for the `run:` scripts): `docker run --rm -v "$PWD":/repo:ro -w /repo rhysd/actionlint:1.7.12 -color`. Expected: no output. It doesn't know every action's inputs (e.g. `Azure/static-web-apps-deploy`): check those against the pinned `action.yml`.
- Pin a new action: `git ls-remote https://github.com/<owner>/<repo> refs/tags/<tag> 'refs/tags/<tag>^{}'`. Use the `^{}` (peeled) commit if present, and write `@<sha> # <tag>`.

<!-- Add build/test commands here as slices create them. -->
