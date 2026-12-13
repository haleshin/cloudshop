# Step 4: Features (the shop)

When this step is done, a merge to `main` deploys the following through the pipeline alone:

- products from DummyJSON, priced only by the API;
- Entra sign-in: an API app `cloudshop-api` and an SPA app `cloudshop-web`;
- a cart in Cosmos DB (free tier, keys off);
- checkout → order JSON in S3 → the receipt Lambda builds a PDF → a signed callback to the API → a 5-minute download link;
- GA4 events from the page;
- no more Step 3 probe. A synthetic order proves the receipt chain on every deploy instead.

The work is done in seven slices, one at a time. Tick each item as it is finished.

---

## Decisions

Fixed before planning:
- **Entra**:
  - `cloudshop-api`: single tenant, v2 access tokens, identifier URI `api://<its client ID>`, delegated scope `access_as_user`.
  - `cloudshop-web`: single tenant, SPA redirect URIs `<SWA URL>/redirect`, `<SWA URL>/`, `http://localhost:4200/redirect`, `http://localhost:4200/`; asks for the API scope.
  - Both get a service principal. The API pre-authorizes the web app for its scope. The deploy identity owns all of them, as in Step 3.
- **Cosmos DB for NoSQL**, free tier, local auth disabled. Database `cloudshop`, 400 RU/s shared. Containers `carts` and `orders`, partition key `/userId`, 90-day TTL.
  - `id-cloudshop-api` gets the built-in Data Contributor role.
  - Ozan (GitHub variable `AZURE_OWNER_PRINCIPAL`) gets Data Reader and Key Vault Reader, read-only, for the portal.
- **One receipt-callback secret**: a `random_password` in `infra/azure`.
  - Azure side: Key Vault (RBAC mode) → the Container App, through a Key Vault reference.
  - AWS side: `infra/aws` reads it from the Azure state → Secrets Manager `cloudshop-receipt-callback` → the Lambda.
  - A 180 s `time_sleep` after the Key Vault role assignments, because Container Apps checks the reference when the app is saved.
- **The user is the token's `oid`.** The API prices everything from its DummyJSON catalog; the browser never sends a price.
- **The Lambda** handles only `orders/<UUID>.json`, writes `receipts/<order id>.pdf`, and calls `POST /internal/orders/{id}/receipt-ready`, signed with HMAC-SHA256 over `"<timestamp>.<body>"`.
- **Frontend**: `@azure/msal-browser` directly (not MSAL Angular), with MSAL v5's redirect bridge at `/redirect`. GA4 through gtag.js, the measurement ID from `config.json` (GitHub variable `GA4_MEASUREMENT_ID`).
- **Step 4 removes the Step 3 probe**: the endpoint, `APP_PROBE_ENABLED`, its tests and its smoke-test step.

Added during planning:
- **The callback body** is `{"userId":"<oid>","receiptKey":"receipts/<id>.pdf"}`, with the order id in the path. With `userId`, the API can do a point read on the `/userId` partition instead of a cross-partition query. `userId` comes from the order JSON that the API wrote itself.
- **The API checks the callback's signature before anything else.** So a 404 means the signature was accepted: the deploy's synthetic order relies on that (F3).
- **The callback's 401** is `{"status":"error","error":"InvalidSignature","message":"missing, stale or invalid X-Cloudshop-Signature"}`, with no `WWW-Authenticate` header.
- **Two Security filter chains**: `/internal/**` has no resource server at all (permitAll, stateless, CSRF off), so even a stray `Authorization` header can't trigger a bearer 401 there. The HMAC check alone answers. The main chain covers everything else.
- **Checkout order** (changed in Slice 4): create the Cosmos order (`RECEIPT_PENDING`), then put `orders/<id>.json`. If the put fails, the order is kept as `FAILED`, the cart stays as it was, and the answer is 502. On success, clear the cart and answer 201.
- **Cart and order API, as built in Slice 4** (Ozan's Slice 4 spec replaced the earlier per-item design): one whole-cart `PUT /api/cart`, lines `{productId, title, price, quantity, lineTotal}`, an unknown product and an empty checkout are 400, the order JSON carries `customerName`, the order list gives `itemCount` (the sum of the quantities) for the last 20.
- **The Lambda logs every callback result**: `callback=<HTTP status> order=<uuid> receipt=receipts/<uuid>.pdf`, or `callback=error order=<uuid> receipt=… cause=<class>` on a timeout or I/O error (the receipt key added in Slice 5; the smoke test's `order=$uuid` and `callback=404 order=$uuid` still match).
- **The laptop and tests follow the Step 3 pattern**: no cloud config, no cloud beans. Without `APP_COSMOS_ENDPOINT`, the cart and order routes don't exist (404). Products, `/api/me` and sign-in work locally.
- **The probe object** `orders/federation-probe.json` is left to expire (90-day lifecycle). The Lambda ignores it, because its key isn't a UUID.
- **The federated `StsClient` bean is removed** (only the probe used it). The swap client stays.
- **HMAC test vector**: the same fixed secret, timestamp, body and expected hex are used in the Lambda's and the API's tests, so the two sides provably agree.
- **One-page UI**: no Angular routes, apart from the `/redirect` bridge in `main.ts`.
- **DummyJSON timeouts**: connect 2 s (on the JDK `HttpClient`), read 5 s (`JdkClientHttpRequestFactory.setReadTimeout`). They are the properties `app.products.connect-timeout` and `read-timeout`, so a test can shorten them.
- **Terraform unit tests** (how the infra slices meet "every slice adds a test"; CI runs them from slice 7):
  - `terraform test` with `mock_provider` in both stacks, offline.
  - `command = apply`: under `plan`, mocked computed attributes stay unknown and asserts on them fail. With mocks, `apply` is still offline.
  - `mock_data` defaults for every data source whose values are validated or asserted:
    - `azurerm_client_config`: GUID `tenant_id`, `object_id` and `client_id`, plus `subscription_id`.
    - `azurerm_resource_group`: `name` and `location`.
    - `aws_caller_identity`: `account_id = "123456789012"`.
  - `override_data` for `terraform_remote_state.azure`.
  - IAM asserts check the policy document's **inputs** (`data.aws_iam_policy_document.receipt_files.statement[*]`), never its mocked `.json`.

Changed in Slice 6 (Ozan's Slice 6 spec against the plan above; the doc's `config.json` shape kept):
- **Polling**: every 5 s for at most 2 minutes (24 polls), not 2 s for 60 s. A cold Lambda, a cold API and one S3 retry of the Lambda can pass 60 s.
- **GA4 events**: only `add_to_cart`, `purchase` (`transaction_id` = the order id) and the custom `download_receipt` (`order_id`). `view_item_list` and `begin_checkout` dropped. Typed methods only, so no event can carry a name, an email or an oid.
- **The token** goes only to `<apiBaseUrl>/api/cart` and `<apiBaseUrl>/api/orders[/…]`, an allow-list (was: every `/api/` route but products). The page never calls `/api/me`: the user's name comes from the MSAL account.
- **Layout**: the API status line moved to the footer. "My orders" is its own component inside the sidebar. Status labels: "Generating receipt…", "Download receipt", "Failed"; after 2 minutes still pending: "Receipt not ready yet, reload later".
- **Download** stays `location.assign(url)` (the spec said "open the URL"): the link is an attachment, so the page stays, and `window.open` after an `await` would be popup-blocked.
- **Signed out**, "Add to cart" sends nothing and the sidebar says "Sign in to add items to your cart." with a Sign in button (no automatic redirect). With empty Entra values the page says "Sign-in not configured".
- **Laptop against the cloud API**: the API's CORS allows only the SWA origin, so `frontend/proxy.conf.mjs` (no values) proxies `/api` and `/health` and drops `Origin`. The local Entra values go in `public/config.json` under `git update-index --skip-worktree` (CLAUDE.md).

Changed in Slice 7 (Ozan's Slice 7 prompt against this doc; the doc won except where Ozan decided otherwise):
- **Ozan's decisions**: `config.json` in the nested shape above, and the smoke test checks `entra.clientId` and `entra.apiScope`. The synthetic order has exactly the API's `OrderFile` shape (`customerName`, `price`). **Both smoke-test objects are deleted at the end by a `trap`, even on failure** (was: left for the 90-day lifecycle).
- **From the prompt, added to the doc's plan**:
  - an empty `GA4_MEASUREMENT_ID` is a `::warning::`, not a failure;
  - `GET /api/products` gets up to 6 tries, 10 s apart (DummyJSON is outside our control);
  - the callback=401 message says "the two vaults disagree".
- **The doc kept over the prompt**:
  - the products check also wants `id`, `title` and `price` on every item;
  - the cart's 401 must carry `WWW-Authenticate: Bearer`;
  - the CORS preflight check stays;
  - the unsigned callback uses a random UUID (not all zeros) and also checks `InvalidSignature` and no `WWW-Authenticate`;
  - the synthetic `userId` is the zero GUID (not `"smoke-test"`);
  - the wait is 18 × 10 s of log polling (not 2 min of `head-object`, then the log): the Lambda logs its line only after it has put the PDF, so the line proves the receipt too;
  - any callback status other than 404 and 401 also fails at once;
  - `pr.yml` `iac` runs `terraform test`.
- **A failed delete** at the end is only a `::warning::`: the 90-day lifecycle removes the object anyway. If the step fails before the Lambda has finished, the Lambda may still write the receipt after the trap ran; that one PDF then expires after 90 days.

Fixed after review (Slice 7): `/code-review` on the branch found three bugs in earlier slices. Ozan chose to fix all three:
- **Slice 6, the cart could be wiped.**
  - The bug: every change PUTs the whole cart built from the page's copy, which starts empty. So "Add to cart" before `GET /api/cart` answered (a cold API), or after it failed, replaced the saved cart with one line.
  - The fix: `CartStore.loaded` and `canEdit`. While the saved cart is unknown, the cart buttons are disabled and `save()` sends nothing. The sidebar says "Loading your cart…", or offers "Reload cart" after a failed GET.
  - 3 new tests in `product-grid.spec.ts` (49 in all); 2 of them fail without the guard.
- **Slice 3, the catalog could refetch on every call.**
  - The bug: after the 1 h TTL, while DummyJSON was down, every `products()` and `find()` call fetched again inside the lock, up to 7 s each. A 5-line cart PUT could take over a minute.
  - The fix: a failed refresh serves the stale copy for `RETRY_AFTER` = 1 min before the next try.
  - New test `afterAFailedRefreshWaitsAMinuteBeforeTheNextTry`.
- **Slice 4, a failed cart clear made checkout fail after the upload.**
  - The bug: if emptying the cart failed after `orders/<id>.json` was already in S3, the answer was 500 with the cart still full, inviting a second order.
  - The fix: the failure is only logged, and the answer is 201.
  - New test `anOrderIsPlacedEvenIfTheCartCannotBeEmptied` (117 backend tests in all).
  - **Not fixed, documented only**: if S3 stores the object but the SDK still sees a timeout, the order is marked `FAILED` with a 502, the Lambda still runs, and the callback turns the order `RECEIPT_READY` (which is then true). The user may check out again. Rare; true idempotency is not worth it for the course.

## Findings (checked 2026-12-13)

| # | Finding | Handling |
|---|---|---|
| F1 | **azure-cosmos brings Netty back.** azure-cosmos 4.83.0 depends on `azure-core-http-netty` (1.17.0 in BOM 1.3.10), built against **reactor-netty-http 1.3.7, reactor-core 3.8.7 and Netty 4.2.19**. Spring Boot 4.2.0 manages **reactor-bom 2026.0.0 (reactor-netty 1.4.0, reactor-core 3.9.0) and Netty 4.2.20**, so by default Maven would give Cosmos reactor-netty 1.4.0, a minor version Azure has never tested. Even the newest `azure-core-http-netty` (1.18.0, 4 Dec 2026) still uses 1.3.x. Step 3's "no Netty in the API" can't hold with azure-cosmos. | `<reactor-bom.version>2025.0.7</reactor-bom.version>` in `backend/pom.xml`: exactly Azure's reactor-core 3.8.7 and reactor-netty 1.3.7 ("the BOM's tested set wins", as in Step 3). Netty stays on Boot's 4.2.20 (a patch above 4.2.19). Jackson 2 stays on Boot's 2.21.8 (Azure wants 2.18.11; azure-core has run on 2.21.8 since Step 3). The API is MVC, so Spring itself barely uses Reactor. The image grows by the Netty jars. **Recorded in Slice 4** (`dependency:tree`): `azure-cosmos 4.83.0 → azure-core-http-netty 1.17.0 → netty-* 4.2.20.Final` (including native epoll/kqueue/QUIC and `netty-tcnative-boringssl-static 2.0.85.Final` for every OS) and `reactor-netty-http/-core 1.3.7`; `azure-core 1.61.0 → reactor-core 3.8.7`; Jackson 2 2.21.8 with jsr310. The jar went to 79 MB. azure-core keeps every `HttpClientProvider` it finds and uses the first, so `AzureConfig` pins the credential to `JdkHttpClientBuilder` explicitly. |
| F2 | **Key Vault on `terraform destroy`.** azurerm purges a deleted vault by default, which needs `deletedVaults/purge` at subscription scope. The deploy identity doesn't have that, so Step 5's destroy would fail. | `features { key_vault { purge_soft_delete_on_destroy = false } }`, `soft_delete_retention_days = 7`, no purge protection (inline checkov skip). On create, the provider's soft-deleted-vault check gets a 403 and treats it as "none" (checked in the 4.81.0 source), so the create works. |
| F3 | **Without the probe, the pipeline no longer proves the federation.** The probe was the only pipeline check of MI → STS → S3. | **Synthetic order**: after the AWS apply, the deploy job puts a valid `orders/<new uuid>.json` with the fixed fake `userId` `00000000-0000-0000-0000-000000000000`. It waits up to 3 min (18 × 10 s) for the Lambda log line `callback=404 order=<uuid>`, then deletes both objects (a `trap`, pass or fail). That line proves S3 → Lambda, the Lambda's S3 read and write, its Secrets Manager read, that AWS can reach the API, and **an accepted HMAC** (the signature is checked before the lookup). `callback=401` fails at once ("the two vaults disagree"), any other status too, and so does no line within 3 min. The other new smoke tests stay as well. The API side of the federation (MI → STS → S3 put) is proven only by a real checkout, by hand. |
| F4 | The secret's refresh finds the vault from its URL (`KeyVaultIDFromBaseUrl`). On a cache miss it **lists every vault in the subscription**, which our RG-scoped identities can't do. | Refreshing `azurerm_key_vault` fills that cache (`AddToCache`), and the secret depends on the vault, so the vault is always refreshed first. Residual risk: if a plan ever fails with `AuthorizationFailed` on `Microsoft.KeyVault/vaults/read` at subscription scope, that is a bootstrap change. Stop and tell Ozan. |
| F5 | Refreshing `azurerm_key_vault_secret` reads the value (data plane `secrets/getSecret`), and the plan role has no data actions. | No bootstrap change: the bootstrap output `gh_plan_principal_id` already says "The Azure stack grants it read access to Key Vault secrets". The stack gives the plan identity **Key Vault Secrets User** on the vault (`AZURE_GH_PLAN_PRINCIPAL`). That exposes nothing new: the plan identity can already read the state, which holds the `random_password`. The first PR plan has no secret to refresh yet. |
| F6 | A presigned URL dies when the credentials that signed it expire. The SDK prefetches new credentials only 5 min before expiry, and blocks at 1 min, so a "5-minute" link could die after 1 minute. | `staleTime(6 min)` and `prefetchTime(10 min)` on `StsAssumeRoleWithWebIdentityCredentialsProvider`. Credentials that sign a URL then always have more than 6 minutes left. |
| F7 | PDFBox's standard 14 fonts (Helvetica) only encode WinAnsi. A product title with other characters throws `IllegalArgumentException`. | The Lambda replaces any character the font can't encode with `?`. A unit test covers it. |
| F8 | Spring's `RestClient` picks Apache HttpClient 5 (on the classpath through the AWS SDK), or Reactor Netty now. | The DummyJSON client sets `JdkClientHttpRequestFactory` explicitly. |
| F9 | The Cosmos SDK calls the account when the client is built. Data Contributor can't create databases or containers. | **No `CosmosClient` bean and no `@Lazy`**: `CosmosClient` may be final, so it can't be proxied, and any singleton bean would be built at startup. A `cosmos/CosmosContainers` bean holds a small hand-written lazy holder (a `volatile` field and a double-checked lock instead of `SingletonSupplier`, so `isClientBuilt()` can tell a test whether it was built) that builds the client on first use, and closes it on shutdown if it exists. Repositories take `CosmosContainers` and call `carts()` / `orders()` per request. Startup makes no cloud call, and `/health` is UP at once. The code never calls `createIfNotExists`; Terraform creates everything. Gateway mode (HTTPS 443 only). |
| F10 | Cosmos free tier: only one free-tier account per subscription, and it can only be set at creation. | Ozan checks by hand before the first deploy. `capacity.total_throughput_limit = 1000` caps the account at the free amount, so it can never bill RU/s. |
| F11 | Creating a Cosmos account takes 5–15 min, plus the 180 s sleep. | `deploy.yml` timeout goes from 30 to 45 min. |
| F12 | checkov 3.4.14 may test CKV_AZURE_140 against the deprecated `local_authentication_disabled`. We use `local_authentication_enabled = false`. | If it fails, an inline skip whose reason says exactly that. Skips only for checks that actually fire, each next to its resource with a reason. |
| F13 | 0.25 vCPU / 0.5 GiB with Security + Cosmos + Netty is tight. | **0.5 vCPU / 1 GiB now** (slice 1, `api.tf`). That is a valid Consumption pair, still inside the monthly free grant with scale to zero. The Dockerfile already runs `java -XX:MaxRAMPercentage=75`, so the heap grows to about 768 MB with no Dockerfile change. |

## Bootstrap check: nothing blocks the PR plan or the deploy

Each new resource, checked against `infra/bootstrap/azure/identities.tf` and `infra/bootstrap/aws/iam.tf`:

| Resource | PR plan (read-only identities) | Deploy |
|---|---|---|
| Cosmos account, database, containers | `*/read` + `listKeys`/`readonlykeys`/`listConnectionStrings` (already in `terraform_plan`) | Contributor |
| `azurerm_cosmosdb_sql_role_assignment` ×2 | `*/read` | Contributor (a DocumentDB action, not `Microsoft.Authorization`) |
| `azurerm_key_vault` | `*/read`; the refresh fills the vault cache (F4) | Contributor; the soft-delete check's 403 is tolerated (F2) |
| `azurerm_role_assignment` ×4 on the vault | `*/read` | Role Based Access Control Administrator (no condition, so it may also grant to itself) |
| `azurerm_key_vault_secret` | data plane: Secrets User from this stack (F5); the first plan has nothing to refresh | Secrets Officer from this stack, 180 s before the create |
| Container App Key Vault reference | `containerApps/listSecrets` (existing) | Contributor; the app's identity has Secrets User before the save (the sleep) |
| 2 apps, 2 service principals, identifier URI, pre-authorization | Graph `Application.Read.All` | `Application.ReadWrite.OwnedBy` + `owners = [deploy]` on apps and service principals. No admin-consent grant (that needs `DelegatedPermissionGrant.ReadWrite.All`): the API scope is pre-authorized, and users consent once to openid/profile (the tenant allows that for its own apps) |
| `time_sleep`, `random_*` | no API | no API |
| Secrets Manager secret | `ReadOnlyAccess` (Describe, GetResourcePolicy) | PowerUserAccess |
| Secret version | `ReadProjectSecrets` (`GetSecretValue` on `cloudshop-*`, already in the bootstrap) | PowerUserAccess |
| Lambda role inline policy | `ReadOnlyAccess` | `AppRolesOnlyWithBoundary` (`PutRolePolicy` with the boundary) |
| Boundary vs. the Lambda's new rights | n/a | `s3:*` on `cloudshop-app-*` ✓, `secretsmanager:GetSecretValue` on `cloudshop-*` ✓ (the secret ARN's random `-AbCdEf` suffix still matches). AWS-managed key: no KMS rights needed |
| Lambda update | `lambda:Get*` | PowerUserAccess; `PassRole` to Lambda is allowed if the provider sends the role |
| Deploy smoke test: synthetic order put, `logs filter-log-events`, then delete-object ×2 | n/a | PowerUserAccess (`s3:*`, `logs:*`); the bucket policy only denies non-TLS. This is the deploy role, not an app role, so the boundary doesn't apply |
| Resource providers | `Microsoft.DocumentDB`, `Microsoft.KeyVault` are already in the bootstrap's list | same |

Residual risks: F4, and Graph's exact behaviour (proven only by the first PR plan and the first deploy). If anything fails with `Authorization_RequestDenied` or `AuthorizationFailed`, stop: that is a bootstrap change.

Cost:
- Secrets Manager: about $0.40 a month, the only new fixed cost.
- Key Vault: cents.
- Cosmos: free tier, capped at 1000 RU/s.
- The Lambda's bigger memory and the API's 0.5 vCPU / 1 GiB stay inside the free tiers.

## Versions (checked 2026-12-13)

| Thing | Version | Notes |
|---|---|---|
| hashicorp/random | `~> 3.9`, lock 3.9.1 | newest (2026-09-11) |
| hashicorp/time | `~> 0.14`, lock 0.14.2 | newest (2026-09-11) |
| azurerm / azuread / aws | unchanged: 4.81.0 / 3.10.0 / 6.75.0 | |
| azure-cosmos | 4.83.0 from `azure-sdk-bom` 1.3.10 | both newest; Netty and Reactor: F1 |
| reactor-bom (override) | 2025.0.7 | reactor-core 3.8.7, reactor-netty 1.3.7 = Azure's set |
| Spring Security | 7.2.0 (Boot-managed) | `spring-boot-starter-security-oauth2-resource-server` (Boot 4 name; brings `-security`); test: `spring-boot-starter-security-oauth2-resource-server-test` |
| RestClient | Boot-managed | `spring-boot-starter-restclient`; test: `spring-boot-starter-restclient-test` |
| AWS SDK BOM (API and Lambda) | 2.60.4 (newest) | Lambda: `s3`, `secretsmanager`, `url-connection-client`. Excluded: `apache5-client`, `apache-client`, `netty-nio-client` |
| Apache PDFBox | 3.0.8 (newest 3.x) | `org.apache.pdfbox:pdfbox` |
| Lambda JSON | Jackson 3, `tools.jackson.core:jackson-databind` 3.1.8 | the version Boot 4.2.0 gives the API (3.3.0 exists; staying with the API's version) |
| @azure/msal-browser | `^5.31.2` (latest, 2026-12-11) | `@azure/msal-browser/redirect-bridge` exports `broadcastResponseToMainFrame()` |
| gtag.js | no npm package | a script tag added at run time, plus a local `gtag` type |

## Cloud resources

**Azure** (`infra/azure`). Entra objects are tenant-wide, not in `rg-cloudshop`.

| Resource | Name / key settings |
|---|---|
| `random_string.suffix` | 6 characters, lowercase letters and digits (Key Vault and Cosmos names are global) |
| `random_uuid.api_scope` | the scope's stable ID |
| `random_password.receipt_callback` | 48 characters, `special = false` |
| `azuread_application.api` + `azuread_application_identifier_uri.api` + `azuread_service_principal.api` | `cloudshop-api`, `AzureADMyOrg`, `requested_access_token_version = 2`, scope `access_as_user` (type User), `api://<client ID>`, `ignore_changes = [identifier_uris]`, owner = the deploy identity, the five tags in `notes` |
| `azuread_application.web` + `azuread_service_principal.web` | `cloudshop-web`, SPA redirect URIs `https://<swa>/redirect`, `https://<swa>/`, `http://localhost:4200/redirect`, `http://localhost:4200/`; `required_resource_access` = the API scope |
| `azuread_application_pre_authorized.web` | the API app pre-authorizes the web client ID for `[scope id]` |
| `azurerm_cosmosdb_account.main` | `cosmos-cloudshop-<suffix>`, free tier, `local_authentication_enabled = false`, `access_key_metadata_writes_enabled = false`, Session consistency, one region `germanywestcentral`, `capacity.total_throughput_limit = 1000`, TLS 1.2 |
| `azurerm_cosmosdb_sql_database.cloudshop` | `cloudshop`, throughput 400 (shared) |
| `azurerm_cosmosdb_sql_container.carts` / `.orders` | `carts`, `orders`: `/userId`, partition key version 2, `default_ttl = 7776000` (90 days), no container throughput |
| `azurerm_cosmosdb_sql_role_assignment.api` | Built-in Data Contributor (`…/sqlRoleDefinitions/00000000-0000-0000-0000-000000000002`), scope `<account>/dbs/cloudshop`, `id-cloudshop-api` |
| `azurerm_cosmosdb_sql_role_assignment.owner` | Built-in Data Reader (`…0001`), scope = the account, `var.owner_principal_id` |
| `azurerm_key_vault.main` | `kv-cloudshop-<suffix>`, standard, `rbac_authorization_enabled = true`, soft delete 7 days, no purge protection, public network (no VNets) |
| `azurerm_role_assignment.kv_deploy` / `kv_plan` / `kv_api` / `kv_owner` | on the vault: Secrets Officer (deploy), Secrets User (plan, F5), Secrets User (`id-cloudshop-api`), Key Vault Reader (owner, `principal_type = "User"`) |
| `time_sleep.kv_rbac` | `create_duration = "180s"`, `depends_on` all 4, `triggers` = their IDs |
| `azurerm_key_vault_secret.receipt_callback` | `receipt-callback-secret`, `content_type = "text/plain"`, `depends_on` the sleep |
| Container App `ca-cloudshop-api` | `cpu = 0.5`, `memory = "1Gi"` (was 0.25 / 0.5Gi, F13); `secret { name = "receipt-callback-secret", key_vault_secret_id = <versionless ID>, identity = id-cloudshop-api }`; `depends_on` the sleep; env vars below |

**AWS** (`eu-central-1`):

| Resource | Name / key settings |
|---|---|
| `aws_secretsmanager_secret.receipt_callback` | `cloudshop-receipt-callback`, AWS-managed key, `recovery_window_in_days = 0` (Step 5 destroys it, and a redeploy must be able to reuse the name; the value also lives in Azure) |
| `aws_secretsmanager_secret_version.receipt_callback` | `secret_string = sensitive(local.azure.receipt_callback_secret)` |
| `aws_iam_role_policy.receipt_files` | `orders-read-receipts-write-secret-read`: `s3:GetObject` on `<bucket>/orders/*`, `s3:PutObject` on `<bucket>/receipts/*`, `secretsmanager:GetSecretValue` on the secret ARN |
| `aws_lambda_function.receipt` | memory 512 → 1024, timeout 15 → 60 s (PDFBox cold start, and a callback that may meet a cold API; free tier), env + `RECEIPT_CALLBACK_SECRET_ARN`, new description |
| `check "azure_wiring"` | one more assert: warns while `receipt_callback_secret == ""` (the placeholder) |

**Container App env vars** (`APP_PROBE_ENABLED` is removed):

| Env | Property | Value |
|---|---|---|
| `APP_ENTRA_TENANT_ID` | `app.entra.tenant-id` | tenant ID |
| `APP_ENTRA_API_CLIENT_ID` | `app.entra.api-client-id` | client ID of `cloudshop-api` (= `aud` of its v2 tokens) |
| `APP_COSMOS_ENDPOINT` | `app.cosmos.endpoint` | the account endpoint (`app.cosmos.database: cloudshop` in `application.yaml`) |
| `APP_RECEIPT_CALLBACK_SECRET` | `app.receipt.callback-secret` | secretRef `receipt-callback-secret` (Key Vault). Empty: every callback gets 401 (no startup failure) |
| unchanged | | `APP_CORS_ALLOWED_ORIGINS`, `AZURE_CLIENT_ID`, `APP_AWS_ROLE_ARN`, `APP_AWS_BUCKET`, `APP_AWS_TOKEN_AUDIENCE` |

Fixed in `application.yaml`: `app.products.base-url: https://dummyjson.com`, `app.products.connect-timeout: 2s`, `app.products.read-timeout: 5s`, `app.cosmos.database: cloudshop`. Constants in the code: 12 products, the 5-minute link (`OrderService.LINK_VALIDITY`), the ±300 s window (`CallbackSignature.MAX_SKEW`), 1–10 per line, 20 lines, 20 orders listed.

**Lambda env vars**: `API_BASE_URL` (existing), `RECEIPT_CALLBACK_SECRET_ARN` (new).

**New Terraform variables** (Azure stack only):

| Variable | Type / validation | From |
|---|---|---|
| `plan_principal_id` | string, a GUID (object ID of `id-cloudshop-gh-plan`) | GitHub `AZURE_GH_PLAN_PRINCIPAL` (existing) |
| `owner_principal_id` | string, a GUID (Ozan's user object ID) | GitHub `AZURE_OWNER_PRINCIPAL` (new) |

**New outputs.** Azure: `api_client_id`, `api_scope` (`api://<id>/access_as_user`), `web_client_id`, `cosmos_endpoint`, `key_vault_name`, `receipt_callback_secret` (sensitive). AWS: `receipt_callback_secret_arn`.

## API routes

| Route | Auth | Answer |
|---|---|---|
| `GET /health` | public | unchanged |
| `GET /api/products` | public | `[{id,title,price,thumbnail}]`: 12 items from DummyJSON (`?limit=12&select=title,price,thumbnail`), cached 1 h. A stale copy is kept if a fetch fails; 502 `CatalogUnavailable` if there is none |
| `GET /api/me` | token | `{"userId":"<oid>","name":"<name, else preferred_username>"}` |
| `GET /api/cart` | token | `{items:[{productId,title,price,quantity,lineTotal}],total}`, priced from the catalog (a line whose product left the catalog is dropped). No cart yet → empty, total 0 |
| `PUT /api/cart` | token | body `{items:[{productId,quantity}]}` replaces the whole cart (`[]` empties it) → the priced cart. 400 for a quantity outside 1–10, more than 20 lines, a product twice, or a product not in the catalog (`InvalidQuantity`, `InvalidCart`, `UnknownProduct`). Any price the browser sends is ignored |
| `POST /api/orders` | token | checkout → 201 with the order `{id,customerName,createdAt,currency,items,total,status}`. Empty cart → 400 `EmptyCart`. S3 upload failed → 502 `OrderUploadFailed` (the order is kept as `FAILED`, the cart stays) |
| `GET /api/orders` | token | the user's last 20, newest first (single-partition query): `[{id,createdAt,total,status,itemCount}]`, `status` = `RECEIPT_PENDING` \| `RECEIPT_READY` \| `FAILED` |
| `GET /api/orders/{id}/receipt` | token | 200 `{url,expiresAt}` (5-min presigned GET, `attachment; filename="receipt-<id>.pdf"`); 409 `ReceiptNotReady`; another user's order → 404 (point read with the caller's oid) |
| `POST /internal/orders/{id}/receipt-ready` | HMAC only (own filter chain, no bearer) | the signature first: 401 `InvalidSignature` (missing, stale beyond ±300 s, or wrong; also when no secret is configured; no `WWW-Authenticate`). Then 400 `BadCallback` for a bad body, a non-UUID id, or a key other than `receipts/<id>.pdf`, 404 for an unknown order, 204 (idempotent: already ready → no write) |
| anything else | | denied |

"Token" means a valid v2 access token:
- `iss = https://login.microsoftonline.com/<tenant>/v2.0`;
- `aud = <api client id>`;
- `scp` includes `access_as_user` (`SCOPE_access_as_user`);
- an `oid` is present.

No token or a bad one → 401; a valid token without the scope → 403 `insufficient_scope`. Anything not listed → 401 (403 with a token). Sessions are stateless, and CSRF is off (bearer tokens only). Spring Security 7 also serves `/.well-known/oauth-protected-resource` (RFC 9728, linked from every 401; it can't be switched off): it names the tenant's issuer and the scope, and says tokens are not certificate-bound. CORS goes through Spring Security for `/health` and `/api/**`: methods GET, PUT, POST, DELETE; headers Authorization and Content-Type.

**Contracts:**
- **Order JSON** (`orders/<uuid>.json`): `{"orderId","userId","customerName","createdAt","currency":"USD","items":[{"productId","title","price","quantity","lineTotal"}],"total"}`, in that order. Money is JSON numbers, read as BigDecimal on both sides. `createdAt` is `uuuu-MM-ddTHH:mm:ss.SSSZ` (always 3 fraction digits, so text order = time order). `customerName` is the token's `name` (else `preferred_username`, else `""`).
- **Signature**: `X-Cloudshop-Timestamp: <unix seconds>` and `X-Cloudshop-Signature: sha256=<lowercase hex of HMAC-SHA256(secret, "<timestamp>.<raw body>")>`. Compared in constant time, and checked before the body is parsed.
- **Cosmos documents**:
  - cart: `{id:<oid>, userId:<oid>, items:[{productId,quantity}], updatedAt}`;
  - order: `{id, userId, customerName, createdAt, currency, items, total, status, receiptKey, receiptReadyAt}`, `status` = `RECEIPT_PENDING` | `RECEIPT_READY` | `FAILED`.

## How values flow

| Value | From → to |
|---|---|
| Callback secret | `random_password` (Azure state). Azure side: → Key Vault → the Container App (Key Vault reference, through `id-cloudshop-api`). AWS side: the sensitive Azure output `receipt_callback_secret` → AWS `terraform_remote_state` (default `""`, with a check warning) → Secrets Manager → the Lambda at run time (cached per container) |
| API URL | Azure `api_url` (existing) → Lambda `API_BASE_URL` (existing) |
| Tenant, API client ID, Cosmos endpoint | stay inside Azure → Container App env |
| Role ARN, bucket name | unchanged (naming convention) |
| `plan_principal_id` | GitHub `AZURE_GH_PLAN_PRINCIPAL` → `TF_VAR_plan_principal_id` |
| `owner_principal_id` | GitHub `AZURE_OWNER_PRINCIPAL` (new) → `TF_VAR_owner_principal_id` |
| GA4 measurement ID | GitHub `GA4_MEASUREMENT_ID` (new) → only the deploy job's `config.json`, never Terraform |

**`config.json`**, written by the deploy job:

```json
{ "apiBaseUrl": "<api_url>",
  "entra": { "tenantId": "<tenant_id>", "clientId": "<web_client_id>", "apiScope": "<api_scope>" },
  "ga4MeasurementId": "<GA4_MEASUREMENT_ID>" }
```

`public/config.json` has the same shape with empty Entra and GA4 values, so sign-in and GA are off on the laptop until Ozan fills them in (never committed).

---

## Before you start (by hand)

- [x] Check that the subscription has no free-tier Cosmos account yet (F10).
- [x] GitHub variable `AZURE_OWNER_PRINCIPAL` = your user's object ID.
- [x] A GA4 property with a web stream for the SWA URL; GitHub variable `GA4_MEASUREMENT_ID` (`G-…`).
- [x] Optional: a demo user in the tenant for the video (single tenant: only tenant users can sign in).

## Slice 1: Azure stack (`infra/azure/`)

- [x] `versions.tf`: `random ~> 3.9` and `time ~> 0.14`; `features { key_vault { purge_soft_delete_on_destroy = false, purge_soft_deleted_secrets_on_destroy = false } }` with a comment (F2).
- [x] `entra.tf` (new):
  - `random_uuid.api_scope`;
  - the API app, its identifier URI and service principal;
  - the web app and its service principal;
  - `azuread_application_pre_authorized`.

  Opening comment: who signs in where, and why the API app uses v2 tokens while the federation app stays on v1.
- [x] `cosmos.tf` (new): `random_string.suffix`, the account, the database, 2 containers, 2 SQL role assignments (names from `uuidv5()`).
- [x] `keyvault.tf` (new): the `random_password`, the vault, 4 role assignments, the `time_sleep`, the secret.
- [x] `api.tf`:
  - `cpu = 0.5`, `memory = "1Gi"` (F13). Comment: Spring Security + Cosmos + Netty; the Dockerfile's `MaxRAMPercentage=75` gives a heap of about 768 MB.
  - Remove `APP_PROBE_ENABLED`.
  - Add the 4 env vars and the `secret` block; `depends_on` the sleep.
  - Update the identity comment: AWS, Cosmos and Key Vault.
- [x] `variables.tf`: `plan_principal_id` and `owner_principal_id` (GUIDs). `outputs.tf`: the 6 new outputs.
- [x] `tests/step4.tftest.hcl` (new): `mock_provider` for azurerm, azuread, random and time, `command = apply` (offline with mocks), all variables given.
  - `mock_data` for `azurerm_client_config` (GUIDs) and `azurerm_resource_group` (`rg-cloudshop`, `germanywestcentral`).
  - Asserts: keys off; `/userId` and the TTL on both containers; the web redirect URIs; cpu 0.5 / memory 1Gi; no `APP_PROBE_ENABLED`; the secret reference; the sleep's triggers.
  - `terraform test` can't assert `depends_on`, so the order was checked with `terraform graph`: secret → `time_sleep.kv_rbac` → the 4 role assignments; the Container App → the secret (the graph drops the transitive edge to the sleep).
  - Mock IDs must look like real Azure IDs and GUIDs: the mocked providers still validate arguments.
  - 1 passed. A broken copy (cpu 0.25, keys on, TTL 3600, a missing redirect URI) fails 4 asserts.
- [x] Lock file (`terraform init -backend=false -upgrade`: random 3.9.1 and time 0.14.2 added, azurerm and azuread unchanged), `fmt -check`, `validate`, tflint.
  - tflint's `azurerm_resources_missing_prevent_destroy` fires on the Cosmos account, database and containers, the vault and the secret. It is ignored inline on each (Step 5 destroys everything).
- [x] checkov: inline skips for the checks that fire, each with its reason (checked on a copy with no skips: exactly these 10 fire).
  - Cosmos: 99, 100, 101, 140 (F12: 3.4.14 only reads the deprecated attribute).
  - Key Vault: 42, 109, 110, 189 and CKV2_AZURE_32.
  - The secret: 41.
  - Repo-wide: 0 failed, 33 skipped. The counts are updated in `.checkov.yaml` and CLAUDE.md.
  - On the laptop, the untracked `cloudshop-clean/` copy doubles the old skips; CI never sees it.
- [x] `docs/step-2-walking-skeleton.md`, "Run a plan from your laptop": `TF_VAR_plan_principal_id` and `TF_VAR_owner_principal_id`.
- [x] By hand: run the Azure laptop plan. Expected: `Plan: 22 to add, 1 to change, 0 to destroy`.

## Slice 2: AWS stack (`infra/aws/`)

- [x] `secrets.tf` (new): the secret and its version.
- [x] `main.tf`:
  - the remote-state `defaults` get `receipt_callback_secret = ""`;
  - `check "azure_wiring"` gets one more assert, whose message never contains the secret.
- [x] `lambda.tf`:
  - `aws_iam_role_policy.receipt_files`;
  - memory 1024, timeout 60, env `RECEIPT_CALLBACK_SECRET_ARN`, new description ("Builds PDF receipts from order files");
  - new reasons for the CKV_AWS_116/50/173 skips (no longer a no-op);
  - header comment.
- [x] `storage.tf`: rewrite the trigger comment (no more probe; the Lambda handles only UUID keys).
- [x] `outputs.tf`: `receipt_callback_secret_arn`.
- [x] `tests/step4.tftest.hcl` (new): mock aws, `command = apply`, a dummy jar fixture `tests/fixtures/receipt.jar` (a 22-byte empty zip; `.gitignore` exception, since `*.jar` is ignored).
  - `mock_data "aws_caller_identity"` (`123456789012`).
  - `mock_data "aws_iam_policy_document"` with valid JSON, and real-looking ARNs on the mocked resources (the provider still validates arguments).
  - `override_data` for `terraform_remote_state.azure`: real-looking outputs, secret `"test-secret"`.
  - Asserts:
    - `data.aws_iam_policy_document.receipt_files.statement` has exactly 3 entries with the expected actions and resources (the inputs, never `.json`);
    - the trigger filters are unchanged (`orders/`, `.json`);
    - the Lambda env has the ARN, with memory 1024 and timeout 60;
    - the secret's name.
  - A second run, `placeholder_secret_warns`, with the secret `""` and `expect_failures = [check.azure_wiring]`.
  - 2 passed. A broken copy fails both runs:
    - `step4_aws`: 4 asserts, for timeout 30, `s3:*` instead of `s3:GetObject`, an empty suffix, and the env var renamed;
    - `placeholder_secret_warns`: "Missing expected failure" once the new assert is gone.
  - On the laptop, `infra/aws/.terraform` holds the S3 backend from the laptop plan, so `init -backend=false` still tried to reach S3. Run init, validate and test with `TF_DATA_DIR` pointing elsewhere (now in CLAUDE.md).
- [x] `fmt -check`, `validate`, tflint (clean). checkov: checked on a copy with no new skips. Exactly these fire:
  - the secret: CKV_AWS_149 and CKV2_AWS_57 (new inline skips);
  - the Lambda: CKV_AWS_116, 50 and 173 (new reasons).

  Repo-wide, on a copy without `cloudshop-clean/`: 0 failed, 35 skipped. The counts are updated in `.checkov.yaml` and CLAUDE.md.
- [ ] By hand: run the AWS laptop plan. Expected: 3 to add, 1 to change, plus the placeholder warning.

## Slice 3: Backend, sign-in and products (`backend/`)

- [x] `pom.xml`: `spring-boot-starter-security-oauth2-resource-server`, `spring-boot-starter-restclient`; test: their `-test` starters (Boot 4 names).
- [x] Remove the probe: `probe/AwsProbeController`, `AwsProbeControllerTest` and `AwsProbeDisabledTest` deleted; `app.probe` dropped from `application.yaml`; the probe lines in CLAUDE.md replaced.
- [x] `aws/AwsConfig`:
  - the federated `stsClient` bean is gone (only the probe used it); the swap client stays, not injectable;
  - the F6 stale/prefetch times (6 / 10 min);
  - an `S3Presigner` bean.
- [x] `TokenCredential` moved to `azure/AzureConfig` (only when `app.azure.client-id` is set), shared by AWS and, in Slice 4, Cosmos.
- [x] `security/EntraProperties` (`app.entra.tenant-id`, `api-client-id` = `APP_ENTRA_*`, as `api.tf` already sets). Only one of the two set → startup fails.
- [x] `security/JwtDecoderConfig`: the v2 JWKS URI, lazy (no call at startup); validators: exp/nbf, issuer, audience (`JwtAudienceValidator`), `oid` present. Without a tenant (the laptop), a decoder that rejects every token (401).
- [x] `security/SecurityConfig`, two chains:
  - `/internal/**` first: `POST /internal/orders/*/receipt-ready` permitAll, the rest denied; no resource server, stateless, CSRF off.
  - The main chain, as in "API routes". ERROR dispatches are permitted, or a 404 on an allowed route would become a 401 on `/error`.
  - The RFC 9728 metadata Spring Security 7 always serves is made truthful (`tls_client_certificate_bound_access_tokens: false`, the issuer and scope when configured).
- [x] `security/CurrentUser` `(id, name)`: `oid`; `name`, else `preferred_username`.
- [x] `config/CorsConfig` → a `CorsConfigurationSource` bean used by Security: `/health` GET; `/api/**` GET, PUT, POST, DELETE with `Authorization`, `Content-Type`.
- [x] `products/` (was planned as `catalog/`): `ProductsProperties` (base URL, connect 2 s, read 5 s), `Product` (`BigDecimal` price), `ProductsConfig` (RestClient on `JdkClientHttpRequestFactory`, F8), `ProductCatalog` (12 items, 1 h cache, stale on error, `find(id)`), `ProductController` (502 `CatalogUnavailable`).
- [x] `me/MeController`: `{userId, name}`.
- [x] Tests (54, all offline):
  - catalog with `MockRestServiceServer`: the exact URL, the mapping, the 1 h cache, refetch, the stale copy, 502 when there is none (and a failure isn't cached), `find`;
  - a timeout falls back to the stale copy: a JDK `HttpServer` stalls past a 200 ms read timeout; the call returns the first list in well under 3 s;
  - `CloudshopApplicationTests`: the defaults are `https://dummyjson.com`, 2 s, 5 s; no cloud beans, no `TokenCredential`, no `S3Presigner`; exactly the two chains;
  - security (full app, real chains): `/api/cart`, `/api/orders`, `/api/me` → 401 + `WWW-Authenticate: Bearer` without a token, 403 `insufficient_scope` with `jwt()` without the scope; `/api/cart` with the scope → 404 (allowed, no controller yet); a real token on the laptop → 401 `invalid_token`; `/api/me` → the oid and name; products public, 502 body; unknown routes denied; the callback path with `Bearer junk` → 404 and no `WWW-Authenticate`; CORS preflight (DELETE, `authorization,content-type`) from the allowed origin passes without a token, another origin → 403;
  - `JwtDecoderConfig`: rejects another `iss` (and the v1 issuer), another `aud`, a missing `oid`, an expired token; the context with Entra settings builds a `NimbusJwtDecoder` offline; only the tenant set → the startup error names `APP_ENTRA_API_CLIENT_ID`;
  - `EntraConfiguredTest`: the metadata names the tenant's issuer and `api://<id>/access_as_user`;
  - `CurrentUser`; `AwsConfig` (presigner, 6 / 10 min, the swap client not injectable, missing `AZURE_CLIENT_ID` fails); `AzureConfig` makes no credential without a client ID;
  - the Health/CORS tests run on the full app now (a `@WebMvcTest` slice would miss our filter chains).
- [x] `docker build`, then `docker run` with no env vars: `/health` UP, `/api/products` 12 items from DummyJSON, `/api/me` and `/api/cart` 401, an unsigned `POST /internal/orders/x/receipt-ready` 404 (not 401).
- [x] CLAUDE.md → Commands: the probe line removed; products, the 401s and `APP_ENTRA_*` added.

## Slice 4: Backend, cart, orders and receipts (`backend/`)

- [x] `pom.xml`: `azure-cosmos` (from the BOM) and `<reactor-bom.version>2025.0.7</reactor-bom.version>` (F1). The azure-identity Netty exclusion stays, with a new comment. `dependency:tree` recorded in F1: Netty 4.2.20.Final, reactor-netty 1.3.7, reactor-core 3.8.7.
- [x] `azure/AzureConfig`: the credential is pinned to the JDK HttpClient (`JdkHttpClientBuilder`), because azure-core now sees two providers and would use whichever it finds first.
- [x] Shared: `ClockConfig` (a `Clock` bean, pinned in tests with `@TestBean`); `web/ApiException` + `web/ApiErrorHandler` (`{status:"error",error,message}`, unreadable JSON → 400 `BadRequest`).
- [x] `cosmos/`:
  - `CosmosProperties` (`endpoint`, `database`) and `ConditionalOnCosmos`;
  - `CosmosConfig`: startup fails naming `AZURE_CLIENT_ID` if there is no credential; gateway mode;
  - `CosmosContainers` (F9): built on the first `carts()`/`orders()`, `isClientBuilt()`, closed on shutdown only if built;
  - `Timestamps`: fixed-width ISO-8601.
- [x] `cart/`: `CartLine`, `CartDocument`, `CartRepository` + `CosmosCartRepository` (point read, upsert), `PricedCart`, `CartService` (1–10, ≤ 20 lines, no duplicates, catalog only), `CartController` (`GET`/`PUT /api/cart`).
- [x] `orders/`: `OrderStatus`, `OrderLine`, `OrderDocument`, `OrderFile` (the S3 contract), `OrderViews` (`Order`, `Summary`), `OrderRepository` + `CosmosOrderRepository` (point read, upsert, `TOP 20 … ORDER BY c.createdAt DESC` in the user's partition), `OrderService`, `OrderController`.
- [x] `files/S3FileStore.presignGet(key, duration, filename)` → `PresignedLink(url, expiresAt)`.
- [x] `receipts/`: `ReceiptProperties` (its `toString` hides the secret), `CallbackSignature` (always a bean), `ReceiptCallbackController` (raw `byte[]` body, signature first). No startup failure without a secret: every callback is 401.
- [x] Tests (115 in all, 61 new, none calls Azure, AWS or DummyJSON):
  - `CosmosEnabledTestBase`: the full app and chains with Cosmos on (`cosmos.invalid`), repositories, S3 and the catalog mocked, the clock at 1700000000;
  - `CartControllerTest`: pricing from the catalog (a sent price is ignored), 0/−1/11, 10 allowed, 21 lines, unknown product, duplicates, malformed bodies, an empty cart;
  - `OrderControllerTest`: the checkout (the S3 key and the order file's exact fields, the cart cleared), upload failure → `FAILED` + 502 with the cart kept, an empty cart → 400, the list's 5 fields, receipt 200 / 409 / 404 for another user's order;
  - `CallbackSignatureTest`: the shared vector, changed body/signature/timestamp, ±300 s accepted, ±301 s refused, malformed signatures and timestamps, no secret;
  - `ReceiptCallbackControllerTest`: the vector → 204 + `RECEIPT_READY`; a wrong signature → 401 with no lookup (on an unknown order too); old timestamp; missing headers; `Bearer junk` → the same 401 with no `WWW-Authenticate`; unknown order → 404; a second callback → 204 with no write; a wrong `receiptKey`, a malformed body, a non-UUID id → 400. `ReceiptCallbackWithoutSecretTest`: the vector → 401;
  - `CosmosLazyTest` (cloud settings, nothing mocked, `.invalid` hosts): starts, `/health` UP, an unsigned callback → 401, `isClientBuilt()` false. `CosmosConfigTest`: no endpoint → no beans; no `AZURE_CLIENT_ID` → the startup error names it;
  - `CosmosDocumentsTest`: cart and order through the Cosmos SDK's own serializer (its Jackson 2 mapper), exactly our fields stored, `_rid`/`_etag`/`_ts` ignored on read; timestamps sort as text;
  - `S3FileStoreTest`: a real presigner with dummy credentials gives `X-Amz-Expires=300` and the attachment filename;
  - `CloudshopApplicationTests`: no Cosmos, cart, order or callback beans without config.
- [x] `docker build`, then `docker run` with no env vars: `/health` UP, `/api/cart` and `POST /api/orders` 401, an unsigned callback 404 (no Cosmos, no controller), 12 products.
- [x] CLAUDE.md → Commands: the routes, `APP_COSMOS_ENDPOINT`, `APP_RECEIPT_CALLBACK_SECRET`, `dependency:tree`.

## Slice 5: Receipt Lambda (`functions/receipt/`)

- [x] `pom.xml`:
  - the AWS BOM, `s3` + `secretsmanager` + `url-connection-client` (the exclusions from "Versions");
  - `pdfbox` 3.0.8, Jackson 3 3.1.8;
  - shade: `ServicesResourceTransformer` (the SDK finds its HTTP client with ServiceLoader), and exclude `module-info.class`;
  - the jar stays reproducible: build twice, same SHA-256. **Recorded**: two `clean verify` runs gave `a308a9e5…cd54`; the jar is 17,526,474 bytes (17.5 MB, Lambda's direct-upload limit is 50 MB). It holds only `UrlConnectionSdkHttpService`, and no `org/apache/http`, `org/apache/hc` or `io/netty` classes.
- [x] Classes:
  - `OrderKey`: `^orders/([0-9a-f]{8}-…-[0-9a-f]{12})\.json$`; any other key is skipped with a log line.
  - The `Order` record: the order JSON in "Contracts" (`orderId, userId, customerName, createdAt, currency, items[{productId,title,price,quantity,lineTotal}], total`); the PDF shows `customerName`.
  - `ReceiptPdf`: PDFBox, Helvetica, the WinAnsi fallback (F7): Turkish `ş ğ ı İ` (and capitals) lose their marks, anything else the font can't encode becomes `?`. PDFBox scans system fonts when it builds a standard-14 font and caches the result in `~/.pdfbox.cache`; on Lambda the home directory is read-only, and PDFBox 3.0.8 then falls back to `java.io.tmpdir` by itself (`FileSystemFontProvider.getDiskCacheFile`), so nothing is configured.
  - `SecretsManagerSecret` (behind `SecretSource`): Secrets Manager, fetched on first use and cached. `ReceiptStore` / `S3ReceiptStore` for S3.
  - `HttpReceiptCallback` (behind `ReceiptCallback`): JDK HttpClient (HTTP/1.1, 20 s), signed over the exact bytes it sends. 2xx is done; 4xx is logged as an error and not retried; 5xx or a timeout throws, so Lambda retries. Every result is logged as `callback=<status> order=<uuid> receipt=receipts/<uuid>.pdf`, or `callback=error order=<uuid> receipt=… cause=<class>`. The deploy's synthetic order relies on `callback=404`.
  - `ReceiptHandler`: the wiring; the AWS clients are built on the first real order, so the `{}` event answers `{"status":"ok","processed":"0","skipped":"0"}` without AWS. It reads `RECEIPT_CALLBACK_SECRET_ARN` (the name Slice 2 set in `lambda.tf`).
- [x] Tests (36):
  - key filter: the probe key, `receipts/…`, nested keys and non-UUID keys are skipped;
  - the PDF's text (PDFTextStripper) has the order id, the lines and the total; a non-WinAnsi title works;
  - the shared HMAC vector;
  - callback headers and body against a JDK `HttpServer`, and the exact log line for 204, 404 (no throw), 500 (throws) and a timeout;
  - the handler with fakes: S3 get → put `receipts/<id>.pdf` (`application/pdf`) → callback;
  - an empty event is ok;
  - `S3ReceiptStore` puts with `Content-Type: application/pdf` (a JDK `Proxy` stands in for `S3Client`).
- [x] CLAUDE.md → Commands: update the Lambda's description.

## Slice 6: Frontend (`frontend/`)

- [x] `npm install @azure/msal-browser@^5.31.2`: the lockfile adds only `@azure/msal-browser` 5.31.2 and `@azure/msal-common` 16.18.0.
- [x] `src/startup.ts` + `main.ts`: on exactly `/redirect`, dynamically import `@azure/msal-browser/redirect-bridge` and call `broadcastResponseToMainFrame()`; Angular never starts there (no config.json, no MSAL instance).
  - Checked in the 5.31.2 source: for a redirect flow the bridge stores the answer in sessionStorage and goes back to the page that started the sign-in, where `handleRedirectPromise()` reads it; for silent renewal (hidden iframe) it posts the answer over a `BroadcastChannel`. So one `/redirect` page serves both.
  - `staticwebapp.config.json` unchanged: the navigation fallback serves `index.html` for `/redirect` (only paths with an extension are excluded), and no route sends `Cross-Origin-Opener-Policy`. A test pins both.
- [x] `app-config.ts`: `{apiBaseUrl, entra: {tenantId, clientId, apiScope}, ga4MeasurementId}`; a missing field counts as empty. One initializer: load config.json, then `AuthService.init`, then `Analytics.init`.
- [x] `auth/auth.service.ts` (signals): `PublicClientApplication` (through the `MSAL_FACTORY` token, faked in tests) with authority `https://login.microsoftonline.com/<tenant>`, `redirectUri = origin + "/redirect"`, `postLogoutRedirectUri = origin + "/"`, the default sessionStorage cache; `initialize`, `handleRedirectPromise`, the active account. `signIn` = `loginRedirect` with the API scope, `signOut` = `logoutRedirect`, `token()` = `acquireTokenSilent`, then `acquireTokenRedirect` on `InteractionRequiredAuthError`. Off when the Entra values are empty.
- [x] `auth/auth.interceptor.ts` (functional): the bearer token only for `<apiBaseUrl>/api/cart` and `<apiBaseUrl>/api/orders[/…]`.
- [x] `analytics/analytics.service.ts`: with no ID, nothing (no script, no `dataLayer`). With one: `gtag.js` added at run time, `add_to_cart`, `purchase`, `download_receipt` (see "Changed in Slice 6").
- [x] One page, no router (`app.config.ts` has no `provideRouter`):
  - `app.ts`/`app.html`: header (Cloudshop, the user's name, Sign in / Sign out or "Sign-in not configured"), the grid, the sidebar, the API status line in the footer. Signed in at start → load the cart and the orders.
  - `products/product-grid.ts`: thumbnail, title, price, "Add to cart".
  - `cart/cart.store.ts` + `cart/cart-sidebar.ts`: −/+/remove, each a whole-cart `PUT /api/cart`, the page shows the API's answer; total; Checkout; the API's 400 `message`. Buttons wait while a request runs.
  - `orders/orders.store.ts` + `orders/order-list.ts`: "My orders" (date, item count, total, status); polling 5 s × 24 while any order is `RECEIPT_PENDING`, restarted after each checkout; "Download receipt" → `GET /api/orders/{id}/receipt` → `download_receipt` → `BrowserLocation.assign(url)`.
  - `shop/shop-api.ts` (types and calls), `shop/browser-location.ts`. All CSS in `styles.css` (`app.css` removed).
- [x] `public/config.json`: the new shape, `http://localhost:8080` and empty strings.
- [x] `proxy.conf.mjs` (laptop only, no values): `/api` and `/health` → `$CLOUDSHOP_API_URL`, `Origin` dropped. Checked against the local container: a `PUT /api/cart` with `Origin: http://evil.test` gets 403 directly but the API's 401 through the proxy; `/redirect` serves `index.html`; 12 products come through.
- [x] Tests (46, Vitest + jsdom; MSAL, gtag and the API faked; fake timers for the polling):
  - `startup.spec.ts`: `/redirect` runs only the bridge; `/`, `/redirect/x`, `/redirects` only the app; the SWA fallback and no COOP header;
  - `auth.interceptor.spec.ts`: the token on cart and order calls; none on products, `/health`, `config.json`, a DummyJSON image, Google; `needsToken` edge cases (`/api/cartx`, another host, an empty base URL);
  - `auth.service.spec.ts`: off without values; the MSAL config; the redirect result signs in; `loginRedirect` with the scope; silent token; the redirect fallback; a failed redirect answer keeps sign-in usable;
  - `analytics.service.spec.ts`: nothing without an ID; the script; the three events with their exact params and no user data (the order's `customerName` never appears);
  - `product-grid.spec.ts`: the grid; add to cart sends `{items:[{productId,quantity:1}]}` (no price), the sidebar shows the API's answer, `add_to_cart`; a second add sends quantity 2; a 400 shows its message; signed out sends nothing and asks to sign in;
  - `cart-sidebar.spec.ts`: checkout posts, sends `purchase` with the order id, reloads the cart and "My orders"; a 502 keeps the cart and shows the message; +/− and remove;
  - `order-list.spec.ts`: pending → a poll at 5 s (none at 4.999 s) → "Download receipt", then no more polls; 24 polls then "Receipt not ready yet, reload later"; `FAILED` shows "Failed" without polling; download → the receipt route → `download_receipt {order_id}` → `assign(url)`;
  - `app.spec.ts`: heading, "Sign-in not configured", footer ok / unreachable, Sign in, signed in (name, cart and orders loaded, Sign out); `applyConfig`.
  - Broken on purpose, they fail: the token for all `/api/` (2 tests), a 2 s poll (4), `/redirect` not recognised (1).
- [x] `npm ci`, `ng test --watch=false`, `ng build`: pass. **Initial bundle 487.04 kB** raw (122.9 kB transferred), under the 500 kB warning; budget unchanged. The bridge is a 1.2 kB lazy chunk.
- [x] CLAUDE.md → Commands: the config shape, the bundle size, and pointing a local `ng serve` at the cloud API without committing (skip-worktree + the proxy).
- [ ] By hand (no headless browser on the laptop): `ng serve` against the local container: 12 products, "Sign-in not configured", the notice on Add to cart, "API status: ok" in the footer.

## Slice 7: Workflows (`.github/workflows/`)

- [x] `pr.yml` (job `plan`) and `deploy.yml` (job `deploy`) env: `TF_VAR_plan_principal_id: ${{ vars.AZURE_GH_PLAN_PRINCIPAL }}`, `TF_VAR_owner_principal_id: ${{ vars.AZURE_OWNER_PRINCIPAL }}`.
- [x] `pr.yml`, job `iac`: a `terraform test` step for both stacks, after `validate` (it reuses that init; offline mocks; the AWS test's `lambda_jar_path` is the fixture, set in the `.tftest.hcl`).
- [x] `deploy.yml`:
  - timeout 45 min (F11);
  - "Azure - read the outputs" also reads `tenant_id`, `web_client_id` and `api_scope`, and "AWS - apply" outputs `files_bucket`;
  - `config.json` is written with `jq`, in the shape above, plus `GA4_MEASUREMENT_ID`. An empty ID is a `::warning::`;
  - "Smoke test - Azure to AWS federation" deleted;
  - the header comment lists the smoke tests.
- [x] New "Smoke test - API endpoints", right after `/health`. Every check runs, and the step fails at the end if any failed:
  - `GET /api/products` is a non-empty array whose items all have id, title and price (up to 6 tries, 10 s apart);
  - `GET /api/cart` without a token → 401 with `WWW-Authenticate: Bearer`;
  - a preflight `OPTIONS /api/cart` from the SWA origin, asking for `PUT` with `authorization,content-type` → 2xx, the origin allowed, `authorization` allowed;
  - an unsigned `POST /internal/orders/<random uuid>/receipt-ready` → 401, no `WWW-Authenticate` and `.error == "InvalidSignature"` (proof that the HMAC check answered, not Security);
  - the `config.json` check also tests `entra.clientId` and `entra.apiScope` (not empty);
  - the Lambda `{}` invoke stays.
- [x] "Smoke test - synthetic order to receipt" (F3), after the API smoke tests (so the API is warm), with the AWS deploy role:
  - record the start time (ms); `uuid=$(cat /proc/sys/kernel/random/uuid)`;
  - `trap cleanup EXIT` before the put: `aws s3api delete-object` for `orders/$uuid.json` and `receipts/$uuid.pdf`, pass or fail, keeping the step's exit code (a failed delete is a `::warning::`);
  - `aws s3api put-object` `orders/$uuid.json` into `files_bucket`, `application/json`: an order with exactly the shape the API writes (the order JSON in "Contracts", `OrderFile` in the backend), built with `jq -nc`, the fake userId `00000000-0000-0000-0000-000000000000`:

    ```json
    {"orderId":"<uuid>","userId":"00000000-0000-0000-0000-000000000000","customerName":"Deploy smoke test",
     "createdAt":"<now, uuuu-MM-ddTHH:mm:ss.SSSZ: date -u +%Y-%m-%dT%H:%M:%S.%3NZ>","currency":"USD",
     "items":[{"productId":1,"title":"Smoke test item","price":1.00,"quantity":1,"lineTotal":1.00}],
     "total":1.00}
    ```

    The same field names and order as the API's (`customerName`, `price`; no `unitPrice`), and money as JSON numbers (jq 1.8 keeps `1.00`), so the Lambda parses it exactly as it parses a real checkout;
  - then up to 18 × 10 s of `aws logs filter-log-events` on the Lambda's log group, from the start time, for `"order=$uuid"`. A function `verdict` greps `callback=<x> order=$uuid` from the whole text (tab-joined events and `[INFO]` prefixes don't matter);
  - pass on `callback=404` (also when an earlier `callback=error` line precedes it, after an S3 retry). Fail at once on `callback=401` ("the two vaults disagree": Key Vault and Secrets Manager hold different secrets) or any other status, and fail after 3 min with no line.
- [x] actionlint clean. checkov 0 failed, 35 skipped (on the tracked files without `cloudshop-clean/`). `terraform test`: Azure 1 passed, AWS 2 passed.
- [x] Dry run of the synthetic-order step: its `run:` script, extracted from `deploy.yml` unchanged, against a stub `aws` and a no-op `sleep`. Results:
  - `callback=404` → exit 0;
  - `[ERROR] callback=401` → exit 1 with the vaults message;
  - `callback=400` → exit 1;
  - `callback=error` then `callback=404` on one tab-joined line → exit 0;
  - no line, or only another order's line → exit 1 after 18 polls;
  - a failed put → exit 254 (the AWS CLI's code);
  - a failed delete → a warning, still exit 0;
  - in every case both `delete-object` calls ran;
  - the stored body has the keys `orderId,userId,customerName,createdAt,currency,items,total` and `productId,title,price,quantity,lineTotal`.

  The jq and header checks of the other steps were dry-run on sample bodies: products good / `[]` / an error object / an item without price, the 401 bodies, `config.json` full / empty `clientId` / no `entra` / the old URL.

## After slice 7 (by hand)

- [ ] Open the PR. The plan comment should show Azure **22 to add, 1 to change** and AWS **3 to add, 1 to change**, with the placeholder warning. Nothing to destroy.
- [ ] Merge and approve `prod`. All smoke tests pass, including the synthetic order.
- [ ] End to end in the browser (F3; good for the video): sign in → add to cart → checkout → "My orders" turns ready → "Download receipt" → the PDF downloads. Then look at:
  - the order document in Data Explorer (Entra auth);
  - `orders/<id>.json` and `receipts/<id>.pdf` in S3;
  - the Lambda log line `callback=204 order=<id>`;
  - CloudTrail `AssumeRoleWithWebIdentity`;
  - the events in GA4 DebugView / Realtime.
- [ ] Open a no-op PR. The plan comment should show Azure "1 to change" (the image tag only) and AWS "No changes", with no warning.

## Verification (per slice, nothing touches the cloud)

- **Infra**: `terraform fmt -check -recursive infra`; in each stack `terraform init -backend=false && terraform validate && terraform test`; tflint and checkov (the Docker commands in CLAUDE.md); actionlint for slice 7.
- **Backend**: `cd backend && ./mvnw verify`. Then `docker build` and `docker run`:
  - `/health` is UP;
  - `/api/products` gives 200 (needs internet);
  - `/api/me` gives 401;
  - `/api/cart` gives 401 without a token (with one and no Cosmos: 404).
- **Lambda**: `cd functions/receipt && ./mvnw verify`, twice: the same `receipt.jar` SHA-256.
- **Frontend**: `npm ci && npx ng test --watch=false && npx ng build` (no budget warning). `ng serve` against the local container shows the one page with the product grid; the sidebar says "Sign-in not configured" (empty Entra values).

## Later slices / later steps

Add here anything noticed during Step 4 that belongs to a later slice or step.

- Step 5: after `terraform destroy` the vault stays soft-deleted for 7 days (no purge, F2). The Secrets Manager secret is deleted at once (`recovery_window_in_days = 0`).
- Dependabot (from Step 2): cover both Maven BOMs, the reactor-bom override and npm.
- Optional (Step 5 or later): the Lambda prints SLF4J's 3-line "no binding, defaulting to NOP" warning on each cold start (the AWS SDK and commons-logging 1.4 both use `slf4j-api`). Harmless; adding `slf4j-nop` would silence it, but it is a new dependency (ask first).
- Optional (Step 5 or later): azure-cosmos brings Netty's native libraries for every OS (the API jar is 79 MB). Excluding the non-Linux classifiers would shrink the image, but is untested with Cosmos; not worth it for the course.
