# ---------------------------------------------------------------------------
# Receipt Lambda. A no-op in Step 2; in Step 4 it turns order JSON from S3 into
# a PDF receipt and calls the API back at API_BASE_URL.
# Its S3 trigger lives in storage.tf. The role still needs no S3 rights: the
# Lambda gets the event, not the object (Step 4 adds the S3 permissions).
# ---------------------------------------------------------------------------

locals {
  receipt_name = "cloudshop-receipt"
}

# Execution role: only the Lambda service can assume it.
data "aws_iam_policy_document" "receipt_trust" {
  statement {
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["lambda.amazonaws.com"]
    }
  }
}

# The deploy role may only create cloudshop-app-* roles that carry the boundary.
# The boundary caps what the role can ever do, whatever policy it gets.
resource "aws_iam_role" "receipt" {
  name                 = "cloudshop-app-receipt"
  description          = "Execution role of the ${local.receipt_name} Lambda"
  assume_role_policy   = data.aws_iam_policy_document.receipt_trust.json
  permissions_boundary = var.app_permissions_boundary_arn
}

# Least privilege: write log events to its own log group, nothing else.
# No logs:CreateLogGroup, because Terraform creates the group below.
data "aws_iam_policy_document" "receipt_logs" {
  statement {
    actions = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = [
      aws_cloudwatch_log_group.receipt.arn,
      "${aws_cloudwatch_log_group.receipt.arn}:*",
    ]
  }
}

resource "aws_iam_role_policy" "receipt_logs" {
  name   = "write-own-logs"
  role   = aws_iam_role.receipt.id
  policy = data.aws_iam_policy_document.receipt_logs.json
}

resource "aws_cloudwatch_log_group" "receipt" {
  #checkov:skip=CKV_AWS_158:Logs hold no personal data; the AWS-managed encryption is enough and a KMS key costs money.
  #checkov:skip=CKV_AWS_338:Cost rule: short log retention (7 days) instead of a year.
  name              = "/aws/lambda/${local.receipt_name}"
  retention_in_days = 7
}

resource "aws_lambda_function" "receipt" {
  #checkov:skip=CKV_AWS_117:Cost rule: no VPC (a VPC Lambda would need a NAT gateway to reach the API).
  #checkov:skip=CKV_AWS_116:No dead-letter queue in Step 2; the function is a no-op.
  #checkov:skip=CKV_AWS_50:No X-Ray tracing; the function is a no-op.
  #checkov:skip=CKV_AWS_173:The only env var is the public API URL; no KMS key needed.
  #checkov:skip=CKV_AWS_272:No code signing; the jar comes from this repository's pipeline.
  #checkov:skip=CKV_AWS_115:New accounts have a concurrency quota of 10, so none can be reserved.
  function_name = local.receipt_name
  description   = "Builds PDF receipts (Step 4). No-op for now."
  role          = aws_iam_role.receipt.arn

  runtime       = "java21"
  architectures = ["arm64"]
  handler       = "io.github.haleshin.cloudshop.receipt.ReceiptHandler::handleRequest"
  memory_size   = 512
  timeout       = 15

  # Uploaded straight to Lambda (no S3 bucket for code). The jar is reproducible,
  # so the hash changes only when the code does.
  filename         = var.lambda_jar_path
  source_code_hash = filebase64sha256(var.lambda_jar_path)

  environment {
    variables = {
      # Unused until Step 4; proves the cross-cloud read of the Azure output.
      API_BASE_URL = data.terraform_remote_state.azure.outputs.api_url
    }
  }

  logging_config {
    log_format = "Text"
    log_group  = aws_cloudwatch_log_group.receipt.name
  }

  # The log permission must exist before the first invocation.
  depends_on = [aws_iam_role_policy.receipt_logs]
}
