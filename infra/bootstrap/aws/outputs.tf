output "account_id" {
  value = local.account_id
}

output "tfstate_bucket" {
  value = aws_s3_bucket.tfstate.bucket
}

output "plan_role_arn" {
  value = aws_iam_role.gh_plan.arn
}

output "deploy_role_arn" {
  value = aws_iam_role.gh_deploy.arn
}

output "app_permissions_boundary_arn" {
  description = "Every <name>-app-* role created by infra/aws must set permissions_boundary to this ARN."
  value       = aws_iam_policy.app_boundary.arn
}

# Copy these into GitHub: Settings -> Secrets and variables -> Actions -> Variables.
output "github_actions_variables" {
  value = {
    AWS_REGION           = var.region
    AWS_ACCOUNT_ID       = local.account_id
    AWS_ROLE_ARN_PLAN    = aws_iam_role.gh_plan.arn
    AWS_ROLE_ARN_DEPLOY  = aws_iam_role.gh_deploy.arn
    AWS_TFSTATE_BUCKET   = aws_s3_bucket.tfstate.bucket
    AWS_APP_BOUNDARY_ARN = aws_iam_policy.app_boundary.arn
  }
}
