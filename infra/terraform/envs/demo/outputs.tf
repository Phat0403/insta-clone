output "environment" {
  description = "Everything CD and observability need (no secret values)."
  value = {
    name                       = module.environment.environment_name
    project_id                 = module.environment.project_id
    cost_mode                  = module.environment.cost_mode
    vm_name                    = module.environment.vm_name
    vm_zone                    = module.environment.vm_zone
    vm_external_ip             = module.environment.vm_external_ip
    vm_service_account         = module.environment.vm_service_account
    registry_url               = module.environment.registry_url
    workload_identity_provider = module.environment.workload_identity_provider
    deployer_email             = module.environment.deployer_email
    web_hostname               = module.environment.web_hostname
    api_hostname               = module.environment.api_hostname
    img_hostname               = module.environment.img_hostname
    pages_project              = module.environment.pages_project
    db_mode                    = module.environment.db_mode
    db_host                    = module.environment.db_host
    cloudflare_account_id      = module.environment.cloudflare_account_id
    r2_endpoint                = module.environment.r2_endpoint
    media_bucket               = module.environment.media_bucket
    uploads_bucket             = module.environment.uploads_bucket
    google_client_id           = module.environment.google_client_id
    secret_names               = module.environment.secret_names
  }
}

output "pages_deploy_token" {
  description = "Cloudflare Pages deploy token; deploy/scripts/sync-github-config.sh stores it as the GitHub secret CLOUDFLARE_API_TOKEN."
  value       = module.environment.pages_deploy_token
  sensitive   = true
}
