# Cloudshop

A small e-commerce site deployed across **Microsoft Azure** and **Amazon Web Services**: a product grid (data from [DummyJSON](https://dummyjson.com)), a cart sidebar, Entra ID sign-in, and PDF receipts produced by an event-driven function. CSE415 Fundamentals of Cloud Computing term project, Fall 2026.

## Summary

A signed-in user browses 12 products, keeps a cart, and checks out. The order is saved in Cosmos DB on Azure and handed to AWS as a JSON file in S3. That file starts a Lambda, which draws a PDF receipt, stores it in S3 and tells the Azure API with a signed callback. The user then downloads the receipt through a link that works for 5 minutes. The app is deliberately small. What it demonstrates is the cloud architecture around it: two clouds working together with no stored cloud keys (GitHub OIDC for the pipeline, Entra ID → AWS federation for the API), an event-driven S3 → Lambda step, an HMAC-signed call between the clouds, serverless services that scale to zero, and everything in Terraform, changed only by GitHub Actions after a manual approval.

## Architecture

```mermaid
flowchart LR
  subgraph BROWSER["Browser"]
    SPA["Angular SPA"]
  end

  subgraph GH["GitHub"]
    GHA["GitHub Actions<br/>pr.yml, deploy.yml"]
    GHCR["GHCR<br/>cloudshop-api image"]
  end

  subgraph AZ["Azure (germanywestcentral, SWA in eastus2)"]
    ENTRA["Entra ID<br/>cloudshop-web, cloudshop-api,<br/>cloudshop-aws-federation"]
    SWA["Static Web Apps<br/>swa-cloudshop"]
    API["Container Apps<br/>ca-cloudshop-api<br/>identity id-cloudshop-api"]
    COSMOS["Cosmos DB<br/>carts, orders"]
    KV["Key Vault<br/>callback secret"]
    LAW["Log Analytics"]
  end

  subgraph AWSG["AWS (eu-central-1)"]
    STS["STS + IAM OIDC provider<br/>role cloudshop-app-api"]
    S3["S3 bucket<br/>orders/, receipts/"]
    LAMBDA["Lambda<br/>cloudshop-receipt"]
    SM["Secrets Manager<br/>callback secret"]
    CW["CloudWatch Logs"]
  end

  subgraph GOOGLE["Google"]
    GA4["Google Analytics 4"]
  end

  DUMMY["DummyJSON<br/>public product API"]

  SWA -->|"HTML, JS, config.json (public)"| SPA
  SPA -->|"sign-in with PKCE, returns an Entra access token"| ENTRA
  SPA -->|"REST calls, Entra token for cart and orders"| API
  API -->|"product list (public, cached 1 h)"| DUMMY
  API -->|"carts, orders (managed identity, Cosmos role)"| COSMOS
  KV -->|"secret (Key Vault reference, managed identity)"| API
  API -->|"token for the federation app (managed identity)"| ENTRA
  API -->|"AssumeRoleWithWebIdentity (Entra v1 token)"| STS
  API -->|"PUT orders/ID.json (1-hour STS credentials)"| S3
  S3 -->|"S3 event: new orders/ID.json"| LAMBDA
  LAMBDA -->|"GET order, PUT receipts/ID.pdf (execution role)"| S3
  SM -->|"secret, read by ARN (execution role)"| LAMBDA
  LAMBDA -->|"POST /internal/orders/ID/receipt-ready (HMAC signature)"| API
  SPA -->|"GET receipts/ID.pdf (presigned URL, 5 min)"| S3
  SPA -->|"gtag events (measurement ID)"| GA4
  API -.->|"console logs (diagnostic setting)"| LAW
  LAMBDA -.->|"logs (execution role)"| CW
  GHA -->|"terraform plan and apply (GitHub OIDC)"| AZ
  GHA -->|"terraform plan and apply (GitHub OIDC)"| AWSG
  GHA -->|"push image (GITHUB_TOKEN)"| GHCR
  GHCR -->|"pull image (public package)"| API
  GHA -->|"upload SPA (deploy token fetched at run time)"| SWA
```

## Checkout to receipt

```mermaid
sequenceDiagram
  participant B as Browser (SPA)
  participant A as API (Container Apps)
  participant C as Cosmos DB
  participant S as S3
  participant L as Lambda
  B->>A: POST /api/orders (Entra token)
  A->>C: read the cart, save the order as RECEIPT_PENDING
  A->>S: PUT orders/ID.json (STS credentials)
  A->>C: empty the cart
  A-->>B: 201 Created with the order
  S-)L: S3 event ObjectCreated
  L->>S: GET orders/ID.json
  L->>S: PUT receipts/ID.pdf
  Note over L: reads the callback secret from Secrets Manager
  L->>A: POST /internal/orders/ID/receipt-ready (HMAC signature)
  A->>C: point read, set RECEIPT_READY
  A-->>L: 204 No Content
  loop every 5 s, at most 24 times
    B->>A: GET /api/orders (Entra token)
  end
  B->>A: GET /api/orders/ID/receipt (Entra token)
  A-->>B: presigned URL, valid 5 minutes
  B->>S: GET receipts/ID.pdf (presigned URL)
```

1. The browser sends only product IDs and quantities. The API prices every line from its own DummyJSON catalog and ignores any price the browser sends.
2. On checkout the API saves the order in Cosmos DB (partition `/userId` = the token's `oid`) with status `RECEIPT_PENDING`, then writes `orders/<uuid>.json` to S3 with temporary AWS credentials from the federation.
3. If that upload fails, the order is kept as `FAILED`, the cart stays as it was, and the answer is 502. Otherwise the cart is emptied and the answer is 201.
4. S3 starts the Lambda for the new `orders/*.json` key. The Lambda reads the order, draws the PDF with PDFBox and writes `receipts/<uuid>.pdf`.
5. The Lambda then calls `POST /internal/orders/<uuid>/receipt-ready`, signed with HMAC-SHA256. The API checks the signature before anything else, then marks the order `RECEIPT_READY`. A second callback for the same order changes nothing (S3 can deliver an event twice).
6. Meanwhile the page polls "My orders" every 5 seconds, for at most 2 minutes. When the order is ready, it shows "Download receipt".
7. That button asks the API for a presigned S3 link valid for 5 minutes. The browser downloads the PDF straight from S3. Only the order's owner gets a link: the API reads the order in the caller's own partition, so anyone else gets a 404.

## Which component runs on which cloud, and why

| Component | Service | Cloud | Why |
|---|---|---|---|
| Web interface | Angular on Static Web Apps (Free), `eastus2` | Azure | Free static hosting, next to identity. No Germany region for Static Web Apps |
| Backend API | Spring Boot container on Container Apps, 0.5 vCPU / 1 GiB, 0 to 1 replicas | Azure | Runs the container as-is, scales to zero, free monthly allowance |
| Database | Cosmos DB for NoSQL, free tier (`carts`, `orders`) | Azure | Same cloud as the API; accessed with a managed identity, no keys |
| Authentication | Microsoft Entra ID; the API validates access tokens | Azure | Required sign-in provider |
| Event-driven function | Lambda (Java 21, arm64, 1024 MB, 60 s), triggered by order files uploaded to S3 | AWS | Classic S3 → Lambda pattern, scales to zero |
| Object storage | Private S3 bucket (`orders/`, `receipts/`) | AWS | Private bucket, short-lived presigned links |
| Secrets | Key Vault and Secrets Manager | both | Receipt-callback secret, never in code or plain settings |
| Logs | Log Analytics (30 days, 0.1 GB/day cap); CloudWatch Logs (7 days) | both | Each runtime logs to its own cloud; short retention keeps it free |
| Analytics | Google Analytics 4: `add_to_cart`, `purchase` and the custom event `download_receipt` | Google | Usage tracking |
| Infrastructure as code | Terraform, one stack per cloud, state stored in its own cloud | both | Each state is locked (blob lease, S3 lock file) and lives next to what it describes; only the pipeline applies |
| CI/CD | GitHub Actions with OIDC to both clouds | both | No stored cloud keys |

## How the two clouds talk

**Azure API → AWS, with no stored AWS keys.**
- The Container App runs as the user-assigned identity `id-cloudshop-api`. It asks Entra ID for a token for the app `cloudshop-aws-federation` (scope `api://<its client ID>/.default`). That app is only an audience: nothing signs in to it, and a token for it is useless anywhere but AWS STS.
- AWS has an IAM OIDC provider for the tenant's v1 issuer `https://sts.windows.net/<tenant>/`. The role `cloudshop-app-api` trusts it only when `aud` is that app's identifier URI and `sub` is the identity's object ID.
- The API swaps the token at STS (`AssumeRoleWithWebIdentity`) for 1-hour credentials, and the AWS SDK renews them by itself. It renews them early (stale time 6 minutes, prefetch 10 minutes), so a 5-minute receipt link never outlives the credentials that signed it.
- The role ARN and the bucket name cross between the stacks by naming convention, not through Terraform state, and a `check` block in `infra/aws` compares the two sides.

**S3 → Lambda.**
- The bucket sends `s3:ObjectCreated:*` events to the Lambda, filtered on prefix `orders/` and suffix `.json`. The Lambda writes `receipts/*.pdf`, so it can never trigger itself.
- It handles only keys of the form `orders/<UUID>.json` and logs any other key as skipped, for example the old Step 3 probe object, which expires with the bucket's 90-day lifecycle.

**Lambda → Azure API: the HMAC callback.**
- `POST /internal/orders/<id>/receipt-ready` carries `X-Cloudshop-Timestamp` (Unix seconds) and `X-Cloudshop-Signature: sha256=<hex>`, an HMAC-SHA256 over `"<timestamp>.<raw body>"`. The body is `{"userId", "receiptKey"}`.
- The API compares the signature in constant time and rejects timestamps more than 300 s away. It checks the signature before it parses or looks up anything, and a bad signature gets 401 `InvalidSignature`.
- `/internal/**` has its own Spring Security filter chain with no bearer-token handling. The HMAC is its only authentication.

**One secret, two vaults.**
- A `random_password` in the Azure stack is the only source.
- Azure side: Key Vault (RBAC mode) → the Container App, through a Key Vault reference that the API's identity resolves.
- AWS side: `infra/aws` reads the sensitive output through `terraform_remote_state` and stores it in Secrets Manager (`cloudshop-receipt-callback`). The Lambda gets only the secret's ARN and reads the value at run time, cached per container.
- Every deploy proves the two copies match (see CI/CD): the API answers a correctly signed callback for an unknown order with 404, and a mismatch would be 401.

## Security

- **No cloud keys anywhere.**
  - GitHub Actions signs in to both clouds with OIDC.
  - The API reaches AWS, Cosmos DB and Key Vault with its managed identity.
  - The Terraform state storage account has shared-key access turned off (Entra ID only).
  - The Static Web Apps deploy token is fetched at run time, masked, and never stored.
- **Read-only identities for pull-request plans.** GitHub accepts two OIDC subjects: `pull_request` gets the *plan* identities, and `environment:prod` gets the *deploy* identities.
  - Azure plan identity: a custom role with `*/read`, plus the few list-keys reads that Terraform's refresh needs.
  - AWS plan role: `ReadOnlyAccess`, plus state reads and lock files.
  - Both plan identities can read the callback secret's value, because refreshing it reads it; the state they already read holds it too.
  - Plans take no state lock, and plan files are never uploaded (the repository is public).
- **Approval for prod.** Only jobs in the `prod` environment get the deploy identities. `prod` needs a required reviewer and accepts only `main`. The approval comes before the deploy job plans, so the PR's plan comment is what gets reviewed.
- **Permissions boundary.**
  - The AWS deploy role may create or change `cloudshop-app-*` roles only if they carry the boundary `cloudshop-app-boundary`, can never remove it (an explicit Deny), and may pass app roles only to Lambda.
  - The boundary caps every app role at the project's own buckets, secrets, queues and Lambda logs.
  - Inside it, the API role may only put `orders/*` and get `receipts/*`. The Lambda role may only get `orders/*`, put `receipts/*`, read its one secret and write its own logs.
- **Cosmos DB keys off** (`local_authentication_enabled = false`). The API's identity has the built-in Data Contributor role on the `cloudshop` database only, and Ozan has Data Reader for the portal.
- **Key Vault in RBAC mode**:
  - Secrets Officer for the deploy identity;
  - Secrets User for the API's identity and the plan identity;
  - Key Vault Reader (no secret values) for Ozan.
- **Short links.**
  - Receipts are downloaded through presigned S3 URLs valid for 5 minutes.
  - The bucket is private, with every public-access block on and HTTPS-only access (its bucket policy denies plain HTTP).
  - Objects expire after 90 days.
- **What the browser holds.**
  - MSAL's token cache, in `sessionStorage` (gone when the tab closes). The SPA is a public client with PKCE, so it has no secret.
  - The access token is attached only to `<API>/api/cart` and `<API>/api/orders[/…]`.
  - `config.json` holds only public identifiers: the API URL, tenant ID, client ID, scope and GA4 measurement ID.
  - GA4 events carry no name, e-mail or user ID.
  - The API's CORS allows only the Static Web Apps origin.
- **Supply chain.** Every GitHub action is pinned to a full commit SHA, and the CI tool images are pinned by digest. checkov, tflint and actionlint run on every PR, and every checkov skip sits next to its resource with a reason.

## CI/CD

- **`pr.yml`**, on every pull request to `main`. All five jobs are required checks on `main`.
  - `backend`, `lambda`, `frontend`: build and run the unit tests (Maven, Maven, Angular with Vitest); `docker build` for the API.
  - `iac`:
    - `terraform fmt`, `validate` and `test` (offline, mocked providers) for both stacks;
    - tflint;
    - checkov over the whole repository (Terraform including the bootstrap, Dockerfile, workflows);
    - actionlint.
  - `plan`: plans both stacks with the read-only identities and posts both plans as one PR comment, updated on each push.
- **`deploy.yml`**, on every push to `main`:
  - `build`: runs all tests again, pushes `ghcr.io/haleshin/cloudshop-api:<commit SHA>`, and keeps the Lambda jar and the built SPA as artifacts.
  - `deploy` (environment `prod`, waits for approval):
    1. Azure `plan -out`, then apply exactly that file.
    2. The same for AWS.
    3. Write `config.json`.
    4. Upload the SPA.
  - The five smoke tests that follow:
    1. `/health` is UP and CORS allows the site's origin (up to 18 tries, because the API starts from zero).
    2. API endpoints:
       - `/api/products` returns items;
       - `/api/cart` without a token is 401 with `WWW-Authenticate: Bearer`;
       - the CORS preflight for `PUT /api/cart` passes;
       - an unsigned callback is 401 `InvalidSignature`.
    3. A synthetic order: a fake `orders/<uuid>.json` goes into S3, and the Lambda's log must show `callback=404` within 3 minutes. That proves the trigger, the receipt write, the Secrets Manager read, AWS reaching the API, and that both vaults hold the same secret. Both objects are deleted afterwards, pass or fail.
    4. The site serves the new `config.json`.
    5. The Lambda answers an empty `{}` invoke with `ok`.
  - One deploy runs at a time and is never cancelled halfway through an apply.

## How to deploy from zero

Each step's runbook has the details:
- [Step 1: Foundation](docs/step-1-foundation.md): budgets, state storage, GitHub OIDC identities.
- [Step 2: Walking skeleton](docs/step-2-walking-skeleton.md): application stacks (Azure, AWS) and the PR and deploy pipeline.
- [Step 3: Federation](docs/step-3-federation.md): the Azure API gets temporary AWS credentials through Entra ID federation, with no stored keys.
- [Step 4: Features](docs/step-4-features.md): products, Entra sign-in, the cart in Cosmos DB, checkout to S3, PDF receipts from the Lambda, GA4 events, and a synthetic-order smoke test.

1. **Accounts, by hand.**
   - A *classic* AWS account; the "Projects" sign-up cannot create OIDC providers.
   - An Azure subscription where you are Owner and Global Administrator.
   - USD 5 budget alerts on both.
   - Terraform ≥ 1.11, Azure CLI, AWS CLI ≥ 2.32, `gh`, `jq`, JDK 21, Node 24, Docker.
2. **Bootstraps, from the laptop** (Step 1, §1–2): `terraform apply` in `infra/bootstrap/azure` and `infra/bootstrap/aws`.
   - Azure: the state storage, `rg-cloudshop`, the plan and deploy identities and their Graph permissions.
   - AWS: the state bucket, the GitHub OIDC provider, the plan and deploy roles and the permissions boundary.
3. **GitHub repository variables** (identifiers, not secrets), copied from the bootstraps' `github_actions_variables` outputs:
   - Azure bootstrap: `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID`, `AZURE_CLIENT_ID_PLAN`, `AZURE_CLIENT_ID_DEPLOY`, `AZURE_APP_RESOURCE_GROUP`, `AZURE_TFSTATE_RG`, `AZURE_TFSTATE_ACCOUNT`, `AZURE_TFSTATE_CONTAINER`, `AZURE_GH_PLAN_PRINCIPAL`, `AZURE_GH_DEPLOY_PRINCIPAL`.
   - AWS bootstrap: `AWS_REGION`, `AWS_ACCOUNT_ID`, `AWS_ROLE_ARN_PLAN`, `AWS_ROLE_ARN_DEPLOY`, `AWS_TFSTATE_BUCKET`, `AWS_APP_BOUNDARY_ARN`.
   - By hand: `AZURE_OWNER_PRINCIPAL` (your Entra user's object ID) and `GA4_MEASUREMENT_ID` (`G-…`, from a GA4 web stream for the site's URL).
4. **GitHub settings** (Step 1, §3):
   - the environment `prod`, with yourself as required reviewer and only `main` allowed;
   - a branch ruleset on `main`: pull request required, no force pushes.

   Prove the four identities with the `oidc-smoke-test` workflow (Step 1, §4).
5. **Before the first deploy** (Step 4): check that the subscription has no free-tier Cosmos DB account yet (one per subscription).
6. **First deploy** (Step 2, "After slice 6"):
   - open a pull request and check the plan comment, then merge;
   - when the `build` job is done, make the GHCR package `cloudshop-api` public;
   - approve `prod`.

   The first run can take up to about 45 minutes: a new Cosmos DB account, then a 3-minute wait for new Key Vault roles.
7. **After it**: add `backend`, `lambda`, `frontend`, `iac` and `plan` as required status checks on `main`. From then on, every change goes through a pull request and an approved deploy.

### Repository layout

```
frontend/                Angular app
backend/                 Spring Boot API + Dockerfile
functions/receipt/       Lambda function
infra/bootstrap/azure/   one-time: state storage, app resource group, GitHub OIDC identities
infra/bootstrap/aws/     one-time: state bucket, GitHub OIDC provider and roles, app permissions boundary
infra/azure/             Azure stack (state in Azure Blob)
infra/aws/               AWS stack (state in S3)
.github/workflows/       CI/CD
docs/                    one runbook per step
```

## Cost

| Service | Free allowance | What this project uses | Expected per month |
|---|---|---|---|
| Static Web Apps | Free plan | One site | USD 0 |
| Container Apps | 180,000 vCPU-s, 360,000 GiB-s, 2 million requests | 0.5 vCPU / 1 GiB, scales to zero: about 100 hours of running time is free | USD 0 |
| Cosmos DB | Free tier: 1,000 RU/s and 25 GB | 400 RU/s shared by two containers; the account is capped at 1,000 RU/s, so it can't bill throughput | USD 0 |
| Key Vault | (per operation) | One secret, read by Container Apps through the Key Vault reference | a few cents at most |
| Log Analytics | 5 GB ingestion | Daily cap 0.1 GB, so at most about 3 GB | USD 0 |
| Entra ID | App registrations are free | Three apps, three service principals | USD 0 |
| S3 | (per GB and request) | A few small JSON and PDF files, expiring after 90 days | a few cents at most |
| Lambda | 1 million requests, 400,000 GB-s | 1 GB for a few seconds per order | USD 0 |
| CloudWatch Logs | (per GB) | A few log lines per order, 7-day retention | USD 0 |
| Secrets Manager | none | One secret at USD 0.40 | USD 0.40 |
| IAM, STS, OIDC provider | free | Two app roles, one OIDC provider | USD 0 |
| GitHub Actions, GHCR | free for a public repository | CI runs, one public image | USD 0 |
| Google Analytics 4 | free | One property | USD 0 |
| **Total** | | | **about USD 0.40** |

Estimates: Azure pricing calculator: TODO (link). AWS pricing calculator: TODO (link).

Actual cost on both accounts:

<!-- ![Azure cost](docs/images/cost-azure.png) -->
<!-- ![AWS cost](docs/images/cost-aws.png) -->

## Created by hand

| Item | Why it is not in the pipeline |
|---|---|
| A classic AWS account (not the "Projects" sign-up) | The pipeline needs IAM OIDC providers, which "Projects" accounts block |
| Budget alerts (AWS and Azure, USD 5) | Must exist before anything else is built |
| Bootstrap stacks, applied with Terraform from the laptop. They also register the resource providers the app uses, including `Microsoft.Insights` | They create the state storage and the identities the pipeline signs in with; the pipeline identities have no rights to register providers (`resource_provider_registrations = "none"`) |
| GitHub repository variables, `prod` environment, branch ruleset | Repository settings, not cloud resources |
| `AZURE_OWNER_PRINCIPAL` variable (Ozan's Entra object ID) | Gives Ozan read-only portal access to Cosmos DB and Key Vault; a person, not a pipeline output |
| GA4 property, web data stream, and the `GA4_MEASUREMENT_ID` variable | No supported Terraform provider |
| Check that the subscription has no free-tier Cosmos DB account yet | Only one per subscription, and free tier can only be set when the account is created |
| Bootstrap fixes from Step 2: the plan role may list Static Web Apps app settings; checkov fixes (narrower IAM policies, no shared-key access and a 1-hour SAS policy on the state storage account) | The bootstrap is applied from the laptop, not by the pipeline |
| GHCR package `cloudshop-api` set to public | Package visibility is a GitHub setting; the first push creates it private, and Container Apps pulls without credentials |
| Required status checks on `main` (`backend`, `lambda`, `frontend`, `iac`, `plan`) | Repository setting; the checks exist only once `pr.yml` has run |
| Demo user in the Entra tenant, for signing in on the video | A test account, not part of the app; the app is single-tenant, so only tenant users can sign in |

## Tearing it down

There is no destroy workflow. Teardown is done from the laptop, signed in to both clouds, with the same `terraform init` and variables as the laptop plans in [Step 2](docs/step-2-walking-skeleton.md).

1. **AWS stack first** (`infra/aws`). It reads the Azure state through `terraform_remote_state`, so the Azure state must still exist. The files bucket goes with its objects (`force_destroy`), and the Secrets Manager secret is deleted at once (`recovery_window_in_days = 0`).
2. **Then the Azure stack** (`infra/azure`). This leaves `rg-cloudshop` empty.
3. **Then both bootstraps, by hand.** The AWS state bucket is versioned and has no `force_destroy`, so empty it (every version) before destroying `infra/bootstrap/aws`. Then `infra/bootstrap/azure` removes the state storage, the GitHub identities and both resource groups.

Some things stay soft-deleted for a while and keep their names reserved:
- **Key Vault**, 7 days. Terraform doesn't purge it: the deploy identity has no purge rights.
- **The three Entra apps**, 30 days, in the tenant's deleted items.
- **The Log Analytics workspace**, 14 days.

## Lessons learned

- **The AWS account type matters.** The first account, from AWS's new "Projects" sign-up, blocks IAM OIDC providers with policies the user can't change. Neither GitHub OIDC nor the Entra federation could work there, so a classic account was needed.
- **Region choice is not only about latency.** Azure West Europe refused to create a new tenant, so the project uses Germany West Central (Static Web Apps, which has no Germany region, runs in East US 2).
- **Check `main` before approving a deploy.** A history rewrite reset `main`, and the next deploy applied what `main` then held, which destroyed Step 3's resources. Now I check what `main` holds before approving `prod`.
- **Entra token versions matter to AWS.** STS trusts only the v1 issuer (`https://sts.windows.net/<tenant>/`), and `aud` is whatever resource string was requested. So the federation app stays on v1 tokens and is asked for `api://<id>/.default`. The sign-in app uses v2 tokens, which the API validates.
- **A presigned URL dies with the credentials that signed it.** The SDK renews credentials only shortly before they expire, so a "5-minute" link could die after one. Renewing them earlier fixed it.
- **A read-only plan still needs a few "read" actions that look like writes.** Terraform's refresh lists keys and reads secret values, so the plan identities need those exact actions (and Key Vault Secrets User) and nothing more.

## Demo video

TODO: link (≤ 10 minutes).

## Contribution

Ozan
