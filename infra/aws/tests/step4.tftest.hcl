# Step 4 unit tests for the AWS stack. Offline: the aws provider is mocked and
# the Azure remote state is overridden, so nothing signs in to either cloud and
# nothing is created.
#
#   cd infra/aws && terraform init -backend=false && terraform test
#
# command = apply: under plan, mocked computed values (ARNs) stay unknown and
# asserts on them fail. With mocks, apply is still offline.
# tests/fixtures/receipt.jar is an empty zip: filebase64sha256 needs a real
# file, and nothing is uploaded.

mock_provider "aws" {
  mock_data "aws_caller_identity" {
    defaults = {
      account_id = "123456789012"
    }
  }

  # Role and policy arguments are validated as JSON even when mocked. The
  # asserts check the documents' inputs (statement blocks), never this JSON.
  mock_data "aws_iam_policy_document" {
    defaults = {
      json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}"
    }
  }

  # ARNs that other resources take as arguments must look like real ARNs.
  mock_resource "aws_s3_bucket" {
    defaults = {
      arn = "arn:aws:s3:::cloudshop-app-files-123456789012"
    }
  }

  mock_resource "aws_secretsmanager_secret" {
    defaults = {
      arn = "arn:aws:secretsmanager:eu-central-1:123456789012:secret:cloudshop-receipt-callback-AbCdEf"
      id  = "arn:aws:secretsmanager:eu-central-1:123456789012:secret:cloudshop-receipt-callback-AbCdEf"
    }
  }

  mock_resource "aws_cloudwatch_log_group" {
    defaults = {
      arn = "arn:aws:logs:eu-central-1:123456789012:log-group:/aws/lambda/cloudshop-receipt"
    }
  }

  mock_resource "aws_iam_role" {
    defaults = {
      arn = "arn:aws:iam::123456789012:role/cloudshop-app-receipt"
    }
  }

  mock_resource "aws_iam_openid_connect_provider" {
    defaults = {
      arn = "arn:aws:iam::123456789012:oidc-provider/sts.windows.net/11111111-1111-1111-1111-111111111111/"
    }
  }

  mock_resource "aws_lambda_function" {
    defaults = {
      arn = "arn:aws:lambda:eu-central-1:123456789012:function:cloudshop-receipt"
    }
  }
}

# What the Azure stack would have in its state after Step 4.
override_data {
  target = data.terraform_remote_state.azure
  values = {
    outputs = {
      api_url                   = "https://ca-cloudshop-api.test.germanywestcentral.azurecontainerapps.io"
      tenant_id                 = "11111111-1111-1111-1111-111111111111"
      api_identity_principal_id = "88888888-8888-8888-8888-888888888888"
      aws_federation_audience   = "api://dddddddd-dddd-dddd-dddd-dddddddddddd"
      aws_api_role_arn          = "arn:aws:iam::123456789012:role/cloudshop-app-api"
      aws_files_bucket          = "cloudshop-app-files-123456789012"
      receipt_callback_secret   = "test-secret"
    }
  }
}

variables {
  app_permissions_boundary_arn = "arn:aws:iam::123456789012:policy/cloudshop-app-boundary"
  lambda_jar_path              = "tests/fixtures/receipt.jar"
  azure_tfstate_account        = "sttfstatetest"
  azure_tfstate_container      = "tfstate"
}

run "step4_aws" {
  command = apply

  # --- The receipt Lambda's rights ------------------------------------------

  assert {
    condition     = length(data.aws_iam_policy_document.receipt_files.statement) == 3
    error_message = "The receipt Lambda's work policy must have exactly 3 statements."
  }

  assert {
    condition = (
      data.aws_iam_policy_document.receipt_files.statement[0].actions == toset(["s3:GetObject"]) &&
      data.aws_iam_policy_document.receipt_files.statement[0].resources == toset(["arn:aws:s3:::cloudshop-app-files-123456789012/orders/*"])
    )
    error_message = "Statement 1 must be s3:GetObject on orders/* only."
  }

  assert {
    condition = (
      data.aws_iam_policy_document.receipt_files.statement[1].actions == toset(["s3:PutObject"]) &&
      data.aws_iam_policy_document.receipt_files.statement[1].resources == toset(["arn:aws:s3:::cloudshop-app-files-123456789012/receipts/*"])
    )
    error_message = "Statement 2 must be s3:PutObject on receipts/* only."
  }

  assert {
    condition = (
      data.aws_iam_policy_document.receipt_files.statement[2].actions == toset(["secretsmanager:GetSecretValue"]) &&
      data.aws_iam_policy_document.receipt_files.statement[2].resources == toset([aws_secretsmanager_secret.receipt_callback.arn])
    )
    error_message = "Statement 3 must be secretsmanager:GetSecretValue on the callback secret only."
  }

  assert {
    condition     = aws_iam_role_policy.receipt_files.name == "orders-read-receipts-write-secret-read"
    error_message = "The work policy has the wrong name."
  }

  # --- Trigger (unchanged) --------------------------------------------------

  assert {
    condition = (
      one(aws_s3_bucket_notification.files.lambda_function).filter_prefix == "orders/" &&
      one(aws_s3_bucket_notification.files.lambda_function).filter_suffix == ".json"
    )
    error_message = "Only orders/*.json may start the receipt Lambda."
  }

  # --- The function ---------------------------------------------------------

  assert {
    condition     = aws_lambda_function.receipt.memory_size == 1024 && aws_lambda_function.receipt.timeout == 60
    error_message = "The receipt Lambda needs 1024 MB and a 60 s timeout."
  }

  assert {
    condition = aws_lambda_function.receipt.environment[0].variables == tomap({
      API_BASE_URL                = "https://ca-cloudshop-api.test.germanywestcentral.azurecontainerapps.io"
      RECEIPT_CALLBACK_SECRET_ARN = aws_secretsmanager_secret.receipt_callback.arn
    })
    error_message = "The Lambda env must be exactly API_BASE_URL (from Azure) and the secret's ARN (never its value)."
  }

  # --- The secret -----------------------------------------------------------

  assert {
    condition     = aws_secretsmanager_secret.receipt_callback.name == "cloudshop-receipt-callback" && aws_secretsmanager_secret.receipt_callback.recovery_window_in_days == 0
    error_message = "The secret must be cloudshop-receipt-callback, deleted with no recovery window."
  }

  assert {
    condition     = nonsensitive(aws_secretsmanager_secret_version.receipt_callback.secret_string == "test-secret")
    error_message = "The secret's value must come from the Azure state."
  }

  assert {
    condition     = output.receipt_callback_secret_arn == aws_secretsmanager_secret.receipt_callback.arn
    error_message = "receipt_callback_secret_arn must be the secret's ARN."
  }
}

# Before the Azure side has applied Step 4 (a PR plan), the secret output is
# missing and the placeholder "" is used: the check must warn.
run "placeholder_secret_warns" {
  command = apply

  override_data {
    target = data.terraform_remote_state.azure
    values = {
      outputs = {
        api_url                   = "https://ca-cloudshop-api.test.germanywestcentral.azurecontainerapps.io"
        tenant_id                 = "11111111-1111-1111-1111-111111111111"
        api_identity_principal_id = "88888888-8888-8888-8888-888888888888"
        aws_federation_audience   = "api://dddddddd-dddd-dddd-dddd-dddddddddddd"
        aws_api_role_arn          = "arn:aws:iam::123456789012:role/cloudshop-app-api"
        aws_files_bucket          = "cloudshop-app-files-123456789012"
        receipt_callback_secret   = ""
      }
    }
  }

  expect_failures = [check.azure_wiring]
}
