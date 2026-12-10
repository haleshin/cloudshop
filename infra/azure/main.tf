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
}
