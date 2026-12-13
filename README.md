# Cloudshop

A small e-commerce site deployed across **Microsoft Azure** and **Amazon Web Services**: a product grid (data from [DummyJSON](https://dummyjson.com)), a cart sidebar, Entra ID sign-in, and PDF receipts produced by an event-driven function. CSE415 Fundamentals of Cloud Computing term project, Fall 2026.

> Work in progress. Sections marked TODO are filled in as the build progresses.

## Architecture

TODO: architecture diagram (`docs/architecture.png`).

## Which component runs on which cloud, and why

| Component | Service | Cloud | Why |
|---|---|---|---|
| Web interface | Angular on Static Web Apps (Free) | Azure | Free static hosting, next to identity |
| Backend API | Spring Boot container on Container Apps (scales to zero) | Azure | Runs the container as-is, free monthly allowance |
| Database | Cosmos DB free tier (`carts`, `orders`) | Azure | Same cloud as the API; accessed with a managed identity, no keys |
| Authentication | Microsoft Entra ID; the API validates access tokens | Azure | Required sign-in provider |
| Event-driven function | Lambda (Java 21), triggered by order files uploaded to S3 | AWS | Classic S3 → Lambda pattern, scales to zero |
| Object storage | Private S3 bucket (`orders/`, `receipts/`) | AWS | Private bucket, short-lived presigned links |
| Secrets | Key Vault and Secrets Manager | both | Receipt-callback secret, never in code or plain settings |
| Analytics | Google Analytics 4 with a custom event | front end | Usage tracking |
| Infrastructure as code | Terraform, one stack per cloud, state stored in its own cloud | both | |
| CI/CD | GitHub Actions with OIDC to both clouds | both | No stored cloud keys |

How the clouds talk: the Azure API gets temporary AWS credentials through identity federation (no stored keys) to upload orders and sign receipt links; Lambda calls the API back when a receipt is ready.

## Repository layout

```
frontend/                Angular app
backend/                 Spring Boot API
functions/receipt/       Lambda function
infra/bootstrap/azure/   one-time: state storage, app resource group, GitHub OIDC identities
infra/bootstrap/aws/     one-time: state bucket, GitHub OIDC provider and roles
infra/azure/             Azure stack (state in Azure Blob)
infra/aws/               AWS stack (state in S3)
.github/workflows/       CI/CD
docs/                    runbooks and diagrams
```

## How to deploy

1. [Step 1: Foundation](docs/step-1-foundation.md): budgets, state storage, GitHub OIDC identities.
2. [Step 2: Walking skeleton](docs/step-2-walking-skeleton.md): application stacks (Azure, AWS) and the PR and deploy pipeline.
3. [Step 3: Federation](docs/step-3-federation.md): the Azure API gets temporary AWS credentials through Entra ID federation, with no stored keys.
4. [Step 4: Features](docs/step-4-features.md): products, Entra sign-in, the cart in Cosmos DB, checkout to S3, PDF receipts from the Lambda, GA4 events, and a synthetic-order smoke test.

## Cost

TODO: estimate table and a screenshot of the actual cost on both accounts.

## Created by hand

| Item | Why it is not in the pipeline |
|---|---|
| Budget alerts (AWS and Azure, USD 5) | Must exist before anything else is built |
| Bootstrap stacks, applied with Terraform from the laptop | They create the state storage and the identities the pipeline signs in with |
| GitHub repository variables, `prod` environment, branch ruleset | Repository settings, not cloud resources |
| GA4 property and web data stream | No supported Terraform provider |
| Bootstrap fixes from Step 2: the plan role may list Static Web Apps app settings; checkov fixes (narrower IAM policies, no shared-key access and a 1-hour SAS policy on the state storage account) | The bootstrap is applied from the laptop, not by the pipeline |
| `Microsoft.Insights` resource provider registered on the subscription | The pipeline identities have no rights to register providers (`resource_provider_registrations = "none"`) |
| GHCR package `cloudshop-api` set to public | Package visibility is a GitHub setting; the first push creates it private, and Container Apps pulls without credentials |
| Required status checks on `main` (`backend`, `lambda`, `frontend`, `iac`, `plan`) | Repository setting; the checks exist only once `pr.yml` has run |
| Demo user in the Entra tenant, for signing in on the video | A test account, not part of the app; the app is single-tenant, so only tenant users can sign in |

## Demo video

TODO: link (≤ 10 minutes).

## Contribution

Ozan: everything (solo project).
