# Cloudshop

CSE415 (Fundamentals of Cloud Computing) term project, solo, by Ozan. A deliberately small shop on two clouds. The grade is about the cloud architecture, not the app: keep features minimal and every piece explainable in a 10-minute video.

## Where we are

- Done: Step 0 (accounts, budgets), Step 1 (bootstrap stacks in `infra/bootstrap/`, GitHub OIDC smoke test), Step 2 (walking skeleton: Angular page on Static Web Apps, Spring Boot `GET /health` on Container Apps, no-op Java 21 Lambda, all deployed by the pipeline; runbook `docs/step-2-walking-skeleton.md`), Step 3 (Entra → AWS federation: the API writes to `cloudshop-app-files-<account ID>` with no stored keys; runbook `docs/step-3-federation.md`).
- Now: **Step 4, features**. Done when a merge to `main` deploys, through the pipeline only:
  - products from DummyJSON (priced only by the API);
  - Entra sign-in: apps `cloudshop-api` and `cloudshop-web`;
  - the cart in Cosmos DB (free tier, keys off);
  - checkout → `orders/<uuid>.json` in S3 → the Lambda builds `receipts/<id>.pdf` → an HMAC-signed callback to `POST /internal/orders/{id}/receipt-ready` → a 5-minute download link;
  - GA4 events;
  - the Step 3 probe removed, and a synthetic-order smoke test in its place.

  Seven slices: 1 `infra/azure`, 2 `infra/aws`, 3 backend sign-in and products, 4 backend cart, orders and receipts, 5 `functions/receipt`, 6 frontend, 7 workflows.
- The working plan and checklist for this step: `docs/step-4-features.md`. Tick items there as slices finish.
- Later steps (do NOT build yet): 5) README, video, `terraform destroy`.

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
- The S3 trigger on `cloudshop-app-files-*` must keep `filter_prefix = "orders/"` and `filter_suffix = ".json"`. Real orders are `orders/<id>.json`. The Step 3 probe endpoint is gone (Step 4, Slice 3), but its last object `orders/federation-probe.json` stays until the 90-day lifecycle removes it, so the Lambda must skip it: it handles only `orders/<UUID>.json` (Slice 5).

## Terraform wiring

- `infra/azure`: `backend "azurerm"` with `use_azuread_auth = true`, values passed with `-backend-config`, key `app/azure.tfstate`.
- `infra/aws`: `backend "s3"` with `use_lockfile = true`, key `app/aws.tfstate`.
- Order: Azure applies first. The AWS stack reads Azure outputs with `terraform_remote_state` (so AWS jobs also sign in to Azure). Values the Azure stack needs from AWS (role ARN, bucket name) are fixed by naming convention and passed as plain variables. No dependency cycle.
- Pull-request plans run with read-only identities. A plan must work without write rights; if the Azure plan hits `AuthorizationFailed`, that is a bootstrap change (see Ground rules).

## GitHub Actions

- Cloud access only through OIDC. GitHub accepts exactly two subjects: `pull_request` (plan identities) and `environment:prod` (deploy identities). A job that signs in to a cloud must run in a pull request or in the `prod` environment.
- Repository variables (identifiers, not secrets): `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID`, `AZURE_CLIENT_ID_PLAN`, `AZURE_CLIENT_ID_DEPLOY`, `AZURE_APP_RESOURCE_GROUP`, `AZURE_TFSTATE_RG`, `AZURE_TFSTATE_ACCOUNT`, `AZURE_TFSTATE_CONTAINER`, `AZURE_GH_PLAN_PRINCIPAL`, `AZURE_GH_DEPLOY_PRINCIPAL`, `AWS_REGION`, `AWS_ACCOUNT_ID`, `AWS_ROLE_ARN_PLAN`, `AWS_ROLE_ARN_DEPLOY`, `AWS_TFSTATE_BUCKET`, `AWS_APP_BOUNDARY_ARN`; since Step 4 also `AZURE_OWNER_PRINCIPAL` (Terraform) and `GA4_MEASUREMENT_ID` (only the deploy's `config.json`).
- Hardening: every action pinned to a full commit SHA with the version in a comment; `permissions: contents: read` at the top, extra permissions per job only.
- `pr.yml`: tests, `terraform fmt`/`validate`/`tflint`/`checkov`, plan both stacks, post the plan text as one PR comment (updated on each push). Never upload plan files as artifacts: this repo is public and plan files contain secrets.
- `deploy.yml`: on push to `main`: build and push the image, then one job in `environment: prod` (required reviewer) runs `plan -out` and applies that exact file (Azure, then AWS), then deploys the SPA. The Static Web Apps deploy token is fetched at run time with `az staticwebapp secrets list` and masked, never stored.

## Commands

Backend (`backend/`):
- `cd backend && ./mvnw verify`: compile, run the tests, build `target/cloudshop-api-*.jar`. The wrapper downloads Maven 3.10.2 on first use (checksum-verified).
- `docker build -t cloudshop-api:dev backend`: build the image (run from the repo root).
- `docker run --rm -p 8080:8080 cloudshop-api:dev`, then `curl localhost:8080/health` → `{"status":"UP"}`. Set CORS origins with `-e APP_CORS_ALLOWED_ORIGINS=https://a.example,https://b.example`.
- AWS: without `APP_AWS_ROLE_ARN` the app has no AWS beans, and without `AZURE_CLIENT_ID` no Azure credential (laptop, tests). In the cloud it also needs `APP_AWS_BUCKET`, `APP_AWS_TOKEN_AUDIENCE` and `AZURE_CLIENT_ID`, or it fails at startup. Never name these `AWS_*` (see `docs/step-3-federation.md`).
- `curl localhost:8080/api/products` → 12 products `[{id,title,price,thumbnail}]`, fetched from DummyJSON on first use and cached 1 h (needs internet; 502 only if it never loaded). After a failed refresh the stale copy is served, and the next try waits 1 min (`ProductCatalog.RETRY_AFTER`).
- `curl -i localhost:8080/api/cart` (also `/api/me`, `/api/orders`) → 401 with `WWW-Authenticate: Bearer …`. A token without the `access_as_user` scope gets 403.
- Cart, orders, receipts: `GET`/`PUT /api/cart`, `POST`/`GET /api/orders`, `GET /api/orders/{id}/receipt`, and the Lambda's `POST /internal/orders/{id}/receipt-ready` (HMAC only). They exist only with `APP_COSMOS_ENDPOINT` (it also needs `AZURE_CLIENT_ID`, or startup fails; the orders need the AWS settings). Without it (laptop, tests): 404 once past Security. The Cosmos client is built on the first request, never at startup.
- `APP_RECEIPT_CALLBACK_SECRET` (property `app.receipt.callback-secret`): the callback's HMAC key, a Key Vault reference in the cloud. Unset: every callback gets 401. Never put a value in a file.
- `./mvnw dependency:tree -Dincludes=io.netty,io.projectreactor.netty,io.projectreactor`: azure-cosmos brings Netty 4.2.20 and reactor-netty 1.3.7 (`reactor-bom.version` 2025.0.7 in `pom.xml`, see F1 in `docs/step-4-features.md`).
- Sign-in: `APP_ENTRA_TENANT_ID` and `APP_ENTRA_API_CLIENT_ID` (set by `infra/azure/api.tf`). Without both (laptop, tests) every bearer token gets 401; with only one the app fails at startup. Startup never calls Entra: the signing keys load on the first token.

Lambda (`functions/receipt/`):
- `cd functions/receipt && ./mvnw verify`: compile, run the tests, build the shaded jar `target/receipt.jar` (handler `io.github.haleshin.cloudshop.receipt.ReceiptHandler::handleRequest`, about 17.5 MB). The jar is reproducible: the same sources give the same SHA-256 (`./mvnw clean verify` twice, then `sha256sum target/receipt.jar`).
- What it does: for each `orders/<UUID>.json` it writes `receipts/<id>.pdf` (PDFBox, Helvetica) and POSTs the HMAC-signed callback to `$API_BASE_URL/internal/orders/<id>/receipt-ready`. The secret comes from Secrets Manager (`RECEIPT_CALLBACK_SECRET_ARN`) and is cached per container. Any other key: `skipped key=…`. An empty event (`{}`) answers `{"status":"ok",…}` with no AWS calls and no env vars.
- One log line per order, read by the deploy's smoke test: `callback=<status> order=<id> receipt=receipts/<id>.pdf`, or `callback=error order=<id> receipt=… cause=<class>`. 2xx done; 4xx logged as an error, not retried; 5xx or a timeout (20 s) throws, so S3's async invoke retries.
- `./mvnw dependency:tree`: AWS SDK 2.60.4 (the backend's BOM) with only `url-connection-client`; no Apache or Netty client may appear.

Frontend (`frontend/`, Node 24, Angular 22.3, `@azure/msal-browser` 5.31.2):
- `cd frontend && npm ci`: install exactly what `package-lock.json` says.
- `npx ng test --watch=false`: unit tests, headless (Vitest + jsdom, no browser needed). MSAL, gtag and the API are faked (`src/testing/fakes.ts`, `HttpTestingController`); the receipt polling uses Vitest fake timers.
- `npx ng build`: production build into `dist/frontend/browser` (includes `config.json` and `staticwebapp.config.json`). Initial bundle 487 kB (budget warning at 500 kB; MSAL is most of it). The `/redirect` bridge is a 1 kB lazy chunk.
- `config.json`: `{apiBaseUrl, entra: {tenantId, clientId, apiScope}, ga4MeasurementId}`. The committed `public/config.json` has `http://localhost:8080` and empty strings: the page says "Sign-in not configured" and sends no analytics (no gtag.js at all). The deploy job writes the real file.
- `/redirect` (the SPA redirect URI) runs only MSAL's redirect bridge (`src/startup.ts`); Angular never starts there. The token goes only to `<apiBaseUrl>/api/cart` and `/api/orders[/…]` (`auth/auth.interceptor.ts`).
- `npx ng serve`, then open http://localhost:4200. Start the backend container first (its default CORS origin is `http://localhost:4200`); `public/config.json` points the page at `http://localhost:8080`. Products show; the cart needs sign-in, so it stays off locally.
- Against the cloud API from the laptop (sign-in works: `http://localhost:4200/redirect` is a registered redirect URI). The API's CORS allows only the SWA origin, so go through the dev-server proxy, and keep the values out of Git:
  1. `git update-index --skip-worktree frontend/public/config.json`, then set `"apiBaseUrl": ""` and the Entra values from the Azure outputs (`tenant_id`, `web_client_id`, `api_scope`) in it. Leave `ga4MeasurementId` empty.
  2. `cd frontend && CLOUDSHOP_API_URL=https://<api fqdn> npx ng serve --proxy-config proxy.conf.mjs`. `proxy.conf.mjs` forwards `/api` and `/health` and drops the browser's `Origin` header, so the API sees no CORS request. It holds no values.
  3. Undo: `git checkout frontend/public/config.json && git update-index --no-skip-worktree frontend/public/config.json`.

Azure stack (`infra/azure/`):
- `terraform fmt -check -recursive infra`, then in `infra/azure`: `terraform init -backend=false && terraform validate`.
- Unit tests, offline (every provider mocked): in `infra/azure`, `terraform test` (after `init -backend=false`). `tests/step4.tftest.hcl`.
- tflint without installing it (plugins cached outside the repo): `docker run --rm -v "$PWD":/data -w /data -v ~/.cache/tflint:/plugins -e TFLINT_PLUGIN_DIR=/plugins ghcr.io/terraform-linters/tflint:v0.66.0 --init`, then the same command without `--init`.
- checkov: see "Repo-wide checks" (10 inline skips here, each with a reason: 4 in `cosmos.tf`, 6 in `keyvault.tf`).
- tflint: `azurerm_resources_missing_prevent_destroy` is ignored inline on the Cosmos and Key Vault resources (Step 5 destroys everything).
- A real plan is run by Ozan only: "Run a plan from your laptop" in `docs/step-2-walking-skeleton.md`.

AWS stack (`infra/aws/`):
- In `infra/aws`: `terraform init -backend=false && terraform validate`.
- Unit tests, offline (aws mocked, the Azure remote state overridden): in `infra/aws`, `terraform test` (after `init -backend=false`). `tests/step4.tftest.hcl`; `lambda_jar_path` is the empty-zip fixture `tests/fixtures/receipt.jar` (kept in Git by a `.gitignore` exception).
- On the laptop, `infra/aws/.terraform` may hold the S3 backend from a laptop plan, and then `init -backend=false` still tries to reach S3. Prefix the init, validate and test with `TF_DATA_DIR=<some other dir>`.
- tflint: the same Docker command as for the Azure stack, run in `infra/aws` (aws rule set 0.50.0). checkov: see "Repo-wide checks" (14 inline skips here, each with a reason: 8 in `lambda.tf`, 4 in `storage.tf`, 2 in `secrets.tf`).
- A real plan is run by Ozan only: "Run a plan from your laptop (AWS)" in `docs/step-2-walking-skeleton.md`.
- `terraform fmt -check -recursive infra` also flags the gitignored `infra/bootstrap/aws/terraform.tfvars` on the laptop; CI never sees that file.

Repo-wide checks (run from the repo root; `pr.yml` job `iac` runs the same, with the images pinned by digest):
- checkov: `docker run --rm -v "$PWD":/tf:ro -w /tf bridgecrew/checkov:3.4.14 --config-file .checkov.yaml`. Scans Terraform (both stacks and the bootstrap), the Dockerfile and the workflows. Expected: 0 failed, 35 skipped, all inline with a reason. Never add repo-wide skips to `.checkov.yaml`.
- actionlint (with shellcheck for the `run:` scripts): `docker run --rm -v "$PWD":/repo:ro -w /repo rhysd/actionlint:1.7.12 -color`. Expected: no output. It doesn't know every action's inputs (e.g. `Azure/static-web-apps-deploy`): check those against the pinned `action.yml`.
- `pr.yml` job `iac` also runs `terraform test` in both stacks (after `init -backend=false`), the same unit tests as above.
- Dry-run a deploy step's script without the cloud (as done for "Smoke test - synthetic order to receipt" in Slice 7): extract its `run:` block from `deploy.yml` with `awk` into the scratchpad, put a stub `aws` (records its arguments, prints sample log lines) and a no-op `sleep` first on `PATH`, set `RUNNER_TEMP` and the step's `env:` values, and run it with `bash -eo pipefail`. Never with the real `aws`.
- Pin a new action: `git ls-remote https://github.com/<owner>/<repo> refs/tags/<tag> 'refs/tags/<tag>^{}'`. Use the `^{}` (peeled) commit if present, and write `@<sha> # <tag>`.

<!-- Add build/test commands here as slices create them. -->
