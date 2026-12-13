# ---------------------------------------------------------------------------
# Receipt Lambda. Started by S3 for each new orders/<uuid>.json: it reads the
# order, writes receipts/<id>.pdf, reads the callback secret, and calls
# POST /internal/orders/{id}/receipt-ready at API_BASE_URL, HMAC-signed.
# Its S3 trigger lives in storage.tf, the secret in secrets.tf.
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

# Least privilege for the work itself: read orders, write receipts, read the
# one secret. Nothing else: no s3:ListBucket, no other prefix, no other secret.
# Inside the boundary (s3:* on cloudshop-app-*, GetSecretValue on cloudshop-*).
# The secret uses the AWS-managed key, so no KMS rights are needed.
data "aws_iam_policy_document" "receipt_files" {
  statement {
    sid       = "ReadOrders"
    actions   = ["s3:GetObject"]
    resources = ["${aws_s3_bucket.files.arn}/orders/*"]
  }

  statement {
    sid       = "WriteReceipts"
    actions   = ["s3:PutObject"]
    resources = ["${aws_s3_bucket.files.arn}/receipts/*"]
  }

  statement {
    sid       = "ReadCallbackSecret"
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [aws_secretsmanager_secret.receipt_callback.arn]
  }
}

resource "aws_iam_role_policy" "receipt_files" {
  name   = "orders-read-receipts-write-secret-read"
  role   = aws_iam_role.receipt.id
  policy = data.aws_iam_policy_document.receipt_files.json
}

resource "aws_cloudwatch_log_group" "receipt" {
  #checkov:skip=CKV_AWS_158:Logs hold no personal data; the AWS-managed encryption is enough and a KMS key costs money.
  #checkov:skip=CKV_AWS_338:Cost rule: short log retention (7 days) instead of a year.
  name              = "/aws/lambda/${local.receipt_name}"
  retention_in_days = 7
}

resource "aws_lambda_function" "receipt" {
  #checkov:skip=CKV_AWS_117:Cost rule: no VPC (a VPC Lambda would need a NAT gateway to reach the API).
  #checkov:skip=CKV_AWS_116:No dead-letter queue (one more resource to run): S3's async invoke retries twice, every result is logged (callback=...), and re-putting the order file rebuilds the receipt.
  #checkov:skip=CKV_AWS_50:No X-Ray tracing: one function, one callback; the per-order callback= log line traces it, and X-Ray needs its SDK and rights.
  #checkov:skip=CKV_AWS_173:The env vars are the public API URL and the secret's ARN, never the secret itself (it stays in Secrets Manager); no KMS key needed.
  #checkov:skip=CKV_AWS_272:No code signing; the jar comes from this repository's pipeline.
  #checkov:skip=CKV_AWS_115:New accounts have a concurrency quota of 10, so none can be reserved.
  function_name = local.receipt_name
  description   = "Builds PDF receipts from order files"
  role          = aws_iam_role.receipt.arn

  runtime       = "java21"
  architectures = ["arm64"]
  handler       = "io.github.haleshin.cloudshop.receipt.ReceiptHandler::handleRequest"

  # PDF rendering (PDFBox cold start), and a callback that may have to wait
  # for the API to scale up from zero. Both stay inside the free tier.
  memory_size = 1024
  timeout     = 60

  # Uploaded straight to Lambda (no S3 bucket for code). The jar is reproducible,
  # so the hash changes only when the code does.
  filename         = var.lambda_jar_path
  source_code_hash = filebase64sha256(var.lambda_jar_path)

  environment {
    variables = {
      # Where the callback goes (the Azure stack's output).
      API_BASE_URL = local.azure.api_url
      # The ARN, never the value: the Lambda reads the secret at run time.
      RECEIPT_CALLBACK_SECRET_ARN = aws_secretsmanager_secret.receipt_callback.arn
    }
  }

  logging_config {
    log_format = "Text"
    log_group  = aws_cloudwatch_log_group.receipt.name
  }

  # The permissions must exist before the first invocation.
  depends_on = [aws_iam_role_policy.receipt_logs, aws_iam_role_policy.receipt_files]
}
