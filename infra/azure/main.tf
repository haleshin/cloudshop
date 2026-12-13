# Created by the bootstrap. The deploy identity has rights only inside it.
data "azurerm_resource_group" "app" {
  name = var.resource_group_name
}

data "azurerm_client_config" "current" {}

locals {
  tags = {
    project     = "cloudshop"
    environment = "prod"
    owner       = "ozan"
    course      = "cse415"
    managed-by  = "terraform"
  }

  # Entra apps and service principals take no key/value tags (their `tags` are
  # behaviour flags), so the five tags go into their `notes` text instead.
  entra_notes = join(", ", [for k, v in local.tags : "${k}=${v}"])

  # infra/aws creates both under exactly these names (from its own account ID).
  # They cross between the stacks by naming convention, not through state, so
  # neither stack has to wait for the other. A check block there compares them.
  aws_api_role_arn = "arn:aws:iam::${var.aws_account_id}:role/cloudshop-app-api"
  aws_files_bucket = "cloudshop-app-files-${var.aws_account_id}"
}
