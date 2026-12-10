resource "azurerm_static_web_app" "web" {
  name                = "swa-cloudshop"
  resource_group_name = data.azurerm_resource_group.app.name
  location            = var.static_web_app_location
  sku_tier            = "Free"
  sku_size            = "Free"
  tags                = local.tags
}
