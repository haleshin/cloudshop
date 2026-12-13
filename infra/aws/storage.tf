# ---------------------------------------------------------------------------
# Files bucket: orders (written by the API) and PDF receipts (written by the
# receipt Lambda).
# Private, encrypted, HTTPS only. Every new orders/*.json starts the receipt
# Lambda.
# ---------------------------------------------------------------------------

resource "aws_s3_bucket" "files" {
  #checkov:skip=CKV_AWS_18:No access-log bucket (cost); only the API role and the admin can reach this bucket.
  #checkov:skip=CKV_AWS_144:No cross-region replica (a second bucket costs money); orders and receipts can be rebuilt.
  #checkov:skip=CKV_AWS_145:SSE-S3 already encrypts at rest; KMS adds cost and key permissions on the API and Lambda roles.
  #checkov:skip=CKV_AWS_21:No versioning: order and receipt keys are unique and written once, and objects expire after 90 days.
  bucket = local.files_bucket

  # Step 5's terraform destroy removes the bucket with the objects still in it.
  force_destroy = true
}

resource "aws_s3_bucket_ownership_controls" "files" {
  bucket = aws_s3_bucket.files.id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_public_access_block" "files" {
  bucket                  = aws_s3_bucket.files.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "files" {
  bucket = aws_s3_bucket.files.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "files" {
  bucket = aws_s3_bucket.files.id

  rule {
    id     = "expire-objects"
    status = "Enabled"

    filter {}

    expiration {
      days = 90
    }
  }

  rule {
    id     = "abort-incomplete-uploads"
    status = "Enabled"

    filter {}

    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }
  }
}

# Refuse any request that is not HTTPS (same as the bootstrap's state bucket).
data "aws_iam_policy_document" "files_tls_only" {
  statement {
    sid       = "DenyInsecureTransport"
    effect    = "Deny"
    actions   = ["s3:*"]
    resources = [aws_s3_bucket.files.arn, "${aws_s3_bucket.files.arn}/*"]

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }
}

resource "aws_s3_bucket_policy" "files" {
  bucket = aws_s3_bucket.files.id
  policy = data.aws_iam_policy_document.files_tls_only.json

  depends_on = [aws_s3_bucket_public_access_block.files]
}

# ---------------------------------------------------------------------------
# Trigger: S3 -> receipt Lambda.
# ---------------------------------------------------------------------------

# Lets S3 invoke the Lambda, but only for this bucket in this account.
resource "aws_lambda_permission" "receipt_from_s3" {
  statement_id   = "AllowS3Invoke"
  action         = "lambda:InvokeFunction"
  function_name  = aws_lambda_function.receipt.function_name
  principal      = "s3.amazonaws.com"
  source_arn     = aws_s3_bucket.files.arn
  source_account = local.account_id
}

resource "aws_s3_bucket_notification" "files" {
  bucket = aws_s3_bucket.files.id

  lambda_function {
    lambda_function_arn = aws_lambda_function.receipt.arn
    events              = ["s3:ObjectCreated:*"]
    filter_prefix       = "orders/"
    # Keep this prefix and suffix: only order files start the Lambda, never
    # the receipts/*.pdf it writes itself, so it can't trigger itself. The
    # Lambda then handles only orders/<UUID>.json and skips any other key,
    # such as the old Step 3 probe object orders/federation-probe.json (left
    # to expire after 90 days).
    filter_suffix = ".json"
  }

  # S3 checks the permission when the notification is saved.
  depends_on = [aws_lambda_permission.receipt_from_s3]
}
