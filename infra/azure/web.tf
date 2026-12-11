resource "azurerm_static_web_app" "web" {
  name                = "swa-cloudshop"
  resource_group_name = data.azurerm_resource_group.app.name
  location            = var.static_web_app_location
  sku_tier            = "Free"
  sku_size            = "Free"
  tags                = local.tags

  # The SWA deploy action (token-based) records the repo and branch on the site.
  # Terraform never sets them, so without this every plan would try to clear them.
  lifecycle {
    ignore_changes = [repository_url, repository_branch]
  }
}
